package info.free.scp.data.backup

import android.content.Context
import android.net.Uri
import android.util.Xml
import androidx.documentfile.provider.DocumentFile
import androidx.room.RoomDatabase
import info.free.scp.BuildConfig
import info.free.scp.ScpApplication
import info.free.scp.data.update.checkpointBeforeSwap
import info.free.scp.data.update.copyBounded
import info.free.scp.data.update.deleteSidecars
import info.free.scp.data.update.hasTable
import info.free.scp.data.update.moveFile
import info.free.scp.data.update.openSqlite
import info.free.scp.data.update.requireNonEmpty
import info.free.scp.data.update.scalar
import info.free.scp.data.update.validateDatabase
import info.free.scp.data.update.useRoom
import info.free.scp.db.APP_INFO_VERSION
import info.free.scp.db.AppInfoDatabase
import info.free.scp.db.ScpTable.LIKE_AND_READ_TABLE_NAME
import info.free.scp.db.ScpTable.VIEW_LIST_TABLE_NAME
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.RandomAccessFile

interface AppDataBackupRepository {
    /** 成功时返回新建的备份文件夹名。 */
    fun backupAppData(uriTree: Uri): Result<String>
    fun findBackups(uriTree: Uri): Result<List<BackupInfo>>
    fun restoreAppData(backup: BackupInfo): Result<Unit>

    /** 上次恢复时留下的原数据的时间；没有时为 null。 */
    fun previousDataAt(): Long?
    /** 换回上次恢复之前的数据。 */
    fun restorePrevious(): Result<Unit>
}

private val backupLock = Any()

class AndroidAppDataBackupRepository(
    private val context: Context = ScpApplication.context
) : AppDataBackupRepository {
    private val databaseDirectory = context.getDatabasePath("path").parentFile!!
    private val preferencesDirectory = File(context.applicationInfo.dataDir, "shared_prefs")
    private val backupFilePlan = BackupFilePlan(databaseDirectory.path, preferencesDirectory.path)
    private val pending = File(context.filesDir, "user-data.pending")
    private val working = File(context.filesDir, "user-data.working")
    private val previous = File(context.filesDir, "user-data.previous")
    private val targets = backupFilePlan.files.map { File(it.localPath) }

    override fun backupAppData(uriTree: Uri): Result<String> = synchronized(backupLock) {
        runCatching {
            withWorkingDirectory {
                snapshotUserDatabase(context, File(working, targets.first().name))
                targets.drop(1).forEach { pref ->
                    val snapshot = File(working, pref.name)
                    val previous = File(pref.path + ".bak")
                    val source = if (previous.isFile) previous else pref
                    if (source.exists()) source.inputStream().use { copyBounded(it, snapshot, Long.MAX_VALUE) }
                    else snapshot.writeText("<map />") // Android leaves unused preferences unwritten.
                    validatePreference(snapshot)
                }
                BackupArchive.write(root(uriTree), backupFilePlan.files, working, System.currentTimeMillis(), BuildConfig.VERSION_CODE)
            }
        }
    }

    private fun root(uriTree: Uri): BackupFolder =
        DocumentFolder(context, requireNotNull(DocumentFile.fromTreeUri(context, uriTree)) { "无法打开备份目录" })

    override fun findBackups(uriTree: Uri): Result<List<BackupInfo>> = runCatching {
        BackupArchive.find(root(uriTree), backupFilePlan.files).also { check(it.isNotEmpty()) { "这个文件夹里没有完整的备份" } }
    }

    override fun restoreAppData(backup: BackupInfo): Result<Unit> = stage { BackupArchive.extract(backup, backupFilePlan.files, working) }

    override fun previousDataAt(): Long? = File(previous, targets.first().name).takeIf { it.isFile }?.let { previous.lastModified() }

    override fun restorePrevious(): Result<Unit> = stage {
        check(previousDataAt() != null) { "没有可以换回的数据" }
        targets.forEach { target ->
            val saved = File(previous, target.name)
            // 当时还没有写过的偏好文件没有副本
            if (saved.isFile) saved.copyTo(File(working, target.name)) else File(working, target.name).writeText("<map />")
        }
    }

    /** [fill] 把三个文件放进暂存目录；全部校验通过才发布，等下次冷启动替换。 */
    private fun stage(fill: () -> Unit): Result<Unit> = synchronized(backupLock) {
        runCatching {
            check(!pending.exists()) { "已有待恢复的备份，请先重启应用" }
            withWorkingDirectory {
                fill()
                val database = File(working, targets.first().name)
                requireNonEmpty(database)
                openSqlite(database).use { db ->
                    validateDatabase(database, APP_INFO_VERSION, ::requiredUserTables, db::scalar, db::hasTable)
                }
                targets.drop(1).forEach { validatePreference(File(working, it.name)) }
                probeUserDatabase(database)
                checkpointBeforeSwap(database)
                deleteSidecars(database)
                RandomAccessFile(database, "rw").use { it.fd.sync() }
                moveFile(working, pending)
            }
        }
    }

    internal fun restoreAtColdStart(report: (String) -> Unit) {
        working.deleteRecursively()
        val database = targets.first()
        RestoreSwap(pending, targets, previous).install(
            prepare = {
                check(databaseDirectory.isDirectory || databaseDirectory.mkdirs()) { "无法创建数据库目录" }
                check(preferencesDirectory.isDirectory || preferencesDirectory.mkdirs()) { "无法创建偏好目录" }
                checkpointBeforeSwap(database)
                // SharedPreferences itself uses .bak for interrupted writes. Resolve those first.
                targets.drop(1).forEach { pref ->
                    val previous = File(pref.path + ".bak")
                    if (previous.isFile) moveFile(previous, pref)
                }
            },
            clearSidecars = { if (it == database) deleteSidecars(it) },
            probe = {
                probeUserDatabase(database)
                targets.drop(1).forEach(::validatePreference)
            },
            report = report
        )
    }

    private fun <T> withWorkingDirectory(action: () -> T): T {
        check(working.deleteRecursively() && working.mkdir()) { "无法创建备份暂存目录" }
        return try {
            action()
        } finally {
            working.deleteRecursively()
        }
    }

    private fun probeUserDatabase(file: File) {
        requireNonEmpty(file)
        AppInfoDatabase.builder(context, file.absolutePath).setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
            .build().useRoom { room ->
                val database = room.openHelper.writableDatabase
                USER_TABLES.forEach { table ->
                    database.query("SELECT * FROM `$table` LIMIT 1").use { it.moveToFirst() }
                }
            }
    }
}

