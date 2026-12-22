package info.free.scp.util

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast

fun Context.toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

fun Context.copyText(text: String) {
    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, text))
    // Android 13 起系统自己会显示“已复制”
    if (android.os.Build.VERSION.SDK_INT < 33) toast("已复制")
}

/**
 * 在浏览器中打开。中分站链接可能被本应用自己接管，所以排除自己。
 */
fun Context.openInBrowser(url: String) {
    val view = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
    val selector = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_BROWSER)
    val targeted = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply { setSelector(selector.selector) }
    for (intent in listOf(targeted, view)) {
        try {
            startActivity(intent)
            return
        } catch (_: ActivityNotFoundException) {
            // 换下一种方式
        }
    }
    toast("没有可用的浏览器")
}
