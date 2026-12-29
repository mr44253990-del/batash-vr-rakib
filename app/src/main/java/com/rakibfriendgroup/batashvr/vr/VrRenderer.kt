package com.rakibfriendgroup.batashvr.vr

import android.content.Context
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.Handler
import android.os.Looper
import com.rakibfriendgroup.batashvr.core.Settings
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * Side-by-side stereo renderer for the VR home scene (Team A).
 *
 * Pipeline per eye: render [Scene] into an FBO at
 * `qualityScale` of the eye viewport (with an IPD eye offset and FOV
 * projection), then blit that FBO to the eye's half of the screen through
 * the barrel-distortion shader in [GlUtils] (chromatic aberration and
 * vignette follow their settings toggles; with distortion off the blit is
 * straight, strength 0).
 *
 * Gaze dwell, tap and remote click all funnel into [dispatch], which calls
 * [onAction] on the main thread with "cinema" / "settings" / "about" /
 * "exit" / "recenter". A recenter action also recenters the [tracker] here,
 * so the activity may simply ignore that id.
 *
 * Settings fields are read every frame, so changes apply without recreating
 * the renderer (except dwell time, which is fixed when [GazeInput] is made).
 * No allocation happens per frame.
 */
class VrRenderer(
    private val ctx: Context,
    private val settings: Settings,
    private val tracker: HeadTracker,
    private val onAction: (String) -> Unit
) : GLSurfaceView.Renderer {

    /** Measured frames per second over the last one-second window. */
    @Volatile
    var fps: Int = 0
        private set

    private val scene = Scene(settings)
    private val gaze = GazeInput(settings.dwellMs)
    private val mainHandler = Handler(Looper.getMainLooper())

    // GL objects (recreated in onSurfaceCreated; 0 = none / context lost).
    private var distortionProgram = 0
    private var quadVbo = 0
    private var quadPosLoc = -1
    private var quadTexLoc = -1
    private var distTextureLoc = -1
    private var distStrengthLoc = -1
    private var distChromaticLoc = -1
    private var distVignetteLoc = -1
    private var distEyeCenterLoc = -1
    private var fbo: IntArray? = null
    private var fboWidth = 0
    private var fboHeight = 0

    private var surfaceWidth = 0
    private var surfaceHeight = 0

    // Pre-allocated scratch — nothing below allocates in onDrawFrame.
    private val viewMatrix = FloatArray(16)
    private val eyeViewMatrix = FloatArray(16)
    private val projMatrix = FloatArray(16)
    private val translateMatrix = FloatArray(16)
    private val forward = FloatArray(3)

    private var frameCount = 0
    private var fpsWindowStartNs = 0L

    init {
        // Wire the tracking-related settings in case the activity does not.
        tracker.sensitivity = settings.sensitivity
        tracker.seatedMode = settings.seatedMode
        scene.registerPanels(gaze)
    }

    // ------------------------------------------------------------- public API

    /** Tap on the screen: activates the panel currently under the gaze cursor. */
    fun onTap() {
        val id = gaze.clickNow()
        if (id != null) dispatch(id)
    }

    /** Remote / gamepad confirm button: same as [onTap]. */
    fun onRemoteClick() {
        val id = gaze.clickNow()
        if (id != null) dispatch(id)
    }

    /** Recenters head tracking (current direction becomes straight ahead). */
    fun onRecenter() {
        tracker.recenter()
    }

    private fun dispatch(id: String) {
        if (id == "recenter") tracker.recenter()
        // Actions start activities, so always deliver on the main thread;
        // dwell completion happens on the GL thread.
        mainHandler.post { onAction(id) }
    }

    // ------------------------------------------------------------ GLSurfaceView

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0.012f, 0.045f, 0.12f, 1f)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthFunc(GLES20.GL_LEQUAL)
        GLES20.glDisable(GLES20.GL_CULL_FACE)

        scene.initGl()
        scene.registerPanels(gaze)

        distortionProgram = GlUtils.compileProgram(GlUtils.DISTORTION_VS, GlUtils.DISTORTION_FS)
        quadPosLoc = GLES20.glGetAttribLocation(distortionProgram, "aPos")
        quadTexLoc = GLES20.glGetAttribLocation(distortionProgram, "aTexCoord")
        distTextureLoc = GLES20.glGetUniformLocation(distortionProgram, "uTexture")
        distStrengthLoc = GLES20.glGetUniformLocation(distortionProgram, "uStrength")
        distChromaticLoc = GLES20.glGetUniformLocation(distortionProgram, "uChromatic")
        distVignetteLoc = GLES20.glGetUniformLocation(distortionProgram, "uVignette")
        distEyeCenterLoc = GLES20.glGetUniformLocation(distortionProgram, "uEyeCenter")
        quadVbo = GlUtils.createFullscreenQuad()

        // Any previous FBO belonged to a lost context; onSurfaceChanged /
        // the next frame recreates it at the right size.
        fbo = null
        fboWidth = 0
        fboHeight = 0
        frameCount = 0
        fpsWindowStartNs = System.nanoTime()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        surfaceWidth = width
        surfaceHeight = height
        ensureFbo()
    }

    override fun onDrawFrame(gl: GL10?) {
        if (surfaceWidth <= 0 || surfaceHeight <= 0 || distortionProgram == 0) return
        ensureFbo()
        val currentFbo = fbo ?: return

        updateFps()

        val nowMs = System.currentTimeMillis()
        tracker.getViewMatrix(viewMatrix)
        tracker.getForward(forward)
        val completed = gaze.update(forward, nowMs)
        if (completed != null) dispatch(completed)
        val hoverId = gaze.hoverId()
        val dwellProgress = gaze.dwellProgress()

        val eyeViewportWidth = surfaceWidth / 2
        val aspect = eyeViewportWidth.toFloat() / surfaceHeight.toFloat()
        val fovY = settings.fovDeg.coerceIn(60f, 120f)
        Matrix.perspectiveM(projMatrix, 0, fovY, aspect, NEAR, FAR)
        val eyeOffset = settings.ipdMm.coerceIn(50f, 80f) / 1000f / 2f

        var eye = 0
        while (eye < 2) {
            val eyeX = if (eye == 0) -eyeOffset else eyeOffset
            // Eye view = translate(-eyeX) * head view (eye sits at +eyeX in
            // head space, so world points shift by -eyeX in eye space).
            Matrix.setIdentityM(translateMatrix, 0)
            Matrix.translateM(translateMatrix, 0, -eyeX, 0f, 0f)
            Matrix.multiplyMM(eyeViewMatrix, 0, translateMatrix, 0, viewMatrix, 0)

            // 1) Scene into the FBO at quality-scaled resolution.
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, currentFbo[0])
            GLES20.glViewport(0, 0, fboWidth, fboHeight)
            GLES20.glClearColor(0.012f, 0.045f, 0.12f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
            scene.draw(eyeViewMatrix, projMatrix, hoverId, dwellProgress, nowMs, fboHeight)

            // 2) Distortion blit into this eye's half of the screen.
            val viewportX = if (eye == 0) 0 else eyeViewportWidth
            val viewportW = if (eye == 0) eyeViewportWidth else surfaceWidth - eyeViewportWidth
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glViewport(viewportX, 0, viewportW, surfaceHeight)
            GLES20.glDisable(GLES20.GL_DEPTH_TEST)
            GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glDepthMask(false)
            GLES20.glUseProgram(distortionProgram)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, currentFbo[1])
            GLES20.glUniform1i(distTextureLoc, 0)
            GLES20.glUniform1f(
                distStrengthLoc,
                if (settings.distortionOn) settings.distortionStrength.coerceIn(0f, 0.5f) else 0f
            )
            GLES20.glUniform1f(
                distChromaticLoc,
                if (settings.distortionOn && settings.chromaticOn) 1f else 0f
            )
            GLES20.glUniform1f(distVignetteLoc, if (settings.vignette) 1f else 0f)
            GLES20.glUniform2f(distEyeCenterLoc, 0.5f, 0.5f)
            GlUtils.drawFullscreenQuad(quadVbo, quadPosLoc, quadTexLoc)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
            GLES20.glDepthMask(true)
            GLES20.glEnable(GLES20.GL_DEPTH_TEST)

            eye++
        }
    }

    // ------------------------------------------------------------------ helpers

    /** (Re)creates the eye FBO when size or qualityScale demands it. */
    private fun ensureFbo() {
        if (surfaceWidth <= 0 || surfaceHeight <= 0) return
        val scale = settings.qualityScale.coerceIn(0.5f, 1.0f)
        val wantWidth = maxOf(1, (surfaceWidth / 2 * scale).toInt())
        val wantHeight = maxOf(1, (surfaceHeight * scale).toInt())
        if (fbo != null && wantWidth == fboWidth && wantHeight == fboHeight) return
        fbo?.let { GlUtils.deleteFramebuffer(it) }
        fbo = GlUtils.createFramebuffer(wantWidth, wantHeight)
        fboWidth = wantWidth
        fboHeight = wantHeight
    }

    private fun updateFps() {
        frameCount++
        val nowNs = System.nanoTime()
        val elapsedNs = nowNs - fpsWindowStartNs
        if (elapsedNs >= 1_000_000_000L) {
            fps = (frameCount * 1_000_000_000L / elapsedNs).toInt()
            frameCount = 0
            fpsWindowStartNs = nowNs
        }
    }

    companion object {
        private const val NEAR = 0.1f
        private const val FAR = 80f
    }
}
