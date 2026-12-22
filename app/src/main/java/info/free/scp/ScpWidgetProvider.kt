package info.free.scp

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import info.free.scp.SCPConstants.ScpType
import info.free.scp.data.catalog.CatalogEntry
import info.free.scp.data.catalog.CatalogRepository
import info.free.scp.ui.common.cleanSnippet
import info.free.scp.ui.common.splitTitle
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** 每日一篇：系统每天刷新一次，点按直接打开那篇文章。 */
class ScpWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, widgetIds: IntArray) {
        val pending = goAsync()
        Startup.scope.launch {
            try {
                // 广播最多只有约十秒，首次安装还在解目录时先放弃，下次刷新再填
                withTimeoutOrNull(8_000) {
                    val picks = CatalogRepository.random(listOf(ScpType.SAVE_SERIES, ScpType.SAVE_SERIES_CN), widgetIds.size.coerceAtLeast(1))
                    if (picks.isNotEmpty()) widgetIds.forEachIndexed { index, id ->
                        manager.updateAppWidget(id, views(context, id, picks[index % picks.size]))
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }

    private fun views(context: Context, widgetId: Int, entry: CatalogEntry) =
        RemoteViews(context.packageName, R.layout.layout_widget).apply {
            val (number, name) = splitTitle(entry.title)
            val snippet = cleanSnippet(entry.snippet)
            setTextViewText(R.id.widget_label, number ?: context.getString(R.string.widget_label))
            setTextViewText(R.id.widget_title, name.ifEmpty { entry.title })
            setTextViewText(R.id.widget_snippet, snippet.orEmpty())
            setViewVisibility(R.id.widget_snippet, if (snippet == null) View.GONE else View.VISIBLE)
            val open = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_LINK, entry.link)
            setOnClickPendingIntent(
                android.R.id.background,
                PendingIntent.getActivity(context, widgetId, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            )
        }
}
