package com.rakibfriendgroup.batashvr.vr

import android.graphics.Bitmap
import android.opengl.GLES20
import android.opengl.GLUtils as AndroidGLUtils
import android.opengl.Matrix
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * Shared OpenGL ES 2.0 helpers (Team A). Team D (cinema) uses this same API:
 * [compileProgram], [createTexture], [DISTORTION_FS] / [DISTORTION_VS] and the
 * fullscreen-quad helpers. Names here are part of the architecture contract —
 * do not rename.
 *
 * All functions must be called on the GL thread, except the pure matrix helpers.
 */
object GlUtils {

    /**
     * Vertex shader for a fullscreen quad. Attributes: `aPos` (vec2, clip space
     * -1..1), `aTexCoord` (vec2, 0..1 with (0,0) at bottom-left, matching an
     * FBO texture rendered by GL).
     */
    const val QUAD_VS: String =
        "attribute vec2 aPos;\n" +
            "attribute vec2 aTexCoord;\n" +
            "varying vec2 vTexCoord;\n" +
            "void main() {\n" +
            "    vTexCoord = aTexCoord;\n" +
            "    gl_Position = vec4(aPos, 0.0, 1.0);\n" +
            "}\n"

    /** Same as [QUAD_VS]; named for use together with [DISTORTION_FS]. */
    const val DISTORTION_VS: String = QUAD_VS

    /** Alias of [QUAD_VS]. */
    const val FULLSCREEN_QUAD_VS: String = QUAD_VS

    /**
     * Barrel-distortion fragment shader for one eye.
     *
     * Uniforms:
     * - `uTexture`   sampler2D — the eye image (FBO colour texture), v=0 at bottom.
     * - `uStrength`  float — barrel strength k (0 = straight blit, ~0.22 typical).
     * - `uChromatic` float — 1.0 enables chromatic-aberration correction, 0.0 off.
     * - `uVignette`  float — 1.0 enables vignette, 0.0 off.
     * - `uEyeCenter` vec2 — lens centre in texture space, normally (0.5, 0.5).
     *
     * Sampling radius is scaled by (1 + k*r^2), which pulls the image corners
     * inward (barrel pre-warp) to cancel the pincushion of a VR-Box lens.
     * Samples that fall outside the texture are rendered black.
     */
    const val DISTORTION_FS: String =
        "precision mediump float;\n" +
            "varying vec2 vTexCoord;\n" +
            "uniform sampler2D uTexture;\n" +
            "uniform float uStrength;\n" +
            "uniform float uChromatic;\n" +
            "uniform float uVignette;\n" +
            "uniform vec2 uEyeCenter;\n" +
            "void main() {\n" +
            "    vec2 p = vTexCoord - uEyeCenter;\n" +
            "    float r2 = dot(p, p) * 4.0;\n" +
            "    float scale = 1.0 + uStrength * r2;\n" +
            "    float ca = uChromatic * (0.006 + uStrength * 0.045);\n" +
            "    vec2 uvG = uEyeCenter + p * scale;\n" +
            "    vec2 uvR = uEyeCenter + p * scale * (1.0 + ca);\n" +
            "    vec2 uvB = uEyeCenter + p * scale * (1.0 - ca);\n" +
            "    vec3 col;\n" +
            "    col.r = texture2D(uTexture, uvR).r;\n" +
            "    col.g = texture2D(uTexture, uvG).g;\n" +
            "    col.b = texture2D(uTexture, uvB).b;\n" +
            "    float inside = step(0.0, uvG.x) * step(uvG.x, 1.0)\n" +
            "                 * step(0.0, uvG.y) * step(uvG.y, 1.0);\n" +
            "    float vig = 1.0 - uVignette * 0.45 * smoothstep(0.28, 0.72, length(p));\n" +
            "    gl_FragColor = vec4(col * vig * inside, 1.0);\n" +
            "}\n"

    // ------------------------------------------------------------------ shaders

