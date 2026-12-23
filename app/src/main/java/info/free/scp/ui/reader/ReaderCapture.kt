package info.free.scp.ui.reader

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.webkit.WebView
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume

/**
 * 长图：逐屏滚动并从窗口取像素，再拼成若干张。
 * 不用一张大 Bitmap 装整篇（长文会内存溢出），也不用 enableSlowWholeDocumentDraw（会拖慢所有页面的渲染）。
 */
internal object ReaderCapture {
    /** 单张最高像素；再高很多应用打不开。 */
    private const val MAX_IMAGE_HEIGHT = 8000
    private const val MAX_IMAGES = 9
    private const val MAX_IMAGE_WAIT = 10_000L

    /** 返回需要提示用户的话，正常时为 null。 */
    suspend fun shareLongImage(activity: Activity, web: ReaderWebView, title: String): String? {
        val start = web.scrollY
        val directory = File(activity.cacheDir, "shared")
        return try {
            withContext(Dispatchers.IO) {
                directory.deleteRecursively()
                if (!directory.mkdirs()) throw IOException("无法创建临时目录")
            }
            // 等工具栏隐藏后的画面出来
            delay(120)
            loadEverything(web)
            val files = capture(activity, web, directory, title)
            share(activity, files.map { FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", it) })
            if (web.scrollRange + web.height > files.size.toLong() * MAX_IMAGE_HEIGHT) {
                "文章太长，只截取了前 ${files.size} 张"
            } else null
        } catch (failure: IOException) {
            "生成长图失败：${failure.message}"
        } finally {
            web.evaluateJavascript("window.Reader&&Reader.whole(false)", null)
            web.scrollTo(0, start)
        }
    }

    /** 屏幕外的段落和图片平时不处理，截长图前要全部排好，否则总高度会边截边变。 */
    private suspend fun loadEverything(web: WebView) {
        withTimeoutOrNull(MAX_IMAGE_WAIT) {
            while (web.ask("window.Reader?Reader.whole(true):0").let { it != "0" && it != "null" }) delay(200)
        }
    }

    private suspend fun WebView.ask(script: String): String =
        suspendCancellableCoroutine { continuation -> evaluateJavascript(script) { continuation.resume(it) } }

    private suspend fun capture(activity: Activity, web: ReaderWebView, directory: File, title: String): List<File> {
        val total = web.scrollRange + web.height
        val images = divideRoundUp(total, MAX_IMAGE_HEIGHT).coerceAtMost(MAX_IMAGES)
        val screen = Bitmap.createBitmap(web.width, web.height, Bitmap.Config.ARGB_8888)
        val name = title.replace(Regex("[^\\p{L}\\p{N}-]+"), "_").take(40)
        try {
            return List(images) { index ->
                val top = index * MAX_IMAGE_HEIGHT
                val bottom = minOf(top + MAX_IMAGE_HEIGHT, total)
                val image = Bitmap.createBitmap(web.width, bottom - top, Bitmap.Config.RGB_565)
                val canvas = Canvas(image)
                var y = top
                while (y < bottom) {
                    web.scrollTo(0, minOf(y, web.scrollRange))
                    awaitDrawn(web)
                    copyWindow(activity, web, screen)
                    canvas.drawBitmap(screen, 0f, (web.scrollY - top).toFloat(), null)
                    y = web.scrollY + web.height
                }
                withContext(Dispatchers.IO) {
                    File(directory, "${name}_${index + 1}.jpg").also { file ->
                        file.outputStream().use { image.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                        image.recycle()
                    }
                }
            }
        } finally {
            screen.recycle()
        }
    }

    internal fun divideRoundUp(value: Int, by: Int) = (value + by - 1) / by

    private suspend fun awaitDrawn(web: WebView) {
        suspendCancellableCoroutine { continuation ->
            web.postVisualStateCallback(0, object : WebView.VisualStateCallback() {
                override fun onComplete(requestId: Long) {
                    if (continuation.isActive) continuation.resume(Unit)
                }
            })
        }
        delay(50) // 内容就绪后还要等合成器把这一帧送上屏幕
    }

    private suspend fun copyWindow(activity: Activity, web: WebView, target: Bitmap) {
        val origin = IntArray(2).also(web::getLocationInWindow)
        val area = Rect(origin[0], origin[1], origin[0] + web.width, origin[1] + web.height)
        val result = suspendCancellableCoroutine { continuation ->
            PixelCopy.request(activity.window, area, target, { continuation.resume(it) }, Handler(Looper.getMainLooper()))
        }
        if (result != PixelCopy.SUCCESS) throw IOException("截屏错误 $result")
    }

    private fun share(activity: Activity, images: List<Uri>) {
        val intent = if (images.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, images.single())
        else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(images))
        intent.type = "image/jpeg"
        intent.clipData = ClipData.newRawUri(null, images.first()).apply { images.drop(1).forEach { addItem(ClipData.Item(it)) } }
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        activity.startActivity(Intent.createChooser(intent, "分享长图"))
    }
}
