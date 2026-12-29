package com.rakibfriendgroup.batashvr.vr

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Typeface
import android.opengl.GLES20
import android.opengl.Matrix
import com.rakibfriendgroup.batashvr.core.Settings
import com.rakibfriendgroup.batashvr.core.Strings
import java.nio.FloatBuffer
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * The VR home scene (Team A): procedural sky gradient, ground grid, drifting
 * wind particles, six floating panels (live clock, cinema, settings, about,
 * exit, recenter) and the gaze cursor with dwell-progress arc.
 *
 * Panel textures are drawn with Bitmap+Canvas; all panel text comes from
 * [Strings] in the language chosen in [Settings]. Clickable panel directions
 * are registered with [GazeInput] in [registerPanels]; the clock panel is
 * deliberately not clickable.
 *
 * [draw] is called once per eye with the same [nowMs]; simulation and the
 * once-per-second clock update run only on the first of the two calls.
 * No allocation happens per frame: matrices, buffers, paints and geometry
 * are all pre-allocated. All GL calls must be on the GL thread.
 */
class Scene(private val settings: Settings) {

    // ------------------------------------------------------------- panel layout
    // Camera at origin looking down -Z; yaw > 0 is to the right, pitch > 0 up.
    private val panelIds = arrayOf("clock", "cinema", "settings", "about", "exit", "recenter")
    private val panelKeys = arrayOf(
        "panel_clock", "panel_cinema", "panel_settings", "panel_about", "panel_exit", "recenter"
    )
    private val panelClickable = booleanArrayOf(false, true, true, true, true, true)
    private val panelYawDeg = floatArrayOf(0f, -27f, 0f, 27f, -16f, 16f)
    private val panelPitchDeg = floatArrayOf(23f, -3f, -3f, -3f, -25f, -25f)
    private val panelWidth = floatArrayOf(1.55f, 1.15f, 1.15f, 1.15f, 0.95f, 0.95f)
    private val panelHeight = floatArrayOf(0.78f, 0.82f, 0.82f, 0.82f, 0.62f, 0.62f)
    private val panelRadiusDeg = floatArrayOf(0f, 11f, 11f, 11f, 9f, 9f)
    private val panelAccent = intArrayOf(
        Color.rgb(56, 189, 248),   // clock — sky
        Color.rgb(167, 139, 250),  // cinema — violet
        Color.rgb(45, 212, 191),   // settings — teal
        Color.rgb(96, 165, 250),   // about — blue
        Color.rgb(248, 113, 113),  // exit — red
        Color.rgb(251, 191, 36)    // recenter — amber
    )

    private val panelDir = FloatArray(PANEL_COUNT * 3)
    private val panelPos = FloatArray(PANEL_COUNT * 3)
    private val panelBase = Array(PANEL_COUNT) { FloatArray(16) }

    // -------------------------------------------------------------- GL programs
    private var skyProgram = 0
    private var gridProgram = 0
    private var particleProgram = 0
    private var panelProgram = 0
    private var solidProgram = 0

    private var skyPosLoc = -1; private var skyMvpLoc = -1
    private var gridPosLoc = -1; private var gridMvpLoc = -1
    private var gridModelLoc = -1; private var gridGroundLoc = -1
    private var particlePosLoc = -1; private var particleMvpLoc = -1
    private var particleScaleLoc = -1
    private var panelPosLoc = -1; private var panelTexLoc = -1
    private var panelMvpLoc = -1; private var panelTextureLoc = -1; private var panelTintLoc = -1
    private var solidPosLoc = -1; private var solidMvpLoc = -1; private var solidColorLoc = -1

    // --------------------------------------------------------------- GL buffers
    private var skyVbo = 0
    private var gridVbo = 0
    private var particleVbo = 0
    private var quadVbo = 0
    private var frameVbo = 0
    private var ringVbo = 0
    private var dotVbo = 0
    private var arcVbo = 0
    private val panelTextures = IntArray(PANEL_COUNT)

    // ---------------------------------------------------------------- geometry
    private val skyData: FloatArray
    private val gridData: FloatArray
    private val quadData = floatArrayOf(
        // x, y, z, u, v — uv chosen so a Bitmap texture appears upright
        // (bitmap top row is uploaded at v=0). Strip order: BL, BR, TL, TR.
        -0.5f, -0.5f, 0f, 0f, 1f,
        0.5f, -0.5f, 0f, 1f, 1f,
        -0.5f, 0.5f, 0f, 0f, 0f,
        0.5f, 0.5f, 0f, 1f, 0f
    )
    private val frameData: FloatArray
    private val ringData: FloatArray
    private val dotData: FloatArray
    private val arcData = FloatArray((ARC_SEGMENTS + 1) * 2 * 3)
    private val arcBuffer: FloatBuffer = GlUtils.floatBuffer(arcData)

    // ---------------------------------------------------------------- particles
    private val particleData = FloatArray(PARTICLE_COUNT * 3)
    private val particleBaseY = FloatArray(PARTICLE_COUNT)
    private val particleSpeed = FloatArray(PARTICLE_COUNT)
    private val particlePhase = FloatArray(PARTICLE_COUNT)
    private val particleBuffer: FloatBuffer = GlUtils.floatBuffer(particleData)

    // ------------------------------------------------------- panel bitmap state
    private val panelBitmaps = arrayOfNulls<Bitmap>(PANEL_COUNT)
    private val panelCanvases = arrayOfNulls<Canvas>(PANEL_COUNT)
    private var lastLanguage: String = ""
    private var lastClockSecond = -1L
    private var lastSimMs = -1L

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val decoPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val iconFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clockLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clockTimePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clockDatePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tmpRect = RectF()
    private val tmpPath = Path()
    private val calendar: Calendar = Calendar.getInstance()
    private val clockBuilder = StringBuilder(64)
    private var dateFormat: SimpleDateFormat? = null
    private var dateFormatLang: String = ""

