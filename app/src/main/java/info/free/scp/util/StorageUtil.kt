package info.free.scp.util

import android.content.Context
import android.net.Uri
import android.os.Environment
import java.io.*

fun privatePictureDir(context: Context, fileName: String): File {
    val dir = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)
    val file = File("${dir?.path}${File.separator}$fileName")
    return file
}

@Throws(IOException::class)
fun copyFileFromUri(context: Context, fileUri: Uri, outputFile: File): Boolean {
    val input = context.contentResolver.openInputStream(fileUri) ?: return false
    input.use { source -> outputFile.outputStream().use { source.copyTo(it) } }
    return true
}

@Throws(IOException::class)
fun copyFileToUri(context: Context, inputFile: File, outputUri: Uri) {
    inputFile.inputStream().use { source ->
        val output = context.contentResolver.openOutputStream(outputUri, "wt") ?: throw IOException("无法打开输出文件")
        output.use { source.copyTo(it) }
    }
}
