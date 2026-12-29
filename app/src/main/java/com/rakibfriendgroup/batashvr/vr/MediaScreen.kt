package com.rakibfriendgroup.batashvr.vr

import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.Matrix
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.ShortBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * সিনেমার পর্দা: সামনে বড় flat screen quad আর ৩৬০° ছবির জন্য ভিতর থেকে
 * দেখা equirect sphere। সাধারণ texture (ছবি) আর external OES texture
 * (ভিডিও, SurfaceTexture) — দুই variant-এর shader-ই এখানে আছে।
 *
 * সব GL call GL thread-এ করতে হবে। [initGl] প্রতিটি নতুন EGL context-এ
 * একবার ডাকতে হবে; পুরনো context-এর id এখানে শুধু ভুলে যাওয়া হয়
 * (context ধ্বংস হলে GPU resource এমনিতেই মুক্ত হয়ে যায়)।
 */
class MediaScreen {

    companion object {
        /** Flat screen-এর সর্বোচ্চ প্রস্থ (মিটার)। */
        const val SCREEN_WIDTH_M = 6f

        /** চোখ থেকে flat screen-এর দূরত্ব (মিটার)। */
        const val SCREEN_DISTANCE_M = 4f

        /** Flat screen-এর সর্বোচ্চ উচ্চতা (মিটার) — portrait media-র জন্য। */
        const val MAX_SCREEN_HEIGHT_M = 3.6f

        /** ৩৬০° sphere-এর ব্যাসার্ধ (মিটার)। */
        const val SPHERE_RADIUS_M = 20f

        private const val SPHERE_LON_SEGMENTS = 64
        private const val SPHERE_LAT_SEGMENTS = 32

        // Interleaved vertex: x, y, z, u, v — stride 20 byte।
        private const val STRIDE_BYTES = 20
        private const val UV_OFFSET_BYTES = 12

        private val VERTEX_SHADER =
            "attribute vec3 aPos;\n" +
                "attribute vec2 aTexCoord;\n" +
                "uniform mat4 uMvp;\n" +
                "uniform mat4 uTexMatrix;\n" +
                "uniform vec2 uUvOffset;\n" +
                "uniform vec2 uUvScale;\n" +
                "varying vec2 vTexCoord;\n" +
                "void main() {\n" +
                "    vec2 uv = aTexCoord * uUvScale + uUvOffset;\n" +
                "    vTexCoord = (uTexMatrix * vec4(uv, 0.0, 1.0)).xy;\n" +
                "    gl_Position = uMvp * vec4(aPos, 1.0);\n" +
                "}\n"

        private val TEXTURE_FS =
            "precision mediump float;\n" +
                "varying vec2 vTexCoord;\n" +
                "uniform sampler2D uTexture;\n" +
                "void main() {\n" +
                "    gl_FragColor = texture2D(uTexture, vTexCoord);\n" +
                "}\n"

        // External OES: SurfaceTexture-এর ভিডিও frame। Extension directive
        // সবার আগে থাকতে হয়।
        private val EXTERNAL_FS =
            "#extension GL_OES_EGL_image_external : require\n" +
                "precision mediump float;\n" +
                "varying vec2 vTexCoord;\n" +
                "uniform samplerExternalOES uTexture;\n" +
                "void main() {\n" +
                "    gl_FragColor = texture2D(uTexture, vTexCoord);\n" +
                "}\n"

        private val SOLID_FS =
            "precision mediump float;\n" +
                "uniform vec4 uColor;\n" +
                "void main() {\n" +
                "    gl_FragColor = uColor;\n" +
                "}\n"
    }

