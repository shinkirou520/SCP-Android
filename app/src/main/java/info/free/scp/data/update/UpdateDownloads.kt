package info.free.scp.data.update

import android.content.Context
import android.net.ConnectivityManager
import android.os.SystemClock
import java.io.File

/** 下载时看的网络状况。 */
internal data class UpdateNetwork(val connected: Boolean, val metered: Boolean, val wifi: Boolean) {
    companion object {
        @Suppress("DEPRECATION")
        fun of(context: Context): UpdateNetwork {
            val connectivity = context.getSystemService(ConnectivityManager::class.java)
            val active = connectivity.activeNetworkInfo
            return UpdateNetwork(active?.isConnected == true, connectivity.isActiveNetworkMetered,
                active?.type == ConnectivityManager.TYPE_WIFI)
        }
    }
}

/** 下载一个文件：查网络和空间，换源重试，校验并解压，用完清掉临时文件。 */
internal class UpdateDownloads(
    private val context: Context,
    private val databases: UpdateDatabases,
    private val network: () -> UpdateNetwork
) {
    fun withAsset(
        asset: UpdateFile,
        sources: ReleaseSources,
        progress: TransferTracker,
        requireNetwork: (UpdateNetwork) -> Unit,
        checkCancelled: () -> Unit,
        action: (File) -> Unit
    ) {
        val preflight = {
            checkCancelled()
            requireNetwork(network())
        }
        preflight()
        check(context.cacheDir.usableSpace >= asset.size) { "缓存目录空间不足" }
        val zipped = File.createTempFile("scp-update-", ".part", context.cacheDir)
        try {
            val unpacked = databases.newDatabaseTemp()
            try {
                var lastNetworkCheck = SystemClock.elapsedRealtime()
                sources.fetch(preflight, onFallback = { progress.startAttempt(switchingSource = true) }) { source ->
                    downloadVerifiedAsset(
                        source, asset, zipped, unpacked, preflight, checkCancelled,
                        onBytes = { bytes ->
                            checkCancelled()
                            val now = SystemClock.elapsedRealtime()
                            if (now - lastNetworkCheck >= 250) {
                                preflight()
                                lastNetworkCheck = now
                            }
                            progress.onBytes(bytes)
                        },
                        onVerifying = progress::verifying
                    )
                }
                checkCancelled()
                progress.verified()
                action(unpacked)
            } finally {
                deleteSidecars(unpacked)
                deleteFile(unpacked)
            }
        } finally {
            deleteFile(zipped)
        }
    }
}
