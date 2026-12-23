package app.cut.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.IOException

data class VideoInfo(val name: String, val durationMs: Long, val width: Int, val height: Int)

object VideoFiles {
    fun read(context: Context, uri: Uri): VideoInfo = MediaMetadataRetriever().use { retriever ->
        try {
            retriever.setDataSource(context, uri)
        } catch (e: RuntimeException) {
            throw IOException("This file can't be opened as a video", e)
        }
        fun number(key: Int) = retriever.extractMetadata(key)?.toLongOrNull() ?: 0
        val width = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH).toInt()
        val height = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT).toInt()
        val duration = number(MediaMetadataRetriever.METADATA_KEY_DURATION)
        if (width == 0 || height == 0 || duration == 0L) throw IOException("This file has no video in it")
        if (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == null) {
            throw IOException("This video has no sound, so there is no speech to clip")
        }
        val sideways = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0L
        VideoInfo(name(context, uri), duration, if (sideways) height else width, if (sideways) width else height)
    }

    /** Best effort: a missing thumbnail is not worth failing over. */
    fun saveThumbnails(context: Context, uri: Uri, timesMs: Map<File, Long>) {
        MediaMetadataRetriever().use { retriever ->
            runCatching { retriever.setDataSource(context, uri) }.onFailure { return }
            for ((file, timeMs) in timesMs) runCatching {
                val frame = retriever.getScaledFrameAtTime(timeMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 640, 640)
                frame?.let { bitmap -> file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 80, it) } }
            }
        }
    }

    private fun name(context: Context, uri: Uri): String {
        val shown = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
        return (shown ?: uri.lastPathSegment ?: "Video").substringBeforeLast('.')
    }
}