    // ------------------------------------------------------------ scratch math
    private val viewProj = FloatArray(16)
    private val mvp = FloatArray(16)
    private val tmpModel = FloatArray(16)
    private val scaleM = FloatArray(16)
    private val cursorMvp = FloatArray(16)
    private val transM = FloatArray(16)
    private val groundModel = FloatArray(16)
    private val gridModel = FloatArray(16)

    init {
        // Panel directions, positions and facing-origin base matrices.
        var i = 0
        while (i < PANEL_COUNT) {
            val yaw = Math.toRadians(panelYawDeg[i].toDouble())
            val pitch = Math.toRadians(panelPitchDeg[i].toDouble())
            val dx = (sin(yaw) * cos(pitch)).toFloat()
            val dy = sin(pitch).toFloat()
            val dz = (-cos(yaw) * cos(pitch)).toFloat()
            panelDir[i * 3] = dx; panelDir[i * 3 + 1] = dy; panelDir[i * 3 + 2] = dz
            panelPos[i * 3] = dx * PANEL_DISTANCE
            panelPos[i * 3 + 1] = dy * PANEL_DISTANCE
            panelPos[i * 3 + 2] = dz * PANEL_DISTANCE
            buildPanelBase(i, dx, dy, dz)
            i++
        }

        skyData = buildSphere(SKY_RADIUS, 28, 18)
        gridData = buildGrid()
        frameData = buildFrame()
        ringData = buildRing(CURSOR_RING_INNER, CURSOR_RING_OUTER, 48)
        dotData = buildDisc(CURSOR_DOT_RADIUS, 24)

        // Wind particles, deterministic so every launch looks the same.
        val random = Random(1234)
        var p = 0
        while (p < PARTICLE_COUNT) {
            particleData[p * 3] = -9f + random.nextFloat() * 18f
            particleBaseY[p] = -1.0f + random.nextFloat() * 4.6f
            particleData[p * 3 + 1] = particleBaseY[p]
            particleData[p * 3 + 2] = -9f + random.nextFloat() * 10.5f
            particleSpeed[p] = 0.25f + random.nextFloat() * 0.6f
            particlePhase[p] = random.nextFloat() * 6.2831855f
            p++
        }

        // Ground plane: unit quad rotated flat, scaled wide, below the panels.
        Matrix.setIdentityM(groundModel, 0)
        Matrix.translateM(groundModel, 0, 0f, -1.62f, 0f)
        Matrix.rotateM(groundModel, 0, -90f, 1f, 0f, 0f)
        Matrix.scaleM(groundModel, 0, 70f, 70f, 1f)
        Matrix.setIdentityM(gridModel, 0)
        Matrix.translateM(gridModel, 0, 0f, -1.58f, 0f)

        borderPaint.style = Paint.Style.STROKE
        borderPaint.strokeWidth = 5f
        decoPaint.style = Paint.Style.STROKE
        decoPaint.strokeWidth = 3f
        decoPaint.strokeCap = Paint.Cap.ROUND
        iconPaint.style = Paint.Style.STROKE
        iconPaint.strokeWidth = 9f
        iconPaint.strokeCap = Paint.Cap.ROUND
        iconPaint.strokeJoin = Paint.Join.ROUND
        iconFillPaint.style = Paint.Style.FILL
        titlePaint.typeface = Typeface.DEFAULT_BOLD
        titlePaint.textAlign = Paint.Align.CENTER
        titlePaint.color = Color.WHITE
        clockLabelPaint.typeface = Typeface.DEFAULT_BOLD
        clockLabelPaint.textAlign = Paint.Align.CENTER
        clockLabelPaint.textSize = 34f
        clockTimePaint.typeface = Typeface.DEFAULT_BOLD
        clockTimePaint.textAlign = Paint.Align.CENTER
        clockTimePaint.color = Color.WHITE
        clockTimePaint.textSize = 96f
        clockDatePaint.textAlign = Paint.Align.CENTER
        clockDatePaint.color = Color.rgb(186, 230, 253)
        clockDatePaint.textSize = 38f
    }

    /** Rotation whose local +Z faces the camera at the origin, translated to the panel. */
    private fun buildPanelBase(index: Int, dx: Float, dy: Float, dz: Float) {
        // Normal (toward camera) = -dir. Right = up x normal, up' = normal x right.
        val nx = -dx; val ny = -dy; val nz = -dz
        var rx = nz // cross((0,1,0), n) = (1*nz - 0, 0 - 0, 0 - nx) = (nz, 0, -nx)
        var rz = -nx
        val rLen = Math.sqrt((rx * rx + rz * rz).toDouble()).toFloat()
        if (rLen > 0.0001f) { rx /= rLen; rz /= rLen } else { rx = 1f; rz = 0f }
        // up' = cross(n, r)
        val ux = ny * rz - nz * 0f
        val uy = nz * rx - nx * rz
        val uz = nx * 0f - ny * rx
        val m = panelBase[index]
        m[0] = rx; m[1] = 0f; m[2] = rz; m[3] = 0f
        m[4] = ux; m[5] = uy; m[6] = uz; m[7] = 0f
        m[8] = nx; m[9] = ny; m[10] = nz; m[11] = 0f
        m[12] = panelPos[index * 3]; m[13] = panelPos[index * 3 + 1]
        m[14] = panelPos[index * 3 + 2]; m[15] = 1f
    }

