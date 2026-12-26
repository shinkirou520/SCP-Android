package info.free.scp.data.update

import android.content.Context
import android.content.SharedPreferences
import java.io.File

private const val LAST_CHECK = "last_manifest_check"

/** 更新清单：本机缓存的那份，和什么时候该重新去取。 */
internal class ManifestStore(private val context: Context, private val prefs: SharedPreferences) {
    private val file = File(context.filesDir, "scp-update-manifest.json")
    var current: UpdateManifest? = null
        private set

    fun load() {
        if (current == null) current = readCachedManifest(file)
    }

    fun isStale(now: Long): Boolean = shouldCheckManifest(file, current, prefs.getLong(LAST_CHECK, 0L), now)

    fun checkedRecently(now: Long): Boolean = !checkDue(prefs.getLong(LAST_CHECK, 0L), now)

    fun fetch(sources: ReleaseSources, now: Long, preflight: () -> Unit) {
        check(prefs.edit().putLong(LAST_CHECK, now).commit()) { "无法保存数据检查时间" }
        val temporary = File.createTempFile("scp-update-", ".part", context.cacheDir)
        try {
            val parsed = sources.fetchManifest(temporary, preflight = preflight)
            moveFile(temporary, file)
            current = parsed
        } finally {
            deleteFile(temporary)
        }
    }
}
