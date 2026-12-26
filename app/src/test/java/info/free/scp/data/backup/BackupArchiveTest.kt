package info.free.scp.data.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.ZoneOffset

class BackupArchiveTest {
    @get:Rule val temp = TemporaryFolder()

    private val plan = BackupFilePlan("/databases", "/shared_prefs").files
    private val names = plan.map { it.fileName }

    private fun source(mark: String) = temp.newFolder().also { folder -> names.forEach { File(folder, it).writeText("$mark $it") } }

    private fun write(root: BackupFolder, mark: String, now: Long) = BackupArchive.write(root, plan, source(mark), now, 100, ZoneOffset.UTC)

    @Test fun everyBackupGetsItsOwnFolderAndTheNewestComesFirst() {
        val root = temp.newFolder("tree")
        assertEquals("scp-backup-19700101-000001", write(DiskFolder(root), "first", 1_000))
        write(DiskFolder(root), "second", 60_000)

        val found = BackupArchive.find(DiskFolder(root), plan)
        assertEquals(listOf(60_000L, 1_000L), found.map { it.createdAt })
        val into = temp.newFolder()
        BackupArchive.extract(found.last(), plan, into)
        assertEquals("第一次的备份没有被第二次覆盖", names.map { "first $it" }, names.map { File(into, it).readText() })
        // 直接选中某个备份文件夹也行
        assertEquals(60_000L, BackupArchive.find(DiskFolder(root.listFiles()!!.first { "000100" in it.name }), plan).single().createdAt)
    }

    @Test fun aFailureAnywhereLeavesEarlierBackupsIntactAndNoHalfBackup() {
        val root = temp.newFolder("tree")
        write(DiskFolder(root), "good", 1_000)
        val before = root.walk().filter { it.isFile }.associate { it.path to it.readText() }
        // 依次在写第 1 到第 4 个文件时断开（三个数据文件和清单）
        for (failAt in 1..4) {
            val failure = assertThrows(IllegalStateException::class.java) { write(DiskFolder(root, Faults(failAt)), "bad", 60_000) }
            assertTrue(failure.message!!, "以前的备份不受影响" in failure.message!!)
            assertEquals(before, root.walk().filter { it.isFile }.associate { it.path to it.readText() })
        }
    }

    @Test fun aFolderTheAppCouldNotFinishOrCleanUpIsNotOffered() {
        val root = temp.newFolder("tree")
        write(DiskFolder(root), "good", 1_000)
        // 进程被杀：文件写了，清单还没写，也没机会清理
        File(root, "${BackupArchive.PREFIX}19700101-000100").apply { mkdir() }.let { half -> names.forEach { File(half, it).writeText("half") } }
        assertEquals(listOf(1_000L), BackupArchive.find(DiskFolder(root), plan).map { it.createdAt })
    }

    @Test fun silentCorruptionIsCaughtWhenWritingAndWhenRestoring() {
        val root = temp.newFolder("tree")
        assertThrows(IllegalStateException::class.java) { write(DiskFolder(root, Faults(corruptAt = 2)), "bad", 1_000) }
        assertTrue(root.list()!!.isEmpty())

        write(DiskFolder(root), "good", 1_000)
        val info = BackupArchive.find(DiskFolder(root), plan).single()
        File(root, "${info.folderName}/${names[1]}").writeText("gooD ${names[1]}")
        val failure = assertThrows(IllegalStateException::class.java) { BackupArchive.extract(info, plan, temp.newFolder()) }
        assertTrue(failure.message!!, "不一致" in failure.message!!)
    }

    @Test fun theOldThreeFileBackupStillWorks() {
        val root = source("old")
        val info = BackupArchive.find(DiskFolder(root), plan).single()
        assertTrue(info.legacy)
        val into = temp.newFolder()
        BackupArchive.extract(info, plan, into)
        assertEquals(names.map { "old $it" }, names.map { File(into, it).readText() })

        write(DiskFolder(root), "new", 1_000)
        assertEquals("新旧并存时新的在前", listOf(false, true), BackupArchive.find(DiskFolder(root), plan).map { it.legacy })
        File(root, names[2]).delete()
        assertFalse(BackupArchive.find(DiskFolder(root), plan).any { it.legacy })
    }

    @Test fun backupsFromANewerFormatAreRefused() {
        val root = temp.newFolder("tree")
        File(root, BackupArchive.MANIFEST).writeText("""{"version":2,"createdAt":1,"app":200,"files":[],"more":1}""")
        val failure = assertThrows(IllegalStateException::class.java) { BackupArchive.find(DiskFolder(root), plan) }
        assertTrue(failure.message!!, "更新版本" in failure.message!!)
    }
}

/** [failAt]、[corruptAt] 数的是第几次写文件。 */
private class Faults(val failAt: Int = 0, val corruptAt: Int = 0) {
    var writes = 0
}

private class DiskFolder(private val folder: File, private val faults: Faults = Faults()) : BackupFolder {
    override val name: String get() = folder.name
    override fun folders() = folder.listFiles().orEmpty().filter { it.isDirectory }.map { DiskFolder(it, faults) }
    override fun files() = folder.listFiles().orEmpty().filter { it.isFile }.associate { it.name to it.lastModified() }
    override fun createFolder(name: String) = DiskFolder(File(folder, name).apply { check(mkdir()) }, faults)
    override fun read(name: String): InputStream = File(folder, name).inputStream()
    override fun delete() { folder.deleteRecursively() }
    override fun write(name: String, mimeType: String, source: File) {
        val text = source.readText()
        when (++faults.writes) {
            faults.failAt -> {
                File(folder, name).writeText(text.take(3))
                throw IOException("存储已断开")
            }
            faults.corruptAt -> File(folder, name).writeText(text.reversed())
            else -> File(folder, name).writeText(text)
        }
    }
}
