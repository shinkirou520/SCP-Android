package info.free.scp

import android.app.Application
import android.content.Context
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import info.free.scp.data.discover.AndroidDiscoverDataSource
import info.free.scp.data.discover.DiscoverRepository
import info.free.scp.data.settings.AppSettings
import info.free.scp.data.update.DataUpdates
import info.free.scp.service.MediaCache
import info.free.scp.ui.reader.trimReaderMemory
import info.free.scp.util.CrashLogHandler

class ScpApplication : Application(), SingletonImageLoader.Factory {
    override fun onCreate() {
        super.onCreate()
        context = applicationContext
        CrashLogHandler.install(applicationContext)
        AppSettings.applyNightMode(this)
        Startup.run(applicationContext)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        trimReaderMemory(level)
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context)
        .components { add(OkHttpNetworkFetcherFactory(callFactory = { MediaCache.client })) }
        .diskCache(null) // 和阅读页共用 MediaCache，看过的图放大时不再下载
        .crossfade(true)
        .build()

    companion object {
        lateinit var context: Context
        internal val dataUpdates by lazy { DataUpdates(context) }
        internal val discoverRepository by lazy { DiscoverRepository(AndroidDiscoverDataSource(context)) }
    }
}
