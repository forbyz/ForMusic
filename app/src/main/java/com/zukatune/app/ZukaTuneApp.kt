package com.zukatune.app

import android.app.Application
import android.graphics.Bitmap
import android.os.Build
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.zukatune.app.data.network.NetworkClient

class ZukaTuneApp : Application(), ImageLoaderFactory {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        // Keep isolated `:login` process lightweight: do not instantiate AppContainer there
        if (!isIsolatedLoginProcess()) {
            container = AppContainer(this)
        }
    }

    private fun isIsolatedLoginProcess(): Boolean {
        val processName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            getProcessName()
        } else {
            ""
        }
        return processName.endsWith(":login")
    }

    /**
     * Memory-capped Coil ImageLoader:
     * - RGB_565 (50% less bitmap RAM than ARGB_8888)
     * - 12 MB RAM cache max
     * - 32 MB disk cache max
     * - Shares the single OkHttpClient instance
     */
    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .okHttpClient { NetworkClient.okHttpClient }
            .bitmapConfig(Bitmap.Config.RGB_565)
            .allowHardware(true)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizeBytes(12 * 1024 * 1024)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("cover_cache"))
                    .maxSizeBytes(32L * 1024 * 1024)
                    .build()
            }
            .respectCacheHeaders(false)
            .crossfade(120)
            .build()
    }
}