    /** একটা program-এর attribute/uniform location গুচ্ছ। */
    private class ProgramLocations(program: Int) {
        val aPos: Int = GLES20.glGetAttribLocation(program, "aPos")
        val aTexCoord: Int = GLES20.glGetAttribLocation(program, "aTexCoord")
        val uMvp: Int = GLES20.glGetUniformLocation(program, "uMvp")
        val uTexMatrix: Int = GLES20.glGetUniformLocation(program, "uTexMatrix")
        val uUvOffset: Int = GLES20.glGetUniformLocation(program, "uUvOffset")
        val uUvScale: Int = GLES20.glGetUniformLocation(program, "uUvScale")
        val uTexture: Int = GLES20.glGetUniformLocation(program, "uTexture")
        val uColor: Int = GLES20.glGetUniformLocation(program, "uColor")
    }

    private var textureProgram = 0
    private var externalProgram = 0
    private var solidProgram = 0
    private var textureLoc: ProgramLocations? = null
    private var externalLoc: ProgramLocations? = null
    private var solidLoc: ProgramLocations? = null

    private var flatVbo = 0
    private var sphereVbo = 0
    private var floorVbo = 0
    private var sphereIndexBuffer: ShortBuffer? = null
    private var sphereIndexCount = 0
    private var floorVertexCount = 0

    /** দেখানো media-র কার্যকর aspect (প্রস্থ/উচ্চতা); SBS হলে অর্ধেকের aspect। */
    @Volatile
    var aspectRatio: Float = 16f / 9f
        private set

    private var appliedAspect = -1f

    private val frameModel = FloatArray(16)
    private val frameMvp = FloatArray(16)
    private val identityTexMatrix = FloatArray(16)

    init {
        // Screen-এর পেছনে সামান্য বড় গাঢ় frame — অন্ধকার ঘরে পর্দার ধার বোঝা যায়।
        Matrix.setIdentityM(frameModel, 0)
        Matrix.translateM(frameModel, 0, 0f, 0f, -0.03f)
        Matrix.scaleM(frameModel, 0, 1.03f, 1.05f, 1f)
        Matrix.setIdentityM(identityTexMatrix, 0)
    }

    fun setAspectRatio(aspect: Float) {
        if (aspect > 0f && aspect.isFinite()) {
            aspectRatio = aspect.coerceIn(0.1f, 10f)
        }
    }

    /** নতুন EGL context-এ program ও geometry তৈরি করে। GL thread-এ ডাকতে হবে। */
    fun initGl() {
        textureProgram = GlUtils.compileProgram(VERTEX_SHADER, TEXTURE_FS)
        externalProgram = GlUtils.compileProgram(VERTEX_SHADER, EXTERNAL_FS)
        solidProgram = GlUtils.compileProgram(VERTEX_SHADER, SOLID_FS)
        textureLoc = ProgramLocations(textureProgram)
        externalLoc = ProgramLocations(externalProgram)
        solidLoc = ProgramLocations(solidProgram)

        flatVbo = GlUtils.createDynamicBuffer(4 * 5)
        appliedAspect = -1f
        updateFlatGeometryIfNeeded()

        val sphere = buildSphereGeometry()
        sphereVbo = GlUtils.createBuffer(sphere.first)
        sphereIndexBuffer = sphere.second
        sphereIndexCount = sphere.second.capacity()

        val floor = buildFloorGeometry()
        floorVbo = GlUtils.createBuffer(floor)
        floorVertexCount = floor.size / 3
    }

    /**
     * একই context বেঁচে থাকা অবস্থায় resource মুক্ত করে (GL thread)।
     * Context ধ্বংস হয়ে গেলে এটি ডাকার দরকার নেই।
     */
    fun releaseGl() {
        if (textureProgram != 0) GLES20.glDeleteProgram(textureProgram)
        if (externalProgram != 0) GLES20.glDeleteProgram(externalProgram)
        if (solidProgram != 0) GLES20.glDeleteProgram(solidProgram)
        GlUtils.deleteBuffer(flatVbo)
        GlUtils.deleteBuffer(sphereVbo)
        GlUtils.deleteBuffer(floorVbo)
        textureProgram = 0
        externalProgram = 0
        solidProgram = 0
        flatVbo = 0
        sphereVbo = 0
        floorVbo = 0
        appliedAspect = -1f
    }