    /**
     * Registers every clickable panel (all except the clock) with [gaze].
     * Call after creating the renderer / surface; re-registering the same ids
     * replaces the previous directions.
     */
    fun registerPanels(gaze: GazeInput) {
        var i = 0
        while (i < PANEL_COUNT) {
            if (panelClickable[i]) {
                // A fresh copy per panel: GazeInput may retain the array.
                val dir = floatArrayOf(panelDir[i * 3], panelDir[i * 3 + 1], panelDir[i * 3 + 2])
                gaze.register(panelIds[i], dir, panelRadiusDeg[i])
            }
            i++
        }
    }

    // ------------------------------------------------------------------ GL init

    /** (Re)creates all GL objects. Safe to call again after context loss. */
    fun initGl() {
        skyProgram = GlUtils.compileProgram(SKY_VS, SKY_FS)
        skyPosLoc = GLES20.glGetAttribLocation(skyProgram, "aPos")
        skyMvpLoc = GLES20.glGetUniformLocation(skyProgram, "uMvp")

        gridProgram = GlUtils.compileProgram(GRID_VS, GRID_FS)
        gridPosLoc = GLES20.glGetAttribLocation(gridProgram, "aPos")
        gridMvpLoc = GLES20.glGetUniformLocation(gridProgram, "uMvp")
        gridModelLoc = GLES20.glGetUniformLocation(gridProgram, "uModel")
        gridGroundLoc = GLES20.glGetUniformLocation(gridProgram, "uGround")

        particleProgram = GlUtils.compileProgram(PARTICLE_VS, PARTICLE_FS)
        particlePosLoc = GLES20.glGetAttribLocation(particleProgram, "aPos")
        particleMvpLoc = GLES20.glGetUniformLocation(particleProgram, "uMvp")
        particleScaleLoc = GLES20.glGetUniformLocation(particleProgram, "uPointScale")

        panelProgram = GlUtils.compileProgram(PANEL_VS, PANEL_FS)
        panelPosLoc = GLES20.glGetAttribLocation(panelProgram, "aPos")
        panelTexLoc = GLES20.glGetAttribLocation(panelProgram, "aTexCoord")
        panelMvpLoc = GLES20.glGetUniformLocation(panelProgram, "uMvp")
        panelTextureLoc = GLES20.glGetUniformLocation(panelProgram, "uTexture")
        panelTintLoc = GLES20.glGetUniformLocation(panelProgram, "uTint")

        solidProgram = GlUtils.compileProgram(SOLID_VS, SOLID_FS)
        solidPosLoc = GLES20.glGetAttribLocation(solidProgram, "aPos")
        solidMvpLoc = GLES20.glGetUniformLocation(solidProgram, "uMvp")
        solidColorLoc = GLES20.glGetUniformLocation(solidProgram, "uColor")

        skyVbo = GlUtils.createBuffer(skyData)
        gridVbo = GlUtils.createBuffer(gridData)
        particleVbo = GlUtils.createDynamicBuffer(particleData.size)
        uploadParticles()
        quadVbo = GlUtils.createBuffer(quadData)
        frameVbo = GlUtils.createBuffer(frameData)
        ringVbo = GlUtils.createBuffer(ringData)
        dotVbo = GlUtils.createBuffer(dotData)
        arcVbo = GlUtils.createDynamicBuffer(arcData.size)

        lastLanguage = settings.language
        lastClockSecond = -1L
        lastSimMs = -1L
        val now = System.currentTimeMillis()
        var i = 0
        while (i < PANEL_COUNT) {
            drawPanelBitmap(i, now)
            panelTextures[i] = GlUtils.createTexture(panelBitmaps[i]!!)
            i++
        }
    }

    /** Deletes GL objects (bitmaps are kept so [initGl] can re-upload them). */
    fun releaseGl() {
        if (skyProgram != 0) GLES20.glDeleteProgram(skyProgram)
        if (gridProgram != 0) GLES20.glDeleteProgram(gridProgram)
        if (particleProgram != 0) GLES20.glDeleteProgram(particleProgram)
        if (panelProgram != 0) GLES20.glDeleteProgram(panelProgram)
        if (solidProgram != 0) GLES20.glDeleteProgram(solidProgram)
        skyProgram = 0; gridProgram = 0; particleProgram = 0
        panelProgram = 0; solidProgram = 0
        GlUtils.deleteBuffer(skyVbo); GlUtils.deleteBuffer(gridVbo)
        GlUtils.deleteBuffer(particleVbo); GlUtils.deleteBuffer(quadVbo)
        GlUtils.deleteBuffer(frameVbo); GlUtils.deleteBuffer(ringVbo)
        GlUtils.deleteBuffer(dotVbo); GlUtils.deleteBuffer(arcVbo)
        skyVbo = 0; gridVbo = 0; particleVbo = 0; quadVbo = 0
        frameVbo = 0; ringVbo = 0; dotVbo = 0; arcVbo = 0
        var i = 0
        while (i < PANEL_COUNT) {
            GlUtils.deleteTexture(panelTextures[i])
            panelTextures[i] = 0
            i++
        }
    }

    // -------------------------------------------------------------------- draw

