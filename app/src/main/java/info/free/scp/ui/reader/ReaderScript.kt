package info.free.scp.ui.reader

import android.content.res.AssetManager

/**
 * 阅读页脚本。`assets/reader/js/` 下按职责分成几个文件，按文件名的顺序接起来，外面包一个函数，
 * 对页面来说仍然是一个 `reader.js`：不多发请求，里面的名字也不会和作者的脚本冲突。
 */
internal object ReaderScript {
    private const val FOLDER = "reader/js"
    private var joined: ByteArray? = null

    @Synchronized
    fun bytes(assets: AssetManager): ByteArray = joined ?: assets.list(FOLDER).orEmpty().sorted()
        .joinToString("", "(function () {\n'use strict';\n", "})();\n") { name ->
            assets.open("$FOLDER/$name").bufferedReader().use { it.readText() }
        }.encodeToByteArray().also { joined = it }
}
