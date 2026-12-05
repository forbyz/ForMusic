package com.zukatune.app.playback

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.util.LruCache
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Scale
import coil.size.Size
import com.zukatune.app.R
import com.zukatune.app.model.Song
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Media3 [BitmapLoader] backed by the app's shared Coil [coil.ImageLoader] (`Ipv4FirstDns` +
 * `cover_cache` disk cache + memory cache).
 *
 * Ensures software `ARGB_8888`, `512×512` 1:1 center-crop (trimming 4:3 YouTube letterbox bars),
 * tiered thumbnail fallbacks (`primary -> sddefault -> hqdefault -> ic_launcher`), and non-blocking
 * pre-warming for upcoming tracks.
 */
@OptIn(UnstableApi::class)
class CoilBitmapLoader(
    private val context: Context,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) : BitmapLoader {

    private val appContext = context.applicationContext
    private val urlToVideoId = LruCache<String, String>(64)

    fun registerSongArtwork(song: Song) {
        if (song.videoId.isBlank()) return
        val primary = song.thumbnailForSize(TARGET_SIZE_PX)
        val raw = Song.normalizeThumbnailUrl(song.thumbnailUrl)
        synchronized(urlToVideoId) {
            if (primary.isNotBlank()) urlToVideoId.put(primary, song.videoId)
            if (raw.isNotBlank()) urlToVideoId.put(raw, song.videoId)
        }
    }

    fun preloadArtwork(song: Song) {
        registerSongArtwork(song)
        val url = song.thumbnailForSize(TARGET_SIZE_PX)
        if (url.isBlank()) return
        val request = buildCoilRequest(url)
        appContext.imageLoader.enqueue(request)
    }

    override fun supportsMimeType(mimeType: String): Boolean =
        Util.isBitmapFactorySupportedMimeType(mimeType)

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> {
        val future = SettableFuture.create<Bitmap>()
        scope.launch {
            try {
                val opts = BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val decoded = BitmapFactory.decodeByteArray(data, 0, data.size, opts)
                if (decoded != null) {
                    val result = centerCropToSquareArgb8888(decoded, TARGET_SIZE_PX)
                    future.set(result)
                } else {
                    future.set(fallbackAppIconBitmap(TARGET_SIZE_PX))
                }
            } catch (t: Throwable) {
                val fallback = runCatching { fallbackAppIconBitmap(TARGET_SIZE_PX) }.getOrNull()
                if (fallback != null) {
                    future.set(fallback)
                } else {
                    future.setException(t)
                }
            }
        }
        return future
    }

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
        val future = SettableFuture.create<Bitmap>()
        val rawUri = uri.toString()
        val videoId = lookupVideoId(rawUri)
        val candidates = buildCandidateUrls(rawUri, videoId)

        scope.launch {
            try {
                for (candidate in candidates) {
                    if (future.isCancelled) return@launch
                    val request = buildCoilRequest(candidate)
                    val result = runCatching { appContext.imageLoader.execute(request) }.getOrNull()
                    if (result is SuccessResult) {
                        val rawBitmap = drawableToBitmap(result.drawable)
                        if (rawBitmap != null) {
                            val squared = centerCropToSquareArgb8888(rawBitmap, TARGET_SIZE_PX)
                            future.set(squared)
                            return@launch
                        }
                    }
                }
                future.set(fallbackAppIconBitmap(TARGET_SIZE_PX))
            } catch (t: Throwable) {
                val fallback = runCatching { fallbackAppIconBitmap(TARGET_SIZE_PX) }.getOrNull()
                if (fallback != null) {
                    future.set(fallback)
                } else {
                    future.setException(t)
                }
            }
        }
        return future
    }

    private fun buildCoilRequest(url: String): ImageRequest =
        ImageRequest.Builder(appContext)
            .data(url)
            .size(Size(TARGET_SIZE_PX, TARGET_SIZE_PX))
            .scale(Scale.FILL)
            .allowHardware(false)
            .bitmapConfig(Bitmap.Config.ARGB_8888)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .build()

    private fun lookupVideoId(rawUrl: String): String? {
        val normalized = Song.normalizeThumbnailUrl(rawUrl)
        val cached = synchronized(urlToVideoId) {
            urlToVideoId.get(normalized) ?: urlToVideoId.get(rawUrl)
        }
        return cached ?: extractYouTubeVideoId(normalized)
    }

    private fun drawableToBitmap(drawable: Drawable): Bitmap? {
        if (drawable is BitmapDrawable) {
            return drawable.bitmap
        }
        val w = drawable.intrinsicWidth.takeIf { it > 0 } ?: TARGET_SIZE_PX
        val h = drawable.intrinsicHeight.takeIf { it > 0 } ?: TARGET_SIZE_PX
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        return bitmap
    }

    private fun centerCropToSquareArgb8888(source: Bitmap, targetPx: Int): Bitmap {
        val softSource = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && source.config == Bitmap.Config.HARDWARE) {
            source.copy(Bitmap.Config.ARGB_8888, false) ?: source
        } else {
            source
        }

        val w = softSource.width.coerceAtLeast(1)
        val h = softSource.height.coerceAtLeast(1)

        // Trim top/bottom black letterbox bars on 4:3 YouTube thumbnails (`hqdefault`/`sddefault`)
        var effectiveHeight = h
        var topOffset = 0
        val ratio = w.toFloat() / h.toFloat()
        if (w > h && ratio in 1.2f..1.55f && hasHorizontalLetterboxBars(softSource, w, h)) {
            val content16x9Height = (w * 9f / 16f).toInt().coerceIn(1, h)
            topOffset = (h - content16x9Height) / 2
            effectiveHeight = content16x9Height
        }

        val squareSide = minOf(w, effectiveHeight).coerceAtLeast(1)
        val cropLeft = (w - squareSide) / 2
        val cropTop = topOffset + (effectiveHeight - squareSide) / 2

        val output = Bitmap.createBitmap(targetPx, targetPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val srcRect = Rect(cropLeft, cropTop, cropLeft + squareSide, cropTop + squareSide)
        val dstRect = Rect(0, 0, targetPx, targetPx)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(softSource, srcRect, dstRect, paint)
        if (softSource !== source) {
            softSource.recycle()
        }
        return output
    }

    private fun hasHorizontalLetterboxBars(bitmap: Bitmap, width: Int, height: Int): Boolean {
        val topY = (height * 0.04f).toInt().coerceIn(0, height - 1)
        val bottomY = (height - 1 - topY).coerceIn(0, height - 1)
        val sampleXs = intArrayOf(
            (width * 0.15f).toInt().coerceIn(0, width - 1),
            (width * 0.35f).toInt().coerceIn(0, width - 1),
            (width * 0.50f).toInt().coerceIn(0, width - 1),
            (width * 0.65f).toInt().coerceIn(0, width - 1),
            (width * 0.85f).toInt().coerceIn(0, width - 1)
        )
        for (x in sampleXs) {
            if (!isNearBlack(bitmap.getPixel(x, topY)) || !isNearBlack(bitmap.getPixel(x, bottomY))) {
                return false
            }
        }
        return true
    }

    private fun isNearBlack(pixel: Int): Boolean {
        val r = Color.red(pixel)
        val g = Color.green(pixel)
        val b = Color.blue(pixel)
        return r <= BLACK_THRESHOLD && g <= BLACK_THRESHOLD && b <= BLACK_THRESHOLD
    }

    private fun fallbackAppIconBitmap(targetPx: Int): Bitmap {
        val output = Bitmap.createBitmap(targetPx, targetPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        canvas.drawColor(Color.parseColor("#151518"))
        val fullLogo = ContextCompat.getDrawable(appContext, R.drawable.ic_app_logo)
        if (fullLogo != null) {
            fullLogo.setBounds(0, 0, targetPx, targetPx)
            fullLogo.draw(canvas)
            return output
        }
        val icon = ContextCompat.getDrawable(appContext, R.mipmap.ic_launcher)
            ?: ContextCompat.getDrawable(appContext, R.drawable.ic_music_note)
        icon?.let { d ->
            val inset = (targetPx * 0.12f).toInt()
            d.setBounds(inset, inset, targetPx - inset, targetPx - inset)
            d.draw(canvas)
        }
        return output
    }

    companion object {
        const val TARGET_SIZE_PX = 512
        private const val BLACK_THRESHOLD = 18
        private val YT_IMG_VIDEO_ID_REGEX = Regex("""i\.ytimg\.com/vi(?:_webp)?/([A-Za-z0-9_-]{6,})/""")

        fun extractYouTubeVideoId(url: String): String? =
            YT_IMG_VIDEO_ID_REGEX.find(url)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }

        fun buildCandidateUrls(rawUrl: String, videoId: String?): List<String> {
            val urls = LinkedHashSet<String>()
            val normalized = Song.normalizeThumbnailUrl(rawUrl)
            if (normalized.isNotEmpty()) {
                urls.add(normalized)
            }
            val resolvedVideoId = videoId?.takeIf { it.isNotBlank() } ?: extractYouTubeVideoId(normalized)
            if (!resolvedVideoId.isNullOrBlank()) {
                urls.add("https://i.ytimg.com/vi/$resolvedVideoId/sddefault.jpg")
                urls.add("https://i.ytimg.com/vi/$resolvedVideoId/hqdefault.jpg")
            }
            return urls.toList()
        }
    }
}