    /**
     * Draws the scene for one eye. [view] / [proj] are 16-float column-major
     * matrices; [hoverId] and [dwellProgress] come from [GazeInput];
     * [viewportHeight] is the FBO height in pixels (particle sizing).
     */
    fun draw(
        view: FloatArray,
        proj: FloatArray,
        hoverId: String?,
        dwellProgress: Float,
        nowMs: Long,
        viewportHeight: Int
    ) {
        if (skyProgram == 0) return
        if (nowMs != lastSimMs) {
            // First eye of this frame: advance simulation + clock once.
            val dtMs = if (lastSimMs < 0L) 16L else (nowMs - lastSimMs).coerceIn(0L, 50L)
            lastSimMs = nowMs
            updateParticles(dtMs, nowMs)
            maybeUpdatePanels(nowMs)
        }

        Matrix.multiplyMM(viewProj, 0, proj, 0, view, 0)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthFunc(GLES20.GL_LEQUAL)

        drawSky()
        drawGroundAndGrid()
        drawParticles(viewportHeight)
        drawPanels(hoverId, dwellProgress)
        drawCursor(proj, hoverId != null, dwellProgress)

        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glDepthMask(true)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    }

    private fun drawSky() {
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glDepthMask(false)
        GLES20.glUseProgram(skyProgram)
        GLES20.glUniformMatrix4fv(skyMvpLoc, 1, false, viewProj, 0)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, skyVbo)
        enableAttrib(skyPosLoc, 3, 12, 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, skyData.size / 3)
        disableAttrib(skyPosLoc)
        GLES20.glDepthMask(true)
    }

    private fun drawGroundAndGrid() {
        GLES20.glUseProgram(gridProgram)
        // Opaque ground disc/plane.
        GLES20.glDisable(GLES20.GL_BLEND)
        Matrix.multiplyMM(mvp, 0, viewProj, 0, groundModel, 0)
        GLES20.glUniformMatrix4fv(gridMvpLoc, 1, false, mvp, 0)
        GLES20.glUniformMatrix4fv(gridModelLoc, 1, false, groundModel, 0)
        GLES20.glUniform1f(gridGroundLoc, 1f)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, quadVbo)
        enableAttrib(gridPosLoc, 3, 20, 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        disableAttrib(gridPosLoc)
        // Translucent grid lines just above it.
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDepthMask(false)
        Matrix.multiplyMM(mvp, 0, viewProj, 0, gridModel, 0)
        GLES20.glUniformMatrix4fv(gridMvpLoc, 1, false, mvp, 0)
        GLES20.glUniformMatrix4fv(gridModelLoc, 1, false, gridModel, 0)
        GLES20.glUniform1f(gridGroundLoc, 0f)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, gridVbo)
        enableAttrib(gridPosLoc, 3, 12, 0)
        GLES20.glDrawArrays(GLES20.GL_LINES, 0, gridData.size / 3)
        disableAttrib(gridPosLoc)
        GLES20.glDepthMask(true)
    }

    private fun drawParticles(viewportHeight: Int) {
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE) // additive glow
        GLES20.glDepthMask(false)
        GLES20.glUseProgram(particleProgram)
        GLES20.glUniformMatrix4fv(particleMvpLoc, 1, false, viewProj, 0)
        GLES20.glUniform1f(particleScaleLoc, viewportHeight.toFloat())
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, particleVbo)
        enableAttrib(particlePosLoc, 3, 12, 0)
        GLES20.glDrawArrays(GLES20.GL_POINTS, 0, PARTICLE_COUNT)
        disableAttrib(particlePosLoc)
        GLES20.glDepthMask(true)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
    }

    private fun drawPanels(hoverId: String?, dwellProgress: Float) {
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDepthMask(false)

        var i = 0
        while (i < PANEL_COUNT) {
            val hovered = hoverId != null && hoverId == panelIds[i]
            val grow = if (hovered) 1.05f else 1f

            if (hovered) {
                // Accent frame behind the panel; thickens visually with dwell.
                val frameGrow = 1.07f + dwellProgress * 0.03f
                setScale(scaleM, panelWidth[i] * frameGrow, panelHeight[i] * (frameGrow + 0.03f), 1f)
                Matrix.multiplyMM(tmpModel, 0, panelBase[i], 0, scaleM, 0)
                Matrix.multiplyMM(mvp, 0, viewProj, 0, tmpModel, 0)
                GLES20.glUseProgram(solidProgram)
                GLES20.glUniformMatrix4fv(solidMvpLoc, 1, false, mvp, 0)
                val accent = panelAccent[i]
                GLES20.glUniform4f(
                    solidColorLoc,
                    Color.red(accent) / 255f, Color.green(accent) / 255f,
                    Color.blue(accent) / 255f, 0.55f + dwellProgress * 0.45f
                )
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, frameVbo)
                enableAttrib(solidPosLoc, 3, 12, 0)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, frameData.size / 3)
                disableAttrib(solidPosLoc)
            }

            setScale(scaleM, panelWidth[i] * grow, panelHeight[i] * grow, 1f)
            Matrix.multiplyMM(tmpModel, 0, panelBase[i], 0, scaleM, 0)
            Matrix.multiplyMM(mvp, 0, viewProj, 0, tmpModel, 0)
            GLES20.glUseProgram(panelProgram)
            GLES20.glUniformMatrix4fv(panelMvpLoc, 1, false, mvp, 0)
            GLES20.glUniform1i(panelTextureLoc, 0)
            val tint = if (hovered) 1.18f else 1f
            GLES20.glUniform4f(panelTintLoc, tint, tint, tint, 1f)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, panelTextures[i])
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, quadVbo)
            enableAttrib(panelPosLoc, 3, 20, 0)
            enableAttrib(panelTexLoc, 2, 20, 12)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            disableAttrib(panelPosLoc)
            disableAttrib(panelTexLoc)
            i++
        }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        GLES20.glDepthMask(true)
    }

    private fun drawCursor(proj: FloatArray, hovering: Boolean, dwellProgress: Float) {
        // View-space HUD: projection only, fixed distance ahead of the eye, so
        // the ring sits at the centre of each eye's image (the gaze point).
        Matrix.setIdentityM(transM, 0)
        Matrix.translateM(transM, 0, 0f, 0f, -CURSOR_DISTANCE)
        Matrix.multiplyMM(cursorMvp, 0, proj, 0, transM, 0)

        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(false)
        GLES20.glUseProgram(solidProgram)
        GLES20.glUniformMatrix4fv(solidMvpLoc, 1, false, cursorMvp, 0)

        if (hovering) {
            GLES20.glUniform4f(solidColorLoc, 0.2f, 1f, 0.85f, 0.95f)
        } else {
            GLES20.glUniform4f(solidColorLoc, 1f, 1f, 1f, 0.8f)
        }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, ringVbo)
        enableAttrib(solidPosLoc, 3, 12, 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, ringData.size / 3)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, dotVbo)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_FAN, 0, dotData.size / 3)
        disableAttrib(solidPosLoc)

        if (hovering && dwellProgress > 0.01f) {
            val progress = dwellProgress.coerceIn(0f, 1f)
            val segments = maxOf(1, ceil(progress * ARC_SEGMENTS).toInt())
            var s = 0
            while (s <= segments) {
                val angle = PI / 2.0 - (progress * s / segments) * 2.0 * PI
                val ca = cos(angle).toFloat()
                val sa = sin(angle).toFloat()
                arcData[s * 6] = ca * ARC_INNER
                arcData[s * 6 + 1] = sa * ARC_INNER
                arcData[s * 6 + 2] = 0f
                arcData[s * 6 + 3] = ca * ARC_OUTER
                arcData[s * 6 + 4] = sa * ARC_OUTER
                arcData[s * 6 + 5] = 0f
                s++
            }
            arcBuffer.clear()
            arcBuffer.put(arcData, 0, (segments + 1) * 6)
            arcBuffer.position(0)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, arcVbo)
            GLES20.glBufferSubData(
                GLES20.GL_ARRAY_BUFFER, 0, (segments + 1) * 6 * 4, arcBuffer
            )
            GLES20.glUniform4f(solidColorLoc, 1f, 0.75f, 0.25f, 1f)
            enableAttrib(solidPosLoc, 3, 12, 0)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, (segments + 1) * 2)
            disableAttrib(solidPosLoc)
        }

        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(true)
    }

    // ------------------------------------------------------------------ update

    private fun updateParticles(dtMs: Long, nowMs: Long) {
        val dt = dtMs / 1000f
        val t = nowMs / 1000.0
        var p = 0
        while (p < PARTICLE_COUNT) {
            var x = particleData[p * 3] + particleSpeed[p] * dt
            if (x > 9f) x -= 18f
            particleData[p * 3] = x
            particleData[p * 3 + 1] =
                particleBaseY[p] + (sin(t * 0.9 + particlePhase[p]) * 0.09).toFloat()
            p++
        }
        uploadParticles()
    }

    private fun uploadParticles() {
        particleBuffer.clear()
        particleBuffer.put(particleData)
        particleBuffer.position(0)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, particleVbo)
        GLES20.glBufferSubData(GLES20.GL_ARRAY_BUFFER, 0, particleData.size * 4, particleBuffer)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    }

    /** Redraws panel textures on language change; the clock once per second. */
    private fun maybeUpdatePanels(nowMs: Long) {
        if (settings.language != lastLanguage) {
            lastLanguage = settings.language
            var i = 0
            while (i < PANEL_COUNT) {
                drawPanelBitmap(i, nowMs)
                GlUtils.updateTexture(panelTextures[i], panelBitmaps[i]!!)
                i++
            }
            lastClockSecond = nowMs / 1000L
            return
        }
        val second = nowMs / 1000L
        if (second != lastClockSecond) {
            lastClockSecond = second
            drawPanelBitmap(0, nowMs)
            GlUtils.updateTexture(panelTextures[0], panelBitmaps[0]!!)
        }
    }

    // ----------------------------------------------------------- panel artwork

    private fun drawPanelBitmap(index: Int, nowMs: Long) {
        val w = if (index == 0) 640 else 512
        val h = when (index) {
            0 -> 320
            4, 5 -> 256
            else -> 320
        }
        var bitmap = panelBitmaps[index]
        if (bitmap == null || bitmap.width != w || bitmap.height != h) {
            bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            panelBitmaps[index] = bitmap
            panelCanvases[index] = Canvas(bitmap)
        }
        val canvas = panelCanvases[index]!!
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)

        val accent = panelAccent[index]
        tmpRect.set(4f, 4f, w - 4f, h - 4f)
        bgPaint.style = Paint.Style.FILL
        bgPaint.color = Color.argb(238, 9, 30, 48)
        canvas.drawRoundRect(tmpRect, 36f, 36f, bgPaint)
        borderPaint.color = accent
        canvas.drawRoundRect(tmpRect, 36f, 36f, borderPaint)

        // Wind streaks in the top-right corner (the app is "wind" VR).
        decoPaint.color = Color.argb(120, Color.red(accent), Color.green(accent), Color.blue(accent))
        var s = 0
        while (s < 3) {
            val y = 34f + s * 22f
            tmpPath.reset()
            tmpPath.moveTo(w - 150f, y)
            tmpPath.quadTo(w - 95f, y - 14f, w - 42f, y)
            canvas.drawPath(tmpPath, decoPaint)
            s++
        }

        if (index == 0) {
            drawClockPanel(canvas, w, h, accent, nowMs)
        } else {
            val cx = w / 2f
            val cy = h * 0.38f
            val r = if (h < 300) 46f else 54f
            iconFillPaint.color = Color.argb(46, Color.red(accent), Color.green(accent), Color.blue(accent))
            canvas.drawCircle(cx, cy, r + 14f, iconFillPaint)
            iconPaint.color = accent
            iconFillPaint.color = accent
            drawIcon(canvas, index, cx, cy, r)
            val title = Strings.t(panelKeys[index], settings.language)
            titlePaint.textSize = if (h < 300) 50f else 56f
            while (titlePaint.measureText(title) > w - 56f && titlePaint.textSize > 28f) {
                titlePaint.textSize -= 4f
            }
            canvas.drawText(title, cx, h * 0.84f, titlePaint)
        }
    }

    private fun drawClockPanel(canvas: Canvas, w: Int, h: Int, accent: Int, nowMs: Long) {
        calendar.timeInMillis = nowMs
        clockLabelPaint.color = accent
        canvas.drawText(
            Strings.t(panelKeys[0], settings.language), w / 2f, 62f, clockLabelPaint
        )
        clockBuilder.setLength(0)
        appendTwoDigits(clockBuilder, calendar.get(Calendar.HOUR_OF_DAY))
        clockBuilder.append(':')
        appendTwoDigits(clockBuilder, calendar.get(Calendar.MINUTE))
        clockBuilder.append(':')
        appendTwoDigits(clockBuilder, calendar.get(Calendar.SECOND))
        val time = localizeDigits(clockBuilder.toString())
        canvas.drawText(time, w / 2f, h * 0.58f, clockTimePaint)
        canvas.drawText(localizeDigits(dateString(nowMs)), w / 2f, h * 0.82f, clockDatePaint)
    }

    private fun appendTwoDigits(sb: StringBuilder, value: Int) {
        if (value < 10) sb.append('0')
        sb.append(value)
    }

    private fun dateString(nowMs: Long): String {
        val lang = settings.language
        var format = dateFormat
        if (format == null || dateFormatLang != lang) {
            val locale = if (lang == "bn") Locale("bn", "BD") else Locale.ENGLISH
            format = SimpleDateFormat("EEEE, d MMMM yyyy", locale)
            dateFormat = format
            dateFormatLang = lang
        }
        calendar.timeInMillis = nowMs
        return format.format(calendar.time)
    }

    /** Converts ASCII digits to Bengali digits when the language is Bengali. */
    private fun localizeDigits(text: String): String {
        if (settings.language != "bn") return text
        clockBuilder.setLength(0)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c in '0'..'9') clockBuilder.append(BENGALI_DIGITS[c - '0']) else clockBuilder.append(c)
            i++
        }
        return clockBuilder.toString()
    }

    private fun drawIcon(canvas: Canvas, index: Int, cx: Float, cy: Float, r: Float) {
        when (index) {
            1 -> { // cinema: screen outline + play triangle
                tmpRect.set(cx - r, cy - r * 0.72f, cx + r, cy + r * 0.72f)
                canvas.drawRoundRect(tmpRect, 14f, 14f, iconPaint)
                tmpPath.reset()
                tmpPath.moveTo(cx - r * 0.28f, cy - r * 0.38f)
                tmpPath.lineTo(cx - r * 0.28f, cy + r * 0.38f)
                tmpPath.lineTo(cx + r * 0.42f, cy)
                tmpPath.close()
                canvas.drawPath(tmpPath, iconFillPaint)
            }
            2 -> { // settings: gear
                var k = 0
                while (k < 8) {
                    val a = k * PI / 4.0
                    val ca = cos(a).toFloat()
                    val sa = sin(a).toFloat()
                    canvas.drawLine(
                        cx + ca * r * 0.55f, cy + sa * r * 0.55f,
                        cx + ca * r * 0.95f, cy + sa * r * 0.95f, iconPaint
                    )
                    k++
                }
                canvas.drawCircle(cx, cy, r * 0.58f, iconPaint)
                canvas.drawCircle(cx, cy, r * 0.2f, iconFillPaint)
            }
            3 -> { // about: circled i
                canvas.drawCircle(cx, cy, r * 0.85f, iconPaint)
                canvas.drawCircle(cx, cy - r * 0.42f, r * 0.11f, iconFillPaint)
                canvas.drawLine(cx, cy - r * 0.12f, cx, cy + r * 0.48f, iconPaint)
            }
            4 -> { // exit: door + arrow out
                tmpRect.set(cx - r * 0.75f, cy - r * 0.85f, cx + r * 0.1f, cy + r * 0.85f)
                canvas.drawRoundRect(tmpRect, 10f, 10f, iconPaint)
                canvas.drawLine(cx - r * 0.25f, cy, cx + r * 0.8f, cy, iconPaint)
                tmpPath.reset()
                tmpPath.moveTo(cx + r * 0.45f, cy - r * 0.32f)
                tmpPath.lineTo(cx + r * 0.85f, cy)
                tmpPath.lineTo(cx + r * 0.45f, cy + r * 0.32f)
                canvas.drawPath(tmpPath, iconPaint)
            }
            5 -> { // recenter: target + circular arrow
                canvas.drawCircle(cx, cy, r * 0.32f, iconPaint)
                canvas.drawCircle(cx, cy, r * 0.1f, iconFillPaint)
                tmpRect.set(cx - r * 0.85f, cy - r * 0.85f, cx + r * 0.85f, cy + r * 0.85f)
                canvas.drawArc(tmpRect, -60f, 270f, false, iconPaint)
                val a = Math.toRadians(-60.0)
                val ax = cx + (cos(a) * r * 0.85f).toFloat()
                val ay = cy + (sin(a) * r * 0.85f).toFloat()
                tmpPath.reset()
                tmpPath.moveTo(ax - r * 0.34f, ay - r * 0.05f)
                tmpPath.lineTo(ax + r * 0.08f, ay - r * 0.3f)
                tmpPath.lineTo(ax + r * 0.12f, ay + r * 0.22f)
                tmpPath.close()
                canvas.drawPath(tmpPath, iconFillPaint)
            }
        }
    }

    // ------------------------------------------------------------------ helpers

    private fun enableAttrib(loc: Int, size: Int, stride: Int, offset: Int) {
        if (loc >= 0) {
            GLES20.glEnableVertexAttribArray(loc)
            GLES20.glVertexAttribPointer(loc, size, GLES20.GL_FLOAT, false, stride, offset)
        }
    }

    private fun disableAttrib(loc: Int) {
        if (loc >= 0) GLES20.glDisableVertexAttribArray(loc)
    }

    private fun setScale(out: FloatArray, sx: Float, sy: Float, sz: Float) {
        Matrix.setIdentityM(out, 0)
        out[0] = sx; out[5] = sy; out[10] = sz
    }

    private fun buildSphere(radius: Float, lonSegs: Int, latSegs: Int): FloatArray {
        val data = FloatArray(lonSegs * latSegs * 6 * 3)
        var o = 0
        var lat = 0
        while (lat < latSegs) {
            val theta1 = PI * lat / latSegs
            val theta2 = PI * (lat + 1) / latSegs
            var lon = 0
            while (lon < lonSegs) {
                val phi1 = 2.0 * PI * lon / lonSegs
                val phi2 = 2.0 * PI * (lon + 1) / lonSegs
                o = sphereVertex(data, o, radius, theta1, phi1)
                o = sphereVertex(data, o, radius, theta2, phi1)
                o = sphereVertex(data, o, radius, theta2, phi2)
                o = sphereVertex(data, o, radius, theta1, phi1)
                o = sphereVertex(data, o, radius, theta2, phi2)
                o = sphereVertex(data, o, radius, theta1, phi2)
                lon++
            }
            lat++
        }
        return data
    }

    private fun sphereVertex(
        data: FloatArray, offset: Int, radius: Float, theta: Double, phi: Double
    ): Int {
        data[offset] = (radius * sin(theta) * cos(phi)).toFloat()
        data[offset + 1] = (radius * cos(theta)).toFloat()
        data[offset + 2] = (radius * sin(theta) * sin(phi)).toFloat()
        return offset + 3
    }

    private fun buildGrid(): FloatArray {
        val lines = 41
        val data = FloatArray(lines * 2 * 2 * 3)
        var o = 0
        var i = -20
        while (i <= 20) {
            val c = i * 1.5f
            data[o++] = c; data[o++] = 0f; data[o++] = -30f
            data[o++] = c; data[o++] = 0f; data[o++] = 30f
            data[o++] = -30f; data[o++] = 0f; data[o++] = c
            data[o++] = 30f; data[o++] = 0f; data[o++] = c
            i++
        }
        return data
    }

    /** Rectangular frame (unit size) as 8 triangles, pos3 only. */
    private fun buildFrame(): FloatArray {
        val ox = 0.5f; val oy = 0.5f
        val ix = 0.465f; val iy = 0.44f
        // Corners outer / inner, counter-clockwise from bottom-left.
        val corners = floatArrayOf(
            -ox, -oy, ox, -oy, ox, oy, -ox, oy,
            -ix, -iy, ix, -iy, ix, iy, -ix, iy
        )
        val data = FloatArray(8 * 3 * 3)
        var o = 0
        var side = 0
        while (side < 4) {
            val a = side
            val b = (side + 1) % 4
            val aIn = side + 4
            val bIn = ((side + 1) % 4) + 4
            o = putCorner(data, o, corners, a)
            o = putCorner(data, o, corners, b)
            o = putCorner(data, o, corners, bIn)
            o = putCorner(data, o, corners, a)
            o = putCorner(data, o, corners, bIn)
            o = putCorner(data, o, corners, aIn)
            side++
        }
        return data
    }

    private fun putCorner(data: FloatArray, offset: Int, corners: FloatArray, corner: Int): Int {
        data[offset] = corners[corner * 2]
        data[offset + 1] = corners[corner * 2 + 1]
        data[offset + 2] = 0f
        return offset + 3
    }

    private fun buildRing(inner: Float, outer: Float, segments: Int): FloatArray {
        val data = FloatArray((segments + 1) * 2 * 3)
        var s = 0
        while (s <= segments) {
            val a = 2.0 * PI * s / segments
            val ca = cos(a).toFloat()
            val sa = sin(a).toFloat()
            data[s * 6] = ca * inner; data[s * 6 + 1] = sa * inner; data[s * 6 + 2] = 0f
            data[s * 6 + 3] = ca * outer; data[s * 6 + 4] = sa * outer; data[s * 6 + 5] = 0f
            s++
        }
        return data
    }

    private fun buildDisc(radius: Float, segments: Int): FloatArray {
        val data = FloatArray((segments + 2) * 3)
        var s = 0
        while (s <= segments) {
            val a = 2.0 * PI * s / segments
            data[(s + 1) * 3] = (cos(a) * radius).toFloat()
            data[(s + 1) * 3 + 1] = (sin(a) * radius).toFloat()
            data[(s + 1) * 3 + 2] = 0f
            s++
        }
        return data
    }

    companion object {
        private const val PANEL_COUNT = 6
        private const val PANEL_DISTANCE = 3.4f
        private const val SKY_RADIUS = 45f
        private const val PARTICLE_COUNT = 350
        private const val CURSOR_DISTANCE = 2.6f
        private const val CURSOR_RING_INNER = 0.030f
        private const val CURSOR_RING_OUTER = 0.043f
        private const val CURSOR_DOT_RADIUS = 0.009f
        private const val ARC_INNER = 0.050f
        private const val ARC_OUTER = 0.064f
        private const val ARC_SEGMENTS = 48
        private const val BENGALI_DIGITS = "০১২৩৪৫৬৭৮৯"

        private const val SKY_VS =
            "attribute vec3 aPos;\n" +
                "uniform mat4 uMvp;\n" +
                "varying vec3 vDir;\n" +
                "void main() {\n" +
                "    vDir = aPos;\n" +
                "    gl_Position = uMvp * vec4(aPos, 1.0);\n" +
                "}\n"

        private const val SKY_FS =
            "precision mediump float;\n" +
                "varying vec3 vDir;\n" +
                "void main() {\n" +
                "    vec3 dir = normalize(vDir);\n" +
                "    float h = dir.y;\n" +
                "    vec3 top = vec3(0.012, 0.045, 0.12);\n" +
                "    vec3 mid = vec3(0.03, 0.22, 0.32);\n" +
                "    vec3 horizon = vec3(0.10, 0.44, 0.46);\n" +
                "    vec3 below = vec3(0.015, 0.09, 0.12);\n" +
                "    vec3 col = mix(horizon, mid, smoothstep(0.0, 0.35, h));\n" +
                "    col = mix(col, top, smoothstep(0.3, 0.85, h));\n" +
                "    col = mix(below, col, smoothstep(-0.25, 0.02, h));\n" +
                "    vec3 sunDir = normalize(vec3(-0.35, 0.10, -1.0));\n" +
                "    float glow = pow(max(dot(dir, sunDir), 0.0), 14.0);\n" +
                "    col += vec3(0.85, 0.45, 0.18) * glow * 0.32;\n" +
                "    gl_FragColor = vec4(col, 1.0);\n" +
                "}\n"

        private const val GRID_VS =
            "attribute vec3 aPos;\n" +
                "uniform mat4 uMvp;\n" +
                "uniform mat4 uModel;\n" +
                "varying vec3 vWorld;\n" +
                "void main() {\n" +
                "    vWorld = (uModel * vec4(aPos, 1.0)).xyz;\n" +
                "    gl_Position = uMvp * vec4(aPos, 1.0);\n" +
                "}\n"

        private const val GRID_FS =
            "precision mediump float;\n" +
                "varying vec3 vWorld;\n" +
                "uniform float uGround;\n" +
                "void main() {\n" +
                "    float dist = length(vWorld.xz);\n" +
                "    float fade = 1.0 - smoothstep(4.0, 27.0, dist);\n" +
                "    if (uGround > 0.5) {\n" +
                "        vec3 col = mix(vec3(0.02, 0.13, 0.16), vec3(0.05, 0.30, 0.33), fade);\n" +
                "        col += vec3(0.0, 0.20, 0.18) * exp(-dist * 0.30);\n" +
                "        gl_FragColor = vec4(col, 1.0);\n" +
                "    } else {\n" +
                "        gl_FragColor = vec4(vec3(0.15, 0.85, 0.80), fade * 0.5);\n" +
                "    }\n" +
                "}\n"

        private const val PARTICLE_VS =
            "attribute vec3 aPos;\n" +
                "uniform mat4 uMvp;\n" +
                "uniform float uPointScale;\n" +
                "varying float vFade;\n" +
                "void main() {\n" +
                "    vec4 clip = uMvp * vec4(aPos, 1.0);\n" +
                "    gl_Position = clip;\n" +
                "    float size = uPointScale * 0.035 / max(clip.w, 0.1);\n" +
                "    gl_PointSize = clamp(size, 2.0, 14.0);\n" +
                "    vFade = clamp(1.6 - clip.w * 0.12, 0.15, 1.0);\n" +
                "}\n"

        private const val PARTICLE_FS =
            "precision mediump float;\n" +
                "varying float vFade;\n" +
                "void main() {\n" +
                "    float d = length(gl_PointCoord - vec2(0.5));\n" +
                "    float a = smoothstep(0.5, 0.12, d) * 0.7 * vFade;\n" +
                "    gl_FragColor = vec4(vec3(0.72, 0.94, 1.0), a);\n" +
                "}\n"

        private const val PANEL_VS =
            "attribute vec3 aPos;\n" +
                "attribute vec2 aTexCoord;\n" +
                "uniform mat4 uMvp;\n" +
                "varying vec2 vTexCoord;\n" +
                "void main() {\n" +
                "    vTexCoord = aTexCoord;\n" +
                "    gl_Position = uMvp * vec4(aPos, 1.0);\n" +
                "}\n"

        private const val PANEL_FS =
            "precision mediump float;\n" +
                "varying vec2 vTexCoord;\n" +
                "uniform sampler2D uTexture;\n" +
                "uniform vec4 uTint;\n" +
                "void main() {\n" +
                "    gl_FragColor = texture2D(uTexture, vTexCoord) * uTint;\n" +
                "}\n"

        private const val SOLID_VS =
            "attribute vec3 aPos;\n" +
                "uniform mat4 uMvp;\n" +
                "void main() {\n" +
                "    gl_Position = uMvp * vec4(aPos, 1.0);\n" +
                "}\n"

        private const val SOLID_FS =
            "precision mediump float;\n" +
                "uniform vec4 uColor;\n" +
                "void main() {\n" +
                "    gl_FragColor = uColor;\n" +
                "}\n"
    }
}
