package app.cut.media

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.IOException

class MissingTrackException(kind: String) : IOException("This video has no $kind track")

/**
 * Decodes the first [kind] ("audio" or "video") track from the sync point at or before [startUs] up to [endUs].
 * [onOutput] gets every decoded buffer with its current format and must not release it.
 */
internal fun decodeTrack(
    context: Context,
    uri: Uri,
    kind: String,
    startUs: Long,
    endUs: Long,
    configure: (MediaFormat) -> Unit = {},
    onOutput: (codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo, format: MediaFormat) -> Unit,
) {
    val extractor = MediaExtractor()
    var codec: MediaCodec? = null
    try {
        extractor.setDataSource(context, uri, null)
        val track = (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("$kind/") == true
        } ?: throw MissingTrackException(kind)
        val input = extractor.getTrackFormat(track).also(configure)
        extractor.selectTrack(track)
        extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        codec = MediaCodec.createDecoderByType(input.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(input, null, null, 0)
        codec.start()

        val info = MediaCodec.BufferInfo()
        var format = codec.outputFormat
        var inputDone = false
        while (true) {
            if (!inputDone) {
                val index = codec.dequeueInputBuffer(5_000)
                if (index >= 0) {
                    val size = extractor.readSampleData(codec.getInputBuffer(index)!!, 0)
                    // Frames can be stored out of order, so read a little past the end.
                    if (size < 0 || extractor.sampleTime > endUs + 500_000) {
                        codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val index = codec.dequeueOutputBuffer(info, 5_000)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) format = codec.outputFormat
            if (index < 0) continue
            try {
                if (info.size > 0 && info.presentationTimeUs < endUs) onOutput(codec, index, info, format)
            } finally {
                codec.releaseOutputBuffer(index, false)
            }
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0 || info.presentationTimeUs >= endUs) return
        }
    } finally {
        codec?.release()
        extractor.release()
    }
}
