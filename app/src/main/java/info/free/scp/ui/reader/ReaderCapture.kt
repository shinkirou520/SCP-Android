package info.free.scp.ui.reader

import android.app.Activity
import android.app.ActivityManager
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException

/** 长图要用到的页面操作，测试里可以换成假的。单位都是 px。 */
internal interface CapturePage {
    val height: Int
    val scrollY: Int
    val scrollRange: Int
    fun scrollTo(y: Int)
}

/**
 * 长图：逐屏滚动并从窗口取像素，再拼成若干张。
 * 不用一张大 Bitmap 装整篇（长文会内存溢出），也不用 enableSlowWholeDocumentDraw（会拖慢所有页面的渲染）。
 */
internal object ReaderCapture {
    /** 单张最高像素；再高很多应用打不开。 */
    private const val MAX_IMAGE_HEIGHT = 8000
    private const val MAX_IMAGES = 9
    private const val MAX_IMAGE_WAIT = 10_000L

    /** WebView 的回调在渲染进程出问题时可能永远不来。 */
    private const val SCRIPT_TIMEOUT = 3_000L
    private const val DRAW_TIMEOUT = 2_000L
    private const val COPY_TIMEOUT = 5_000L

    /**
     * 返回需要提示用户的话，正常时为 null。协程取消即放弃，[onProgress] 是 0 到 1。
     * 无论成功、失败还是取消，都会删掉半成品并回到原来的阅读位置。
     */
    suspend fun shareLongImage(activity: Activity, web: ReaderWebView, title: String, onProgress: (Float) -> Unit): String? {
        val start = web.scrollY
        val directory = File(activity.cacheDir, "shared")
        var finished = false
        try {
            withContext(Dispatchers.IO) {
                directory.deleteRecursively()
                if (!directory.mkdirs()) throw IOException("无法创建临时目录")
            }
            // 等工具栏隐藏后的画面出来
            delay(120)
            loadEverything(web)
            val (files, complete) = capture(activity, web, directory, title, onProgress)
            share(activity, files.map { FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", it) })
            finished = true
            return if (complete) null else "文章太长，只截取了前 ${files.size} 张"
        } catch (failure: IOException) {
            return "生成长图失败：${failure.message}"
        } catch (_: OutOfMemoryError) {
            return "生成长图失败：内存不足，可以关掉其他应用再试"
        } finally {
            if (!finished) directory.deleteRecursively()
            web.scrollTo(0, start)
            // 有阅读脚本时由它按段落回到原处，比像素位置准
            web.evaluateJavascript("window.Reader&&Reader.whole(false)", null)
        }
    }

    /** 屏幕外的段落和图片平时不处理，截长图前要全部排好，否则总高度会边截边变。 */
    private suspend fun loadEverything(web: WebView) {
        withTimeoutOrNull(MAX_IMAGE_WAIT) {
            while (web.ask("window.Reader?Reader.whole(true):0").let { it != null && it != "0" && it != "null" }) delay(200)
        }
    }

    /** 超时没有回音时为 null。 */
    private suspend fun WebView.ask(script: String): String? {
        val answer = CompletableDeferred<String?>()
        evaluateJavascript(script) { answer.complete(it) }
        return withTimeoutOrNull(SCRIPT_TIMEOUT) { answer.await() }
    }

    /** 返回图片文件，以及是不是整篇都截到了。 */
    private suspend fun capture(
        activity: Activity, web: ReaderWebView, directory: File, title: String, onProgress: (Float) -> Unit
    ): Pair<List<File>, Boolean> {
        val width = web.width
        val page = object : CapturePage {
            override val height get() = web.height
            override val scrollY get() = web.scrollY
            override val scrollRange get() = web.scrollRange
            override fun scrollTo(y: Int) = web.scrollTo(0, y)
        }
        if (width <= 0 || page.height <= 0) throw IOException("页面还没有显示出来")
        val total = page.scrollRange + page.height
        val step = imageHeight(width, page.height, availableMemory(activity))
        val images = divideRoundUp(total, step).coerceAtMost(MAX_IMAGES)
        val name = title.replace(Regex("[^\\p{L}\\p{N}-]+"), "_").take(40)
        val screen = Screen(Bitmap.createBitmap(width, page.height, Bitmap.Config.ARGB_8888))
        val files = ArrayList<File>()
        var reached = 0
        try {
            for (index in 0 until images) {
                val top = index * step
                val bottom = minOf(top + step, total)
                val image = Bitmap.createBitmap(width, bottom - top, Bitmap.Config.RGB_565)
                try {
                    val canvas = Canvas(image)
                    reached = sweep(top, bottom, page) { y ->
                        if (web.width != width || web.height != screen.bitmap.height) throw IOException("截取时屏幕大小变了，请重试")
                        awaitDrawn(web)
                        copyWindow(activity, web, screen)
                        canvas.drawBitmap(screen.bitmap, 0f, (y - top).toFloat(), null)
                        onProgress(((y + page.height).toFloat() / minOf(total, images * step)).coerceIn(0f, 1f))
                    }
                    if (reached <= top) break
                    files += save(image, reached - top, File(directory, "${name}_${index + 1}.jpg"))
                } finally {
                    image.recycle()
                }
                if (reached < bottom) break // 页面比开始时短了，后面没有内容
            }
        } finally {
            screen.release()
        }
        if (files.isEmpty()) throw IOException("页面没有内容")
        return files to (reached >= total || reached >= page.scrollRange + page.height)
    }

    /**
     * 从 [top] 逐屏走到 [bottom]，返回真正走到的位置。滚不动了就停：
     * 图片加载失败、作者脚本收起内容，都可能让页面比开始时短，不能一直等下去。
     */
    internal suspend fun sweep(top: Int, bottom: Int, page: CapturePage, onScreen: suspend (scrollY: Int) -> Unit): Int {
        var y = top
        while (y < bottom) {
            page.scrollTo(minOf(y, page.scrollRange))
            val next = page.scrollY + page.height
            if (next <= y) break
            onScreen(page.scrollY)
            y = next
        }
        return minOf(y, bottom)
    }

    /** 每张图最多占可用内存的八分之一；至少两屏高，最高 [MAX_IMAGE_HEIGHT]。 */
    internal fun imageHeight(width: Int, screen: Int, available: Long): Int {
        val rows = available / 8 / (width * 2L) // RGB_565 每像素 2 字节
        return rows.coerceIn(minOf(screen * 2L, MAX_IMAGE_HEIGHT.toLong()), MAX_IMAGE_HEIGHT.toLong()).toInt()
    }

    private fun availableMemory(activity: Activity): Long {
        val info = ActivityManager.MemoryInfo()
        activity.getSystemService(ActivityManager::class.java).getMemoryInfo(info)
        return (info.availMem - info.threshold).coerceAtLeast(0)
    }

    internal fun divideRoundUp(value: Int, by: Int) = (value + by - 1) / by

    private suspend fun save(image: Bitmap, height: Int, file: File): File = withContext(Dispatchers.IO) {
        val filled = if (height < image.height) Bitmap.createBitmap(image, 0, 0, image.width, height) else image
        try {
            file.outputStream().use { if (!filled.compress(Bitmap.CompressFormat.JPEG, 90, it)) throw IOException("图片写入失败") }
        } finally {
            if (filled !== image) filled.recycle()
        }
        file
    }

    private suspend fun awaitDrawn(web: WebView) {
        val drawn = CompletableDeferred<Unit>()
        web.postVisualStateCallback(0, object : WebView.VisualStateCallback() {
            override fun onComplete(requestId: Long) {
                drawn.complete(Unit)
            }
        })
        withTimeoutOrNull(DRAW_TIMEOUT) { drawn.await() }
        delay(50) // 内容就绪后还要等合成器把这一帧送上屏幕
    }

    /** 装一屏像素的位图。系统还在往里写的时候不能回收，否则会在渲染线程上崩溃。 */
    private class Screen(val bitmap: Bitmap) {
        private var writing = false
        private var released = false

        fun begin() {
            writing = true
        }

        fun end() {
            writing = false
            if (released) bitmap.recycle()
        }

        fun release() {
            released = true
            if (!writing) bitmap.recycle()
        }
    }

    private suspend fun copyWindow(activity: Activity, web: WebView, screen: Screen) {
        val origin = IntArray(2).also(web::getLocationInWindow)
        val area = Rect(origin[0], origin[1], origin[0] + web.width, origin[1] + web.height)
        val result = CompletableDeferred<Int>()
        screen.begin()
        try {
            PixelCopy.request(activity.window, area, screen.bitmap, {
                screen.end()
                result.complete(it)
            }, Handler(Looper.getMainLooper()))
        } catch (failure: IllegalArgumentException) {
            screen.end()
            throw IOException("窗口已经关闭", failure)
        }
        val code = withTimeoutOrNull(COPY_TIMEOUT) { result.await() } ?: throw IOException("截屏没有响应")
        if (code != PixelCopy.SUCCESS) throw IOException("截屏错误 $code")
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
