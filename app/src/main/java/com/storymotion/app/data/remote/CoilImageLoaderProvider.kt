package com.storymotion.app.data.remote

import android.content.Context
import coil.ImageLoader
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

object CoilImageLoaderProvider {
    @Volatile
    private var sharedImageLoader: ImageLoader? = null

    fun createNoDiskCacheOkHttpClient(): OkHttpClient =
        OkHttpClient.Builder()
            .cache(null)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(60, TimeUnit.SECONDS)
            .build()

    fun get(context: Context): ImageLoader {
        return sharedImageLoader ?: synchronized(this) {
            sharedImageLoader ?: ImageLoader.Builder(context.applicationContext)
                .okHttpClient { createNoDiskCacheOkHttpClient() }
                .crossfade(250)
                .respectCacheHeaders(false)
                .build()
                .also { sharedImageLoader = it }
        }
    }
}
