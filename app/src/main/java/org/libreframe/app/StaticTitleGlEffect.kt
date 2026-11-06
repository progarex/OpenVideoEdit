package org.libreframe.app

import android.content.Context
import android.opengl.GLES20
import androidx.annotation.OptIn
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import java.io.Closeable

@OptIn(markerClass = [UnstableApi::class])
internal class StaticTitleGlEffect(
    private val plan: SequenceRenderPlan, private val trace: SequenceRenderTrace? = SequenceRenderSession.currentTrace(),
) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        require(!useHdr) { "Static titles require the approved SDR linear BT.709 graph." }
        return NativeTextOverlayShader(plan, caption = false, trace = trace)
    }
}

@OptIn(markerClass = [UnstableApi::class])
internal class CaptionGlEffect(
    private val plan: SequenceRenderPlan, private val trace: SequenceRenderTrace? = SequenceRenderSession.currentTrace(),
) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        require(!useHdr && plan.captionTrack != null) { "Manual captions require the approved SDR native graph." }
        return NativeTextOverlayShader(plan, caption = true, trace = trace)
    }
}

internal fun verifiedTitleRaster(
    plan: SequenceRenderPlan, isCancelled: () -> Boolean = { false },
): TitleRaster? {
    val title = plan.project.sequence.staticTitle ?: return null
    val raster = StaticTitleLayout.rasterize(title, requireNotNull(plan.project.sequence.canvas), isCancelled)
    if (raster.proof != plan.titleProof) {
        raster.close()
        throw IllegalArgumentException("Title font/layout/raster changed after review. Review the title and export again; no fallback was accepted.")
    }
    return raster
}

@OptIn(markerClass = [UnstableApi::class])
private class NativeTextOverlayShader(
    private val plan: SequenceRenderPlan,
    private val caption: Boolean,
    private val trace: SequenceRenderTrace?,
) : BaseGlShaderProgram(true, 1) {
    private var texture = -1
    private var program: GlProgram? = null
    private var raster: TitleRaster? = null
    private var activeId: String? = null
    private var bitmapOwner: Closeable? = null
    private var textureOwner: Closeable? = null
    private var released = false

    init {
        try {
            program = GlProgram(VERTEX, FRAGMENT)
            requireNotNull(program).setBufferAttribute("aPosition", GlUtil.getNormalizedCoordinateBounds(), 4)
            if (!caption) load(requireNotNull(plan.project.sequence.staticTitle).id)
        } catch (error: Throwable) {
            try { closeInk() } catch (cleanup: Throwable) { error.addSuppressed(cleanup) }
            try { program?.delete(); program = null } catch (cleanup: Throwable) {
                retainUncertain(cleanup)
                error.addSuppressed(cleanup)
            }
            throw error
        }
    }

    private fun load(id: String) {
        check(raster == null && texture == -1 && bitmapOwner == null && textureOwner == null)
        bitmapOwner = TextOverlayResources.acquire(caption, false, plan.profile.width, plan.profile.height, trace)
        try {
            raster = if (!caption) requireNotNull(verifiedTitleRaster(plan)) else {
                val track = requireNotNull(plan.captionTrack)
                val cue = track.cues.single { it.id == id }
                StaticTitleLayout.rasterize(cue.asTitle(track.style), requireNotNull(plan.project.sequence.canvas)).also {
                    if (it.proof != requireNotNull(plan.captionProof).cues.single { proof -> proof.cueId == id }.titleProof) {
                        it.close()
                        throw IllegalArgumentException("CAPTION_FONT_CHANGED: Cue $id font/layout/raster changed after review; no fallback.")
                    }
                }
            }
            textureOwner = TextOverlayResources.acquire(caption, true, plan.profile.width, plan.profile.height, trace)
            texture = GlUtil.generateTexture()
            GlUtil.setTexture(texture, requireNotNull(raster).bitmap)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GlUtil.checkGlError()
            activeId = id
        } catch (error: Throwable) {
            try { closeInk() } catch (cleanup: Throwable) { error.addSuppressed(cleanup) }
            throw error
        }
    }

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        require(inputWidth == plan.profile.width && inputHeight == plan.profile.height) {
            "Text overlay input geometry differs from the reviewed canvas."
        }
        return Size(inputWidth, inputHeight)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            val index = plan.schedule.selectedFrameIndex(presentationTimeUs)
            val projectTime = index?.let {
                if (caption) renderFrameTimeUs(it) else plan.schedule.frame(it).projectTimeUs
            }
            val cue = if (caption && projectTime != null) plan.captionTrack?.activeAt(projectTime) else null
            if (caption && cue?.id != activeId) {
                closeInk()
                if (cue != null) load(cue.id)
            }
            val visible = if (caption) cue != null else projectTime != null &&
                requireNotNull(plan.project.sequence.staticTitle).visibleAt(projectTime)
            val gl = requireNotNull(program)
            gl.use()
            gl.setSamplerTexIdUniform("uVideo", inputTexId, 0)
            gl.setSamplerTexIdUniform("uTitle", if (texture == -1) inputTexId else texture, 1)
            gl.setFloatUniform("uVisible", if (visible) 1f else 0f)
            gl.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GlUtil.checkGlError()
        } catch (error: Exception) { throw VideoFrameProcessingException(error, presentationTimeUs) }
    }

    private fun closeInk() {
        try {
            if (texture != -1) {
                GlUtil.deleteTexture(texture)
                texture = -1
            }
            textureOwner?.close()
            textureOwner = null
            raster?.close()
            raster = null
            bitmapOwner?.close()
            bitmapOwner = null
            activeId = null
        } catch (error: Throwable) {
            // Unacknowledged texture ownership cannot be replaced with a transparent cue.
            retainUncertain(error)
            throw error
        }
    }

    override fun release() {
        if (released) return
        var failure: Throwable? = null
        try { super.release() } catch (error: Throwable) { failure = error }
        try { closeInk() } catch (error: Throwable) {
            if (failure == null) failure = error else failure.addSuppressed(error)
        }
        try { program?.delete(); program = null } catch (error: Throwable) {
            if (failure == null) failure = error else failure.addSuppressed(error)
        }
        if (failure != null) {
            retainUncertain(failure)
            throw failure
        }
        released = true
    }

    private fun retainUncertain(error: Throwable) {
        TextOverlayResources.retainUncertain(this)
        SequenceRenderSession.poison(error)
    }

    companion object {
        private const val VERTEX = """
            attribute vec4 aPosition;
            varying vec2 vUv;
            void main() {
                gl_Position = aPosition;
                vUv = aPosition.xy * 0.5 + 0.5;
            }
        """
        private const val FRAGMENT = """
            precision highp float;
            uniform sampler2D uVideo;
            uniform sampler2D uTitle;
            uniform float uVisible;
            varying vec2 vUv;
            ${EditingGlSnippets.PREMULTIPLIED_SRGB_INK}
            void main() {
                vec3 video = texture2D(uVideo, vUv).rgb;
                if (uVisible <= 0.0) { gl_FragColor = vec4(video, 1.0); return; }
                vec4 ink = texture2D(uTitle, vec2(vUv.x, 1.0 - vUv.y));
                float alpha = ink.a * uVisible;
                vec3 linear = linearInk(ink);
                gl_FragColor = vec4(video * (1.0 - alpha) + linear * alpha, 1.0);
            }
        """
    }
}
