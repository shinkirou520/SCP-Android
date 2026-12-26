package info.free.scp.data.backup

import android.content.Context
import androidx.documentfile.provider.DocumentFile
import info.free.scp.data.update.copyBounded
import info.free.scp.util.copyFileToUri
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 备份用到的目录操作。应用里是用户选的 SAF 目录，测试里是普通文件夹。 */
internal interface BackupFolder {
    val name: String
    fun folders(): List<BackupFolder>
    /** 文件名 → 最后修改时间，不知道时为 0。 */
    fun files(): Map<String, Long>
    fun createFolder(name: String): BackupFolder
    fun write(name: String, mimeType: String, source: File)
    fun read(name: String): InputStream
    fun delete()
}

internal class DocumentFolder(private val context: Context, private val document: DocumentFile) : BackupFolder {
    override val name get() = document.name.orEmpty()
    override fun folders() = document.listFiles().filter { it.isDirectory }.map { DocumentFolder(context, it) }
    override fun files() = document.listFiles().filter { it.isFile }.associate { it.name.orEmpty() to it.lastModified() }

    override fun createFolder(name: String) =
        DocumentFolder(context, checkNotNull(document.createDirectory(name)) { "无法在所选位置新建文件夹" })

    override fun write(name: String, mimeType: String, source: File) {
        val target = checkNotNull(document.createFile(mimeType, name)) { "无法创建 $name" }
        check(target.name == name) { "无法用 $name 这个名字保存" }
        copyFileToUri(context, source, target.uri)
    }

    override fun read(name: String): InputStream {
        val file = checkNotNull(document.findFile(name)) { "备份缺少 $name" }
        return checkNotNull(context.contentResolver.openInputStream(file.uri)) { "无法读取 $name" }
    }

    override fun delete() {
        document.delete()
    }
}

@Serializable
internal data class BackupManifest(val version: Int, val createdAt: Long, val app: Int, val files: List<Entry>) {
    @Serializable
    data class Entry(val name: String, val size: Long, val sha256: String)
}

/** 找到的一份备份。[manifest] 为 null 的是旧版直接放在目录里的三个文件。 */
class BackupInfo internal constructor(internal val folder: BackupFolder, internal val manifest: BackupManifest?, val createdAt: Long) {
    val legacy: Boolean get() = manifest == null
    val folderName: String get() = folder.name
}

/**
 * 备份目录的格式：每次备份新建一个带时间的文件夹，写完并读回核对之后，最后才写清单。
 * 没有清单的文件夹就是没写完的，恢复时不认，所以中途断开也伤不到以前的备份。
 */
internal object BackupArchive {
    const val VERSION = 1
    const val MANIFEST = "manifest.json"
    const val PREFIX = "scp-backup-"
    private const val MANIFEST_LIMIT = 64L * 1024
    private val json = Json { ignoreUnknownKeys = true }
    private val stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")

    /** 把 [source] 里的文件写成一份新备份，返回文件夹名。失败时清掉写了一半的文件夹。 */
    fun write(root: BackupFolder, plan: List<BackupFileSpec>, source: File, now: Long, app: Int, zone: ZoneId = ZoneId.systemDefault()): String {
        val folder = root.createFolder(PREFIX + stamp.format(Instant.ofEpochMilli(now).atZone(zone)))
        try {
            val entries = plan.map { spec ->
                val file = File(source, spec.fileName)
                put(folder, spec.mimeType, file)
            }
            val manifest = File(source, MANIFEST)
            manifest.writeText(json.encodeToString(BackupManifest(VERSION, now, app, entries)))
            put(folder, "*/*", manifest) // 写成 json 类型时，有的系统会再补一个扩展名
            return folder.name
        } catch (failure: Exception) {
            runCatching { folder.delete() }.onFailure(failure::addSuppressed)
            throw IllegalStateException("这次备份没有完成，以前的备份不受影响（${failure.message ?: "文件写入失败"}）", failure)
        }
    }

    private fun put(folder: BackupFolder, mimeType: String, file: File): BackupManifest.Entry {
        val expected = file.inputStream().use { digest(file.name, it) }
        folder.write(file.name, mimeType, file)
        check(folder.read(file.name).use { digest(file.name, it) } == expected) { "${file.name} 写入后核对不一致" }
        return expected
    }

    /** 所选目录本身，或其中各个备份文件夹；新的在前。旧版的三个文件也认。 */
    fun find(root: BackupFolder, plan: List<BackupFileSpec>): List<BackupInfo> {
        val files = root.files()
        if (MANIFEST in files) return listOf(info(root))
        // 只看应用自己建的文件夹，免得在下载目录之类的地方逐个翻找
        val nested = root.folders().filter { it.name.startsWith(PREFIX) }.mapNotNull { runCatching { info(it) }.getOrNull() }
        val legacy = if (plan.all { it.fileName in files }) BackupInfo(root, null, plan.maxOf { files.getValue(it.fileName) }) else null
        return nested.sortedByDescending { it.createdAt } + listOfNotNull(legacy)
    }

    private fun info(folder: BackupFolder): BackupInfo {
        val text = folder.read(MANIFEST).use { input ->
            // InputStream.readNBytes 要 Android 13 才有
            val bytes = ByteArray(MANIFEST_LIMIT.toInt() + 1)
            var size = 0
            while (size < bytes.size) size += input.read(bytes, size, bytes.size - size).also { if (it < 0) break }
            require(size <= MANIFEST_LIMIT) { "备份清单过大" }
            bytes.decodeToString(0, size)
        }
        val manifest = try {
            json.decodeFromString<BackupManifest>(text)
        } catch (failure: IllegalArgumentException) {
            throw IllegalStateException("备份清单已损坏", failure)
        }
        check(manifest.version <= VERSION) { "这份备份来自更新版本的应用，请先升级" }
        return BackupInfo(folder, manifest, manifest.createdAt)
    }

    /** 取出备份里的文件，逐个核对大小和摘要。只取 [plan] 里列出的，清单里的其他名字不理会。 */
    fun extract(backup: BackupInfo, plan: List<BackupFileSpec>, target: File) = plan.forEach { spec ->
        val expected = backup.manifest?.let { manifest ->
            checkNotNull(manifest.files.firstOrNull { it.name == spec.fileName }) { "备份缺少 ${spec.fileName}" }
        }
        val file = File(target, spec.fileName)
        backup.folder.read(spec.fileName).use { copyBounded(it, file, Long.MAX_VALUE) }
        if (expected != null) {
            check(file.inputStream().use { digest(file.name, it) } == expected) { "${spec.fileName} 和备份时不一致，可能已损坏" }
        }
    }

    private fun digest(name: String, input: InputStream): BackupManifest.Entry {
        val sha = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var size = 0L
        while (true) {
            val count = input.read(buffer)
            if (count == -1) break
            sha.update(buffer, 0, count)
            size += count
        }
        return BackupManifest.Entry(name, size, sha.digest().joinToString("") { "%02x".format(it) })
    }
}