    /** Compiles one shader; throws [IllegalStateException] with the info log on failure. */
    fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        if (shader == 0) throw IllegalStateException("glCreateShader failed")
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            throw IllegalStateException("Shader compile failed: $log")
        }
        return shader
    }

    /** Compiles and links a program from vertex/fragment sources. */
    fun compileProgram(vertexSource: String, fragmentSource: String): Int {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertexSource)
        val fs: Int
        try {
            fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSource)
        } catch (e: RuntimeException) {
            GLES20.glDeleteShader(vs)
            throw e
        }
        val program = GLES20.glCreateProgram()
        if (program == 0) {
            GLES20.glDeleteShader(vs)
            GLES20.glDeleteShader(fs)
            throw IllegalStateException("glCreateProgram failed")
        }
        GLES20.glAttachShader(program, vs)
        GLES20.glAttachShader(program, fs)
        GLES20.glLinkProgram(program)
        val status = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        if (status[0] == 0) {
            val log = GLES20.glGetProgramInfoLog(program)
            GLES20.glDeleteProgram(program)
            throw IllegalStateException("Program link failed: $log")
        }
        return program
    }

    // ----------------------------------------------------------------- textures

    /**
     * Uploads [bitmap] as a GL_TEXTURE_2D with linear filtering and clamp-to-edge.
     * The bitmap is NOT recycled — the caller keeps ownership.
     *
     * Note on orientation: Android uploads bitmap row 0 (the top of the image)
     * first, so the top of the bitmap sits at v=0. A quad that shows the bitmap
     * upright therefore uses uv (0,0) at its top-left corner and (1,1) at its
     * bottom-right corner (the opposite of an FBO texture).
     */
    fun createTexture(bitmap: Bitmap): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        val id = ids[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        AndroidGLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        return id
    }

    /** Re-uploads [bitmap] into an existing texture of the same size (e.g. a clock). */
    fun updateTexture(textureId: Int, bitmap: Bitmap) {
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
        AndroidGLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, bitmap)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
    }

    fun deleteTexture(textureId: Int) {
        if (textureId != 0) {
            val ids = intArrayOf(textureId)
            GLES20.glDeleteTextures(1, ids, 0)
        }
    }

    // ------------------------------------------------------------- framebuffer

    /**
     * Creates an FBO with an RGBA colour texture and a 16-bit depth buffer.
     * Returns intArrayOf(fboId, colourTextureId, depthRenderbufferId).
     * Delete with [deleteFramebuffer].
     */
    fun createFramebuffer(width: Int, height: Int): IntArray {
        val texIds = IntArray(1)
        GLES20.glGenTextures(1, texIds, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texIds[0])
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, width, height, 0,
            GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null
        )
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)

        val depthIds = IntArray(1)
        GLES20.glGenRenderbuffers(1, depthIds, 0)
        GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, depthIds[0])
        GLES20.glRenderbufferStorage(
            GLES20.GL_RENDERBUFFER, GLES20.GL_DEPTH_COMPONENT16, width, height
        )
        GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, 0)

        val fboIds = IntArray(1)
        GLES20.glGenFramebuffers(1, fboIds, 0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboIds[0])
        GLES20.glFramebufferTexture2D(
            GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
            GLES20.GL_TEXTURE_2D, texIds[0], 0
        )
        GLES20.glFramebufferRenderbuffer(
            GLES20.GL_FRAMEBUFFER, GLES20.GL_DEPTH_ATTACHMENT,
            GLES20.GL_RENDERBUFFER, depthIds[0]
        )
        val status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        if (status != GLES20.GL_FRAMEBUFFER_COMPLETE) {
            deleteFramebuffer(intArrayOf(fboIds[0], texIds[0], depthIds[0]))
            throw IllegalStateException("Framebuffer incomplete: 0x${Integer.toHexString(status)}")
        }
        return intArrayOf(fboIds[0], texIds[0], depthIds[0])
    }

    fun deleteFramebuffer(fbo: IntArray) {
        if (fbo.size >= 1 && fbo[0] != 0) GLES20.glDeleteFramebuffers(1, fbo, 0)
        if (fbo.size >= 2 && fbo[1] != 0) GLES20.glDeleteTextures(1, fbo, 1)
        if (fbo.size >= 3 && fbo[2] != 0) GLES20.glDeleteRenderbuffers(1, fbo, 2)
    }

    // --------------------------------------------------------- fullscreen quad

    // Interleaved x, y, u, v — triangle strip: BL, BR, TL, TR.
    private val QUAD_DATA = floatArrayOf(
        -1f, -1f, 0f, 0f,
        1f, -1f, 1f, 0f,
        -1f, 1f, 0f, 1f,
        1f, 1f, 1f, 1f
    )

    /** Creates the fullscreen-quad VBO (aPos vec2 + aTexCoord vec2, stride 16). */
    fun createFullscreenQuad(): Int = createBuffer(QUAD_DATA)

    /** Alias of [createFullscreenQuad]. */
    fun createQuadVbo(): Int = createFullscreenQuad()

    /**
     * Draws the fullscreen quad created by [createFullscreenQuad].
     * [posLoc] / [texLoc] are the attribute locations of aPos / aTexCoord in
     * the currently bound program (pass -1 for an attribute the program lacks).
     */
    fun drawFullscreenQuad(vbo: Int, posLoc: Int, texLoc: Int) {
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo)
        if (posLoc >= 0) {
            GLES20.glEnableVertexAttribArray(posLoc)
            GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, 16, 0)
        }
        if (texLoc >= 0) {
            GLES20.glEnableVertexAttribArray(texLoc)
            GLES20.glVertexAttribPointer(texLoc, 2, GLES20.GL_FLOAT, false, 16, 8)
        }
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        if (posLoc >= 0) GLES20.glDisableVertexAttribArray(posLoc)
        if (texLoc >= 0) GLES20.glDisableVertexAttribArray(texLoc)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    }

    /** Convenience overload that looks up aPos / aTexCoord in [program]. */
    fun drawFullscreenQuad(vbo: Int, program: Int) {
        drawFullscreenQuad(
            vbo,
            GLES20.glGetAttribLocation(program, "aPos"),
            GLES20.glGetAttribLocation(program, "aTexCoord")
        )
    }

    // ------------------------------------------------------------------ buffers

    /** Creates a static VBO from [data] and returns its id. */
    fun createBuffer(data: FloatArray): Int {
        val buffer = floatBuffer(data)
        val ids = IntArray(1)
        GLES20.glGenBuffers(1, ids, 0)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, ids[0])
        GLES20.glBufferData(
            GLES20.GL_ARRAY_BUFFER, data.size * 4, buffer, GLES20.GL_STATIC_DRAW
        )
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        return ids[0]
    }

    /** Creates a dynamic VBO with room for [floatCount] floats (contents undefined). */
    fun createDynamicBuffer(floatCount: Int): Int {
        val ids = IntArray(1)
        GLES20.glGenBuffers(1, ids, 0)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, ids[0])
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, floatCount * 4, null, GLES20.GL_DYNAMIC_DRAW)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        return ids[0]
    }

    fun deleteBuffer(vbo: Int) {
        if (vbo != 0) {
            val ids = intArrayOf(vbo)
            GLES20.glDeleteBuffers(1, ids, 0)
        }
    }

    /** Copies [data] into a direct native-order [FloatBuffer] (position 0). */
    fun floatBuffer(data: FloatArray): FloatBuffer {
        val buffer = ByteBuffer.allocateDirect(data.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
        buffer.put(data)
        buffer.position(0)
        return buffer
    }

    // ----------------------------------------------------------------- matrices

    /** Perspective projection into [out] (16 floats, column-major). */
    fun perspective(out: FloatArray, fovYDeg: Float, aspect: Float, near: Float, far: Float) {
        Matrix.perspectiveM(out, 0, fovYDeg, aspect, near, far)
    }

    /** out = a * b (16-float column-major matrices). */
    fun multiply(out: FloatArray, a: FloatArray, b: FloatArray) {
        Matrix.multiplyMM(out, 0, a, 0, b, 0)
    }

    fun identity(out: FloatArray) {
        Matrix.setIdentityM(out, 0)
    }

    // -------------------------------------------------------------------- misc

    /** Throws if a GL error is pending; [where] names the call site. */
    fun checkGlError(where: String) {
        val error = GLES20.glGetError()
        if (error != GLES20.GL_NO_ERROR) {
            throw IllegalStateException("GL error 0x${Integer.toHexString(error)} at $where")
        }
    }
}
