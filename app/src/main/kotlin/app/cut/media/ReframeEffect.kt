package app.cut.media

import android.content.Context
import android.opengl.GLES20
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import app.cut.core.CropPath

/**
 * Turns the source into a 1080×1920 frame: either a crop whose centre follows [path], or, if [path] is null, the whole
 * picture over a blurred copy of itself.
 */
@UnstableApi
class ReframeEffect(private val path: CropPath?) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = Program(path, useHdr)

    private class Program(private val path: CropPath?, useHdr: Boolean) : BaseGlShaderProgram(useHdr, 1) {
        private val program = try {
            GlProgram(VERTEX, FRAGMENT)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
        private var cropWidth = 1f
        private var cropHeight = 1f

        /** Height of the whole picture in the output when it is scaled to full width. Above 1 it would not fit. */
        private var fitHeight = 1f

        override fun configure(inputWidth: Int, inputHeight: Int): Size {
            val ratio = (inputWidth.toFloat() / inputHeight) / (OUTPUT_WIDTH.toFloat() / OUTPUT_HEIGHT)
            cropWidth = minOf(1f, 1 / ratio)
            cropHeight = minOf(1f, ratio)
            fitHeight = 1 / ratio
            return Size(OUTPUT_WIDTH, OUTPUT_HEIGHT)
        }

        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            try {
                program.use()
                program.setSamplerTexIdUniform("uTex", inputTexId, 0)
                program.setBufferAttribute("aPosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
                val center = (path?.centerAt(presentationTimeUs / 1000) ?: 0.5f).coerceIn(cropWidth / 2, 1 - cropWidth / 2)
                program.setFloatsUniform("uCenter", floatArrayOf(center, 0.5f))
                program.setFloatsUniform("uCrop", floatArrayOf(cropWidth, cropHeight))
                program.setFloatUniform("uFit", if (path == null && fitHeight < 1f) fitHeight else 0f)
                program.bindAttributesAndUniforms()
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                GlUtil.checkGlError()
            } catch (e: GlUtil.GlException) {
                throw VideoFrameProcessingException(e, presentationTimeUs)
            }
        }

        override fun release() {
            super.release()
            try {
                program.delete()
            } catch (e: GlUtil.GlException) {
                throw VideoFrameProcessingException(e)
            }
        }
    }

    private companion object {
        const val VERTEX = """
            attribute vec4 aPosition;
            varying vec2 vPos;
            void main() {
                gl_Position = aPosition;
                vPos = aPosition.xy * 0.5 + 0.5;
            }
        """

        const val FRAGMENT = """
            precision highp float;
            uniform sampler2D uTex;
            uniform vec2 uCenter;
            uniform vec2 uCrop;
            uniform float uFit;
            varying vec2 vPos;
            void main() {
                vec2 cropped = uCenter + (vPos - 0.5) * uCrop;
                if (uFit == 0.0) {
                    gl_FragColor = texture2D(uTex, cropped);
                    return;
                }
                float y = (vPos.y - 0.5) / uFit + 0.5;
                if (y >= 0.0 && y <= 1.0) {
                    gl_FragColor = texture2D(uTex, vec2(vPos.x, y));
                    return;
                }
                vec3 sum = vec3(0.0);
                float total = 0.0;
                for (int i = -5; i <= 5; i++) {
                    for (int j = -5; j <= 5; j++) {
                        vec2 d = vec2(float(i), float(j)) / 5.0;
                        float weight = exp(-2.0 * dot(d, d));
                        sum += weight * texture2D(uTex, clamp(cropped + d * vec2(0.035, 0.06), 0.0, 1.0)).rgb;
                        total += weight;
                    }
                }
                gl_FragColor = vec4(sum / total * 0.5, 1.0);
            }
        """
    }
}