internal fun requiredUserTables(version: Int): List<String> = when (version) {
    in 0..4 -> listOf(VIEW_LIST_TABLE_NAME, LIKE_AND_READ_TABLE_NAME)
    5 -> USER_TABLES.take(2)
    6 -> USER_TABLES - "like_box_table"
    else -> USER_TABLES
}

private fun validatePreference(file: File) {
    requireNonEmpty(file)
    file.inputStream().use {
        val parser = Xml.newPullParser()
        parser.setInput(it, null)
        var event = parser.nextToken()
        var map = false
        var valueType = ""
        while (event != XmlPullParser.END_DOCUMENT) {
            require(event != XmlPullParser.DOCDECL) { "${file.name} 不能包含 DTD" }
            if (event == XmlPullParser.START_TAG) {
                when (parser.depth) {
                    1 -> {
                        require(!map && parser.name == "map") { "${file.name} 不是偏好文件" }
                        map = true
                    }
                    2 -> {
                        valueType = parser.name
                        val key = parser.getAttributeValue(null, "name")
                        val value = parser.getAttributeValue(null, "value")
                        val valid = when (valueType) {
                            "boolean" -> value == "true" || value == "false"
                            "int" -> value?.toIntOrNull() != null
                            "long" -> value?.toLongOrNull() != null
                            "float" -> value?.toFloatOrNull() != null
                            "string", "set" -> true
                            else -> false
                        }
                        require(key != null && valid) { "${file.name} 包含无效偏好项" }
                    }
                    3 -> require(valueType == "set" && parser.name == "string") { "${file.name} 包含无效的偏好集合" }
                    else -> error("${file.name} 包含无效的偏好项")
                }
            }
            event = parser.nextToken()
        }
        require(map) { "${file.name} 缺少 map" }
    }
}
