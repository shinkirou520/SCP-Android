package info.free.scp.ui.reader

import android.content.Context
import android.net.Uri
import info.free.scp.SCPConstants.SCP_SITE_URL
import info.free.scp.ui.nav.Navigator
import info.free.scp.ui.nav.Route
import info.free.scp.util.normalizeLink
import info.free.scp.util.openInBrowser

internal fun openReaderLink(
    uri: Uri,
    state: ReaderUiState,
    navigator: Navigator,
    context: Context,
    showImage: (String) -> Unit
) {
    when (val target = readerLinkTarget(uri.toString())) {
        ReaderLink.Previous -> state.previous?.let { navigator.replaceReader(it.link, it.title) }
        ReaderLink.Next -> state.next?.let { navigator.replaceReader(it.link, it.title) }
        is ReaderLink.Tag -> navigator.push(Route.TagDocs(Uri.decode(target.name)))
        is ReaderLink.Document -> navigator.openLinked(target.link)
        is ReaderLink.Image -> showImage(target.url)
        is ReaderLink.External -> context.openInBrowser(target.url)
        ReaderLink.Ignored -> Unit
    }
}

internal sealed interface ReaderLink {
    data object Previous : ReaderLink
    data object Next : ReaderLink
    data class Tag(val name: String) : ReaderLink
    data class Document(val link: String) : ReaderLink
    data class Image(val url: String) : ReaderLink
    data class External(val url: String) : ReaderLink
    data object Ignored : ReaderLink
}

private val imageFile = Regex("\\.(png|jpe?g|gif|webp|svg)$", RegexOption.IGNORE_CASE)

/** 站内文章在应用里打开；论坛、文件、系统页和外站交给浏览器。 */
internal fun readerLinkTarget(url: String): ReaderLink {
    val own = "${ReaderHtml.SCHEME}://"
    if (url.startsWith(own)) {
        val target = url.removePrefix(own)
        return when {
            target.startsWith("tag/") -> ReaderLink.Tag(target.removePrefix("tag/"))
            target.startsWith("previous") -> ReaderLink.Previous
            target.startsWith("next") -> ReaderLink.Next
            else -> ReaderLink.Ignored
        }
    }
    if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) return ReaderLink.Ignored
    val clean = url.substringBefore('#').substringBefore('?')
    if (imageFile.containsMatchIn(clean)) return ReaderLink.Image(url.replaceFirst("http://", "https://", ignoreCase = true))
    val host = clean.substringAfter("://").substringBefore('/').lowercase()
    if (host != SCP_SITE_URL.substringAfter("://")) return ReaderLink.External(url)
    val path = normalizeLink(clean)
    return when {
        path.isEmpty() -> ReaderLink.External(url)
        path.startsWith("/forum") || path.startsWith("/local--") || path.startsWith("/system:") ||
            path.startsWith("/feed/") || path.startsWith("/user:") -> ReaderLink.External(url)
        else -> ReaderLink.Document(path)
    }
}