    /**
     * সামনের বড় flat screen-এ media আঁকে (frame-সহ)।
     *
     * @param sbsEye -1 = পুরো texture, 0 = বাম অর্ধেক, 1 = ডান অর্ধেক।
     * @param texMatrix video-তে SurfaceTexture transform, ছবিতে flip matrix।
     */
    fun drawFlat(
        textureId: Int,
        external: Boolean,
        mvp: FloatArray,
        texMatrix: FloatArray,
        sbsEye: Int
    ) {
        updateFlatGeometryIfNeeded()
        drawSolidFlat(mvp, frame = true, r = 0.03f, g = 0.09f, b = 0.11f)
        drawTextured(
            textureId, external, mvp, texMatrix, sbsEye,
            vbo = flatVbo, indexed = false, vertexCount = 4
        )
    }

    /** Media তৈরি না হওয়া পর্যন্ত খালি গাঢ় পর্দা দেখায়। */
    fun drawPlaceholder(mvp: FloatArray) {
        updateFlatGeometryIfNeeded()
        drawSolidFlat(mvp, frame = true, r = 0.03f, g = 0.09f, b = 0.11f)
        drawSolidFlat(mvp, frame = false, r = 0.07f, g = 0.08f, b = 0.11f)
    }

    /**
     * Equirect ৩৬০° ছবি sphere-এর ভিতর থেকে আঁকে। ছবির মাঝখান (u=0.5)
     * সামনে (-Z) থাকে, ডান দিক ডানেই থাকে; উপরের অংশ উপরে।
     *
     * @param sbsEye -1 = পুরো texture, 0 = বাম অর্ধেক, 1 = ডান অর্ধেক।
     */
    fun drawSphere(
        textureId: Int,
        external: Boolean,
        mvp: FloatArray,
        texMatrix: FloatArray,
        sbsEye: Int
    ) {
        drawTextured(
            textureId, external, mvp, texMatrix, sbsEye,
            vbo = sphereVbo, indexed = true, vertexCount = sphereIndexCount
        )
    }

