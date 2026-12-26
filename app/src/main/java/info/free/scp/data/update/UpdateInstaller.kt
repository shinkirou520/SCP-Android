package info.free.scp.data.update

import android.content.Context
import java.io.File

/** 把下载好的文件装进数据库：目录库整个替换（下次冷启动生效），正文按块写入。 */
internal class UpdateInstaller(
    private val context: Context,
    private val databases: UpdateDatabases,
    private val importer: DetailPartImporter,
    private val network: () -> UpdateNetwork,
    private val wifiOnly: () -> Boolean
) {
    private val downloads = UpdateDownloads(context, databases, network)

    fun stageCatalog(current: UpdateManifest, allowMetered: Boolean, sources: ReleaseSources, progress: TransferTracker, checkCancelled: () -> Unit) {
        downloads.withAsset(current.catalog, sources, progress, {
            check(it.connected && (allowMetered || !it.metered)) { "网络已变更，请重新确认目录下载" }
        }, checkCancelled) { file ->
            databases.prepareCatalog(file, current.catalogVersion, checkCancelled)
        }
    }

    fun installPart(
        current: UpdateManifest,
        part: DetailPart,
        sources: ReleaseSources,
        progress: TransferTracker,
        checkCancelled: () -> Unit
    ) = duringDetailPartInstall(databases.detailNeedsRebuild) {
        requirePartNetwork(network())
        val storage = databases.detailFile.parentFile?.takeIf(File::isDirectory) ?: context.filesDir
        check(enoughPartSpace(part.file.rawSize, storage.usableSpace)) {
            "可用空间不足，需要正文块原始大小的 3 倍加 50 MiB"
        }
        downloads.withAsset(part.file, sources, progress, ::requirePartNetwork, checkCancelled) { file ->
            importer.validate(file, current, part)
            checkCancelled()
            progress.merging()
            importer.install(file, current, part)
        }
    }

    fun requirePartNetwork(current: UpdateNetwork) {
        check(current.connected) { "请先连接网络" }
        check(!wifiOnly() || current.wifi) { "请连接 Wi-Fi，或关闭正文仅 Wi-Fi 下载" }
    }
}
