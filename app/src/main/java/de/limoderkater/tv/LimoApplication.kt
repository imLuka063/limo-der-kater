package de.limoderkater.tv

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import dagger.hilt.android.HiltAndroidApp
import de.limoderkater.tv.core.LogBuch
import de.limoderkater.tv.data.network.HttpClients
import de.limoderkater.tv.work.RefreshWorker
import javax.inject.Inject

@HiltAndroidApp
class LimoApplication : Application(), Configuration.Provider, SingletonImageLoader.Factory {
    @Inject lateinit var workerFactory: HiltWorkerFactory
    @Inject lateinit var http: HttpClients

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    override fun onCreate() {
        super.onCreate()
        LogBuch.init(this)
        RefreshWorker.schedule(this)
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context)
        .components { add(OkHttpNetworkFetcherFactory(callFactory = { http })) }
        // Kleiner Speicheranteil, großer Festplattencache: passend für Boxen mit 2 GB RAM.
        .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.12).build() }
        .diskCache { DiskCache.Builder().directory(cacheDir.resolve("bilder")).maxSizeBytes(200L * 1024 * 1024).build() }
        .crossfade(150)
        .build()
}