    /** অন্ধকার সিনেমা-ঘরের মেঝের হালকা grid — দিক বুঝতে সাহায্য করে। */
    fun drawFloor(mvp: FloatArray) {
        val loc = solidLoc ?: return
        GLES20.glUseProgram(solidProgram)
        GLES20.glUniformMatrix4fv(loc.uMvp, 1, false, mvp, 0)
        GLES20.glUniformMatrix4fv(loc.uTexMatrix, 1, false, identityTexMatrix, 0)
        GLES20.glUniform2f(loc.uUvOffset, 0f, 0f)
        GLES20.glUniform2f(loc.uUvScale, 1f, 1f)
        GLES20.glUniform4f(loc.uColor, 0.10f, 0.14f, 0.19f, 1f)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, floorVbo)
        if (loc.aPos >= 0) {
            GLES20.glEnableVertexAttribArray(loc.aPos)
            GLES20.glVertexAttribPointer(loc.aPos, 3, GLES20.GL_FLOAT, false, 12, 0)
        }
        if (loc.aTexCoord >= 0) GLES20.glDisableVertexAttribArray(loc.aTexCoord)
        GLES20.glDrawArrays(GLES20.GL_LINES, 0, floorVertexCount)
        if (loc.aPos >= 0) GLES20.glDisableVertexAttribArray(loc.aPos)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    }

    // ------------------------------------------------------------- ভিতরের কাজ

    private fun drawTextured(
        textureId: Int,
        external: Boolean,
        mvp: FloatArray,
        texMatrix: FloatArray,
        sbsEye: Int,
        vbo: Int,
        indexed: Boolean,
        vertexCount: Int
    ) {
        val program = if (external) externalProgram else textureProgram
        val loc = (if (external) externalLoc else textureLoc) ?: return
        if (program == 0 || textureId == 0) return

        GLES20.glUseProgram(program)
        GLES20.glUniformMatrix4fv(loc.uMvp, 1, false, mvp, 0)
        GLES20.glUniformMatrix4fv(loc.uTexMatrix, 1, false, texMatrix, 0)
        when (sbsEye) {
            0 -> {
                GLES20.glUniform2f(loc.uUvOffset, 0f, 0f)
                GLES20.glUniform2f(loc.uUvScale, 0.5f, 1f)
            }
            1 -> {
                GLES20.glUniform2f(loc.uUvOffset, 0.5f, 0f)
                GLES20.glUniform2f(loc.uUvScale, 0.5f, 1f)
            }
            else -> {
                GLES20.glUniform2f(loc.uUvOffset, 0f, 0f)
                GLES20.glUniform2f(loc.uUvScale, 1f, 1f)
            }
        }

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(
            if (external) GLES11Ext.GL_TEXTURE_EXTERNAL_OES else GLES20.GL_TEXTURE_2D,
            textureId
        )
        GLES20.glUniform1i(loc.uTexture, 0)

        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo)
        bindInterleavedAttribs(loc)
        if (indexed) {
            val indices = sphereIndexBuffer
            if (indices != null) {
                indices.position(0)
                GLES20.glDrawElements(
                    GLES20.GL_TRIANGLES, vertexCount,
                    GLES20.GL_UNSIGNED_SHORT, indices
                )
            }
        } else {
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, vertexCount)
        }
        unbindAttribs(loc)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES20.glBindTexture(
            if (external) GLES11Ext.GL_TEXTURE_EXTERNAL_OES else GLES20.GL_TEXTURE_2D, 0
        )
    }

    private fun drawSolidFlat(
        mvp: FloatArray,
        frame: Boolean,
        r: Float,
        g: Float,
        b: Float
    ) {
        val loc = solidLoc ?: return
        if (solidProgram == 0) return
        val drawMvp = if (frame) {
            Matrix.multiplyMM(frameMvp, 0, mvp, 0, frameModel, 0)
            frameMvp
        } else {
            mvp
        }
        GLES20.glUseProgram(solidProgram)
        GLES20.glUniformMatrix4fv(loc.uMvp, 1, false, drawMvp, 0)
        GLES20.glUniformMatrix4fv(loc.uTexMatrix, 1, false, identityTexMatrix, 0)
        GLES20.glUniform2f(loc.uUvOffset, 0f, 0f)
        GLES20.glUniform2f(loc.uUvScale, 1f, 1f)
        GLES20.glUniform4f(loc.uColor, r, g, b, 1f)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, flatVbo)
        bindInterleavedAttribs(loc)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        unbindAttribs(loc)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    }

    private fun bindInterleavedAttribs(loc: ProgramLocations) {
        if (loc.aPos >= 0) {
            GLES20.glEnableVertexAttribArray(loc.aPos)
            GLES20.glVertexAttribPointer(
                loc.aPos, 3, GLES20.GL_FLOAT, false, STRIDE_BYTES, 0
            )
        }
        if (loc.aTexCoord >= 0) {
            GLES20.glEnableVertexAttribArray(loc.aTexCoord)
            GLES20.glVertexAttribPointer(
                loc.aTexCoord, 2, GLES20.GL_FLOAT, false,
                STRIDE_BYTES, UV_OFFSET_BYTES
            )
        }
    }

    private fun unbindAttribs(loc: ProgramLocations) {
        if (loc.aPos >= 0) GLES20.glDisableVertexAttribArray(loc.aPos)
        if (loc.aTexCoord >= 0) GLES20.glDisableVertexAttribArray(loc.aTexCoord)
    }

    /**
     * Aspect অনুযায়ী flat quad-এর মাপ বসায়: প্রস্থ সর্বোচ্চ 6 m, উচ্চতা
     * সর্বোচ্চ 3.6 m, aspect হুবহু থাকে। দূরত্ব 4 m, মাঝখান চোখের সমান উচ্চতায়।
     * UV প্রচলিত GL ধাঁচে (নিচে v=0, উপরে v=1); ছবির flip texMatrix দিয়ে হয়।
     */
    private fun updateFlatGeometryIfNeeded() {
        val aspect = aspectRatio
        if (flatVbo == 0 || aspect == appliedAspect) return
        val width = min(SCREEN_WIDTH_M, MAX_SCREEN_HEIGHT_M * aspect)
        val height = width / aspect
        val hw = width / 2f
        val hh = height / 2f
        val z = -SCREEN_DISTANCE_M
        // Triangle strip: BL, BR, TL, TR।
        val data = floatArrayOf(
            -hw, -hh, z, 0f, 0f,
            hw, -hh, z, 1f, 0f,
            -hw, hh, z, 0f, 1f,
            hw, hh, z, 1f, 1f
        )
        val buffer = GlUtils.floatBuffer(data)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, flatVbo)
        GLES20.glBufferSubData(GLES20.GL_ARRAY_BUFFER, 0, data.size * 4, buffer)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        appliedAspect = aspect
    }

    /**
     * Equirect sphere geometry। u=0.5 সামনে (-Z), u বাড়লে ডানে (+X);
     * v উপরে 1, নিচে 0। Seam-এ duplicate vertex (u=0 ও u=1)।
     */
    private fun buildSphereGeometry(): Pair<FloatArray, ShortBuffer> {
        val lon = SPHERE_LON_SEGMENTS
        val lat = SPHERE_LAT_SEGMENTS
        val verts = FloatArray((lon + 1) * (lat + 1) * 5)
        var p = 0
        for (iy in 0..lat) {
            val vTop = iy.toFloat() / lat // 0 = মেরু (উপর), 1 = নিচ
            val phi = vTop * PI // 0..PI
            val sinPhi = sin(phi).toFloat()
            val cosPhi = cos(phi).toFloat()
            for (ix in 0..lon) {
                val u = ix.toFloat() / lon
                val theta = (u - 0.5f) * 2f * PI.toFloat()
                verts[p++] = SPHERE_RADIUS_M * sinPhi * sin(theta)
                verts[p++] = SPHERE_RADIUS_M * cosPhi
                verts[p++] = -SPHERE_RADIUS_M * sinPhi * cos(theta)
                verts[p++] = u
                verts[p++] = 1f - vTop
            }
        }
        val indices = ShortArray(lon * lat * 6)
        var q = 0
        val rowStride = lon + 1
        for (iy in 0 until lat) {
            for (ix in 0 until lon) {
                val a = iy * rowStride + ix
                val b = a + 1
                val c = a + rowStride
                val d = c + 1
                indices[q++] = a.toShort()
                indices[q++] = c.toShort()
                indices[q++] = b.toShort()
                indices[q++] = b.toShort()
                indices[q++] = c.toShort()
                indices[q++] = d.toShort()
            }
        }
        val indexBuffer = ByteBuffer.allocateDirect(indices.size * 2)
            .order(ByteOrder.nativeOrder())
            .asShortBuffer()
        indexBuffer.put(indices)
        indexBuffer.position(0)
        return Pair(verts, indexBuffer)
    }

    /** মেঝের grid line: y=-1.6 m, x/z -10..10 m, প্রতি 2 m। */
    private fun buildFloorGeometry(): FloatArray {
        val lines = ArrayList<Float>(22 * 2 * 3)
        val y = -1.6f
        var i = -10
        while (i <= 10) {
            val f = i.toFloat()
            lines.add(f); lines.add(y); lines.add(-10f)
            lines.add(f); lines.add(y); lines.add(10f)
            lines.add(-10f); lines.add(y); lines.add(f)
            lines.add(10f); lines.add(y); lines.add(f)
            i += 2
        }
        return lines.toFloatArray()
    }
}
