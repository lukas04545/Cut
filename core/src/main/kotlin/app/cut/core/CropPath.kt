package app.cut.core

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.sqrt

/** A face in one video frame; all values are fractions of the frame. [mouth] is mouth-to-nose distance over face height. */
data class Face(val centerX: Float, val width: Float, val height: Float, val mouth: Float?)

/** [shotStart] marks the first frame after an edit in the source video. */
data class FaceFrame(val timeMs: Long, val faces: List<Face>, val shotStart: Boolean = false)

/** Where the crop is centred horizontally (0..1) from [timeMs] on. Between keys it glides, unless the later key is a [cut]. */
@Serializable
data class CropKey(val timeMs: Long, val centerX: Float, val cut: Boolean)

@Serializable
data class CropPath(val keys: List<CropKey>) {
    fun centerAt(timeMs: Long): Float {
        if (keys.isEmpty()) return 0.5f
        val next = keys.indexOfFirst { it.timeMs > timeMs }
        if (next == 0) return keys.first().centerX
        if (next < 0) return keys.last().centerX
        val a = keys[next - 1]
        val b = keys[next]
        if (b.cut) return a.centerX
        val f = (timeMs - a.timeMs).toFloat() / (b.timeMs - a.timeMs)
        val eased = f * f * (3 - 2 * f)
        return a.centerX + (b.centerX - a.centerX) * eased
    }

    companion object {
        val CENTER = CropPath(emptyList())
    }
}

/** Spots edits in the source by comparing coarse brightness samples of consecutive frames. */
class ShotDetector {
    private var previous: IntArray? = null

    fun isNewShot(samples: IntArray): Boolean {
        val before = previous
        previous = samples
        if (before == null || before.size != samples.size) return false
        var difference = 0L
        for (i in samples.indices) difference += abs(samples[i] - before[i])
        return difference > THRESHOLD * samples.size
    }

    private companion object {
        /** Mean change on a 0..255 scale. People moving stay in single digits; a different camera is far above. */
        const val THRESHOLD = 18
    }
}

/**
 * Turns face detections into camera moves: stay on whoever is talking, hold still while they sway, glide when they
 * really move, and cut (never whip-pan) when somebody else takes over.
 */
object CropPlanner {
    private const val SPEECH_WINDOW_MS = 1_200L
    private const val SWITCH_AFTER_MS = 800L
    private const val GLIDE_MS = 500L

    private class Track(var x: Float, var width: Float, var lastSeen: Long) {
        val samples = ArrayList<Pair<Long, Face>>()
    }

    /** [cropWidth] is the width of the crop as a fraction of the frame. */
    fun plan(frames: List<FaceFrame>, cropWidth: Float): CropPath {
        if (cropWidth >= 1f) return CropPath.CENTER
        val tracks = track(frames)
        if (tracks.isEmpty()) return CropPath.CENTER
        val keys = ArrayList<CropKey>()
        var current: Track? = null
        var rival: Track? = null
        var rivalSince = 0L
        var aim = 0.5f
        // Whatever framing comes first in a shot applies from the shot's first frame, even if the face is found later.
        var pendingShot: Long? = 0L

        for (frame in frames) {
            val now = frame.timeMs
            if (frame.shotStart) {
                current = null
                pendingShot = now
            }
            val visible = tracks.filter { t -> t.samples.any { it.first == now } }
            if (visible.isEmpty()) continue
            val scores = visible.associateWith { presence(it, now) }
            val best = scores.maxBy { it.value }.key
            val held = current

            if (held == null || held !in visible && now - held.lastSeenBefore(now) > SWITCH_AFTER_MS) {
                // Nobody framed yet in this shot, or they walked out of it.
                current = best
                rival = null
                aim = clamp(best.xAt(now), cropWidth)
                keys += CropKey(pendingShot ?: now, aim, cut = true)
                pendingShot = null
                continue
            }
            if (held !in visible) continue

            if (best !== held && scores.getValue(best) > 1.4f * scores.getValue(held)) {
                if (rival !== best) {
                    rival = best
                    rivalSince = now
                }
                if (now - rivalSince >= SWITCH_AFTER_MS) {
                    current = best
                    rival = null
                    val x = clamp(best.xAt(now), cropWidth)
                    // Two people close together already share the frame; no cut needed.
                    if (abs(x - aim) > cropWidth * 0.25f) {
                        aim = x
                        keys += CropKey(now, aim, cut = true)
                    }
                    continue
                }
            } else {
                rival = null
            }

            val x = clamp(held.xAt(now), cropWidth)
            if (abs(x - aim) > cropWidth * 0.15f) {
                val from = maxOf(now - GLIDE_MS, (keys.lastOrNull()?.timeMs ?: 0) + 1)
                if (from < now) keys += CropKey(from, aim, cut = false)
                aim = x
                keys += CropKey(maxOf(now, from + 1), aim, cut = false)
            }
        }
        return CropPath(keys)
    }

    private fun track(frames: List<FaceFrame>): List<Track> {
        val tracks = ArrayList<Track>()
        var shot = 0L
        for (frame in frames) {
            if (frame.shotStart) shot = frame.timeMs
            val free = tracks.filterTo(ArrayList()) { it.lastSeen >= maxOf(shot, frame.timeMs - 2_000) }
            for (face in frame.faces.sortedByDescending { it.width }) {
                val match = free.minByOrNull { abs(it.x - face.centerX) }
                    ?.takeIf { abs(it.x - face.centerX) < maxOf(it.width, face.width) && face.width / it.width in 0.6f..1.7f }
                val track = match ?: Track(face.centerX, face.width, frame.timeMs).also { tracks += it }
                free -= track
                track.x = face.centerX
                track.width = face.width
                track.lastSeen = frame.timeMs
                track.samples += frame.timeMs to face
            }
        }
        return tracks
    }

    /** Bigger faces matter more; a moving mouth matters most. */
    private fun presence(track: Track, now: Long): Float {
        val near = track.samples.filter { abs(it.first - now) <= SPEECH_WINDOW_MS }
        val mouths = near.mapNotNull { it.second.mouth }
        val motion = if (mouths.size < 3) 0f else mouths.zipWithNext { a, b -> abs(a - b) }.average().toFloat()
        val size = near.map { it.second.width }.average().toFloat()
        return sqrt(size) * (0.02f + motion)
    }

    private fun Track.lastSeenBefore(now: Long) = samples.last { it.first <= now }.first

    /** Average over a few samples: single detections jitter. */
    private fun Track.xAt(now: Long) =
        samples.filter { abs(it.first - now) <= 300 }.map { it.second.centerX }.average().toFloat()

    private fun clamp(x: Float, cropWidth: Float) = x.coerceIn(cropWidth / 2, 1 - cropWidth / 2)
}
