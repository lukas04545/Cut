package app.cut.media

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import app.cut.core.Captions
import app.cut.core.Word
import app.cut.data.CaptionStyle
import app.cut.data.Clip

/**
 * Draws captions and the headline in output pixels (1080×1920). Both the editor preview and the export use it, so what
 * you see is what gets burned in.
 */
class OverlayRenderer(clip: Clip, words: List<Word>) {
    private val style = clip.captions
    private val captions = if (style == CaptionStyle.NONE) emptyList() else Captions.build(words, clip.startMs, clip.endMs)
    private val title = clip.title.takeIf { clip.showTitle && it.isNotBlank() }

    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = when (this@OverlayRenderer.style) {
            CaptionStyle.CLEAN -> Typeface.create("sans-serif-medium", Typeface.NORMAL)
            else -> Typeface.create("sans-serif-black", Typeface.NORMAL)
        }
        strokeJoin = Paint.Join.ROUND
    }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        textSize = 58f
        color = Color.BLACK
    }
    private val box = Paint(Paint.ANTI_ALIAS_FLAG)

    /** Two times with equal keys look the same, so nothing has to be redrawn. */
    fun key(timeMs: Long): Any? {
        val state = Captions.at(captions, timeMs)
        return Triple(state?.caption?.startMs, state?.activeWord, titleVisible(timeMs))
    }

    fun draw(canvas: Canvas, timeMs: Long) {
        if (titleVisible(timeMs)) drawTitle(canvas, title!!)
        val state = Captions.at(captions, timeMs) ?: return
        val words = state.caption.words.map { if (style == CaptionStyle.CLEAN) it.text else it.text.uppercase() }
        drawCaption(canvas, words, state.activeWord)
    }

    private fun titleVisible(timeMs: Long) = title != null && timeMs < TITLE_MS

    private fun drawCaption(canvas: Canvas, words: List<String>, active: Int) {
        text.textSize = if (style == CaptionStyle.CLEAN) 72f else 96f
        // One very long word must still fit.
        val widest = words.maxOf { text.measureText(it) }
        if (widest > MAX_WIDTH) text.textSize *= MAX_WIDTH / widest
        val space = text.textSize * 0.32f
        val lines = wrap(words, text, space)
        val lineHeight = text.textSize * 1.25f
        var y = CAPTION_Y - (lines.size - 1) * lineHeight / 2
        var index = 0
        for (line in lines) {
            var x = (OUTPUT_WIDTH - line.sumOf { text.measureText(it).toDouble() }.toFloat() - space * (line.size - 1)) / 2
            for (word in line) {
                drawWord(canvas, word, x, y, index++ == active)
                x += text.measureText(word) + space
            }
            y += lineHeight
        }
    }

    private fun drawWord(canvas: Canvas, word: String, x: Float, y: Float, active: Boolean) {
        val size = text.textSize
        if (style == CaptionStyle.BOX && active) {
            box.color = 0xFF6A3DFF.toInt()
            canvas.drawRoundRect(RectF(x - size * 0.14f, y - size * 0.86f, x + text.measureText(word) + size * 0.14f, y + size * 0.2f), 18f, 18f, box)
        }
        text.style = Paint.Style.STROKE
        text.strokeWidth = size * if (style == CaptionStyle.CLEAN) 0.09f else 0.18f
        text.color = Color.BLACK
        if (!(style == CaptionStyle.BOX && active)) canvas.drawText(word, x, y, text)
        text.style = Paint.Style.FILL
        text.color = if (style == CaptionStyle.POP && active) 0xFFFFE14A.toInt() else Color.WHITE
        canvas.drawText(word, x, y, text)
    }

    private fun drawTitle(canvas: Canvas, title: String) {
        val lines = wrap(title.split(' ').filter { it.isNotEmpty() }, titlePaint, titlePaint.measureText(" "))
            .take(4).map { it.joinToString(" ") }
        val lineHeight = 72f
        val width = lines.maxOf { titlePaint.measureText(it) }
        val center = OUTPUT_WIDTH / 2f
        box.color = Color.WHITE
        canvas.drawRoundRect(
            RectF(center - width / 2 - 36, TITLE_Y, center + width / 2 + 36, TITLE_Y + lines.size * lineHeight + 40), 24f, 24f, box,
        )
        lines.forEachIndexed { i, line ->
            canvas.drawText(line, center - titlePaint.measureText(line) / 2, TITLE_Y + 20 + lineHeight * i + 55, titlePaint)
        }
    }

    private fun wrap(words: List<String>, paint: Paint, space: Float): List<List<String>> {
        val lines = ArrayList<MutableList<String>>()
        var width = 0f
        for (word in words) {
            val w = paint.measureText(word)
            if (lines.isEmpty() || width + space + w > MAX_WIDTH) {
                lines += mutableListOf(word)
                width = w
            } else {
                lines.last() += word
                width += space + w
            }
        }
        return lines
    }

    private companion object {
        /** Keeps text clear of the buttons that TikTok, Reels and Shorts lay over the edges. */
        const val MAX_WIDTH = 860f
        const val CAPTION_Y = 1330f
        const val TITLE_Y = 250f
        const val TITLE_MS = 5_000L
    }
}
