package com.rakibfriendgroup.batashvr.vr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix as GraphicsMatrix
import android.graphics.SurfaceTexture
import android.media.AudioAttributes
import android.media.ExifInterface
import android.media.MediaPlayer
import android.net.Uri
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.Handler
import android.os.Looper
import android.view.Surface
import com.rakibfriendgroup.batashvr.core.Settings
import java.io.IOException
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * সিনেমা renderer: side-by-side stereo, IPD অনুযায়ী eye offset, FOV
 * projection, আর Team A-র [GlUtils] দিয়ে FBO + barrel distortion pipeline
 * (প্রতি চোখ আলাদা করে একই eye-FBO-তে render করে distortion quad দিয়ে
 * নিজের অর্ধেকে বসানো হয়)।
 *
 * Video: MediaPlayer + SurfaceTexture (GL_TEXTURE_EXTERNAL_OES), loop নয়,
 * শেষ হলে শেষ frame-এ থেমে থাকে। Photo: downsample করা Bitmap texture,
 * flat screen অথবা ৩৬০° equirect sphere। SBS toggle-এ প্রতি চোখ texture-এর
 * নিজের অর্ধেক দেখে।
 *
 * Error হলে [onExit] main thread-এ handler দিয়ে ডাকা হয় — GL thread থেকে
 * সরাসরি UI ছোঁয়া হয় না।
 */
class CinemaRenderer(
    ctx: Context,
    private val settings: Settings,
    private val tracker: HeadTracker,
    private val mediaUri: Uri,
    private val isVideo: Boolean,
    private val onExit: () -> Unit
) : GLSurfaceView.Renderer {

    private val appContext: Context = ctx.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val mediaScreen = MediaScreen()

    /** মাপা FPS (প্রতি ৫০০ ms-এ হালনাগাদ)। */
    @Volatile
    var fps: Int = 0
        private set

    @Volatile
    var sbsEnabled: Boolean = false
        private set

    @Volatile
    var mode360Enabled: Boolean = false
        private set

    @Volatile
    var isPlaying: Boolean = false
        private set

    // ---------------------------------------------------------- GL অবস্থা
    // শুধু GL thread ছোঁয় (mediaReady ছাড়া)।
    private var surfaceWidth = 0
    private var surfaceHeight = 0
    private var distortionProgram = 0
    private var distLocTexture = -1
    private var distLocStrength = -1
    private var distLocChromatic = -1
    private var distLocVignette = -1
    private var distLocEyeCenter = -1
    private var quadVbo = 0
    private var fbo: IntArray? = null
    private var fboWidth = 0
    private var fboHeight = 0
    private var mediaTextureId = 0

    @Volatile
    private var mediaReady = false

    @Volatile
    private var destroyed = false

    @Volatile
    private var errorReported = false

    // ---------------------------------------------------------- media অবস্থা
    private val mediaLock = Any()
    private var mediaPlayer: MediaPlayer? = null
    private var surfaceTexture: SurfaceTexture? = null
    private var surface: Surface? = null
    private var playerPrepared = false
    private var desiredPlaying = true
    private var playbackEnded = false
    private var savedPositionMs = 0

    @Volatile
    private var frameAvailable = false

    @Volatile
    private var mediaAspect = 16f / 9f

    // ---------------------------------------------------------- matrix (pre-allocated)
    private val projection = FloatArray(16)
    private val viewHead = FloatArray(16)
    private val viewEye = FloatArray(16)
    private val eyeTranslate = FloatArray(16)
    private val mvp = FloatArray(16)
    private val videoTexMatrix = FloatArray(16)
    private val photoTexMatrix = FloatArray(16)

    private var fpsFrameCount = 0
    private var fpsWindowStartNs = 0L

    init {
        Matrix.setIdentityM(videoTexMatrix, 0)
        // Bitmap-এর উপরের row v=0-তে থাকে; quad/sphere-এর UV উপরে v=1,
        // তাই ছবির জন্য Y flip matrix।
        Matrix.setIdentityM(photoTexMatrix, 0)
        Matrix.translateM(photoTexMatrix, 0, 0f, 1f, 0f)
        Matrix.scaleM(photoTexMatrix, 0, 1f, -1f, 1f)
    }

    // ---------------------------------------------------------- Renderer

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        // নতুন EGL context: পুরনো id গুলো আর বৈধ নয়, শুধু ভুলে যাও।
        distortionProgram = 0
        quadVbo = 0
        fbo = null
        fboWidth = 0
        fboHeight = 0
        mediaTextureId = 0
        mediaReady = false
        frameAvailable = false
        fpsFrameCount = 0
        fpsWindowStartNs = System.nanoTime()

        GLES20.glClearColor(0.01f, 0.01f, 0.025f, 1f)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        GLES20.glDisable(GLES20.GL_BLEND)

        try {
            mediaScreen.initGl()
            distortionProgram =
                GlUtils.compileProgram(GlUtils.DISTORTION_VS, GlUtils.DISTORTION_FS)
            distLocTexture =
                GLES20.glGetUniformLocation(distortionProgram, "uTexture")
            distLocStrength =
                GLES20.glGetUniformLocation(distortionProgram, "uStrength")
            distLocChromatic =
                GLES20.glGetUniformLocation(distortionProgram, "uChromatic")
            distLocVignette =
                GLES20.glGetUniformLocation(distortionProgram, "uVignette")
            distLocEyeCenter =
                GLES20.glGetUniformLocation(distortionProgram, "uEyeCenter")
            quadVbo = GlUtils.createFullscreenQuad()
        } catch (e: RuntimeException) {
            reportError()
            return
        }
        ensureMediaOnGlThread()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        surfaceWidth = width
        surfaceHeight = height
        if (width <= 0 || height <= 0) return
        val quality = settings.qualityScale.coerceIn(0.5f, 1f)
        val eyeW = max(1, (width / 2f * quality).roundToInt())
        val eyeH = max(1, (height * quality).roundToInt())
        if (fbo != null && eyeW == fboWidth && eyeH == fboHeight) return
        fbo?.let { GlUtils.deleteFramebuffer(it) }
        fbo = null
        try {
            fbo = GlUtils.createFramebuffer(eyeW, eyeH)
            fboWidth = eyeW
            fboHeight = eyeH
        } catch (e: RuntimeException) {
            // FBO না হলে সরাসরি render-এ ফিরে যাও (distortion ছাড়া)।
            fbo = null
            fboWidth = 0
            fboHeight = 0
        }
    }

    override fun onDrawFrame(gl: GL10?) {
        updateFps()
        if (surfaceWidth <= 0 || surfaceHeight <= 0) return
        updateVideoTexture()
        tracker.getViewMatrix(viewHead)

        val eyeFbo = fbo
        if (eyeFbo != null && distortionProgram != 0) {
            // Team A-র একই pipeline: distortion বন্ধ থাকলেও FBO blit হয়
            // (strength 0), যাতে vignette ও quality scale একইভাবে কাজ করে।
            // আগে পুরো পর্দা কালো, তারপর প্রতি চোখ: FBO-তে scene, তারপর
            // distortion quad দিয়ে নিজের অর্ধেকে।
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glViewport(0, 0, surfaceWidth, surfaceHeight)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
            val eyeAspect = fboWidth.toFloat() / max(1, fboHeight)
            for (eye in 0..1) {
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, eyeFbo[0])
                GLES20.glViewport(0, 0, fboWidth, fboHeight)
                GLES20.glClear(
                    GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT
                )
                drawEye(eye, eyeAspect)
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                GLES20.glViewport(
                    eye * surfaceWidth / 2, 0,
                    if (eye == 0) surfaceWidth / 2
                    else surfaceWidth - surfaceWidth / 2,
                    surfaceHeight
                )
                drawDistortionQuad(eyeFbo[1])
            }
        } else {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glViewport(0, 0, surfaceWidth, surfaceHeight)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
            val eyeAspect = (surfaceWidth / 2f) / max(1, surfaceHeight)
            for (eye in 0..1) {
                GLES20.glViewport(
                    eye * surfaceWidth / 2, 0,
                    if (eye == 0) surfaceWidth / 2
                    else surfaceWidth - surfaceWidth / 2,
                    surfaceHeight
                )
                drawEye(eye, eyeAspect)
            }
        }
    }

    private fun drawEye(eye: Int, eyeAspect: Float) {
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        val fovY = settings.fovDeg.coerceIn(60f, 120f)
        Matrix.perspectiveM(projection, 0, fovY, eyeAspect, 0.1f, 60f)

        // IPD-র অর্ধেক eye offset: বাম চোখ -x, ডান চোখ +x; view-তে উল্টো translate।
        val halfIpdM = settings.ipdMm.coerceIn(50f, 80f) / 2000f
        Matrix.setIdentityM(eyeTranslate, 0)
        Matrix.translateM(
            eyeTranslate, 0,
            if (eye == 0) halfIpdM else -halfIpdM, 0f, 0f
        )
        Matrix.multiplyMM(viewEye, 0, eyeTranslate, 0, viewHead, 0)
        Matrix.multiplyMM(mvp, 0, projection, 0, viewEye, 0)

        val sbsEye = if (sbsEnabled) eye else -1
        if (mediaReady && mediaTextureId != 0) {
            val texMatrix = if (isVideo) videoTexMatrix else photoTexMatrix
            if (mode360Enabled && !isVideo) {
                mediaScreen.drawSphere(
                    mediaTextureId, external = false, mvp, texMatrix, sbsEye
                )
            } else {
                mediaScreen.drawFloor(mvp)
                mediaScreen.drawFlat(
                    mediaTextureId, external = isVideo, mvp, texMatrix, sbsEye
                )
            }
        } else {
            mediaScreen.drawFloor(mvp)
            mediaScreen.drawPlaceholder(mvp)
        }
    }

    private fun drawDistortionQuad(fboTextureId: Int) {
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glUseProgram(distortionProgram)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fboTextureId)
        GLES20.glUniform1i(distLocTexture, 0)
        GLES20.glUniform1f(
            distLocStrength,
            if (settings.distortionOn) {
                settings.distortionStrength.coerceIn(0f, 0.5f)
            } else {
                0f
            }
        )
        GLES20.glUniform1f(
            distLocChromatic,
            if (settings.distortionOn && settings.chromaticOn) 1f else 0f
        )
        GLES20.glUniform1f(distLocVignette, if (settings.vignette) 1f else 0f)
        GLES20.glUniform2f(distLocEyeCenter, 0.5f, 0.5f)
        GlUtils.drawFullscreenQuad(quadVbo, distortionProgram)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
    }

    // ---------------------------------------------------------- নিয়ন্ত্রণ

    /** Video চালানো/থামানো। ছবিতে কিছু করে না। যেকোনো thread থেকে চলবে। */
    fun togglePlayPause() {
        if (!isVideo) return
        synchronized(mediaLock) {
            desiredPlaying = !desiredPlaying
            val player = mediaPlayer ?: return
            if (!playerPrepared) return // prepared হলে desiredPlaying অনুযায়ী চলবে
            try {
                if (desiredPlaying) {
                    if (playbackEnded) {
                        player.seekTo(0)
                        playbackEnded = false
                    }
                    player.start()
                    isPlaying = true
                } else {
                    player.pause()
                    isPlaying = false
                    savedPositionMs = player.currentPosition
                }
            } catch (e: IllegalStateException) {
                reportError()
            }
        }
    }

    /** Audio focus হারালে থামানোর জন্য: চললে pause, অবস্থান মনে থাকে। */
    fun pausePlayback() {
        if (!isVideo) return
        synchronized(mediaLock) {
            desiredPlaying = false
            val player = mediaPlayer ?: return
            if (!playerPrepared || !isPlaying) return
            try {
                player.pause()
                isPlaying = false
                savedPositionMs = player.currentPosition
            } catch (e: IllegalStateException) {
                reportError()
            }
        }
    }

    /** SBS: প্রতি চোখ texture-এর নিজের অর্ধেক দেখবে (বাম চোখ বাম অর্ধেক)। */
    fun toggleSbs() {
        sbsEnabled = !sbsEnabled
        updateScreenAspect()
    }

    /** ৩৬০° equirect sphere (শুধু ছবিতে; video-তে কিছু করে না)। */
    fun toggle360() {
        if (isVideo) return
        mode360Enabled = !mode360Enabled
    }

    /**
     * MediaPlayer, SurfaceTexture ও Surface মুক্ত করে; অবস্থান ও
     * চলছিল কিনা মনে রাখে, যাতে resume-এ আবার তৈরি করে সেখান থেকে চলতে পারে।
     * বারবার ডাকা নিরাপদ। যেকোনো thread থেকে চলবে।
     */
    fun release() {
        synchronized(mediaLock) {
            val player = mediaPlayer
            if (player != null) {
                if (playerPrepared && !playbackEnded) {
                    try {
                        savedPositionMs = player.currentPosition
                    } catch (e: IllegalStateException) {
                        // অবস্থান পড়া না গেলে আগেরটাই থাক।
                    }
                }
                try {
                    player.setOnPreparedListener(null)
                    player.setOnCompletionListener(null)
                    player.setOnErrorListener(null)
                    player.setOnVideoSizeChangedListener(null)
                } catch (e: IllegalStateException) {
                    // release-এর আগে listener সরানো ব্যর্থ হলেও এগিয়ে যাও।
                }
                player.release()
            }
            mediaPlayer = null
            playerPrepared = false
            isPlaying = false
            surface?.release()
            surface = null
            surfaceTexture?.setOnFrameAvailableListener(null)
            surfaceTexture?.release()
            surfaceTexture = null
            frameAvailable = false
            mediaReady = false
        }
    }

    /** Activity ধ্বংস হচ্ছে: আর media তৈরি হবে না, সব মুক্ত। */
    fun markDestroyed() {
        destroyed = true
        release()
    }

    /**
     * GL thread-এ media তৈরি নিশ্চিত করে (surface তৈরি/resume-এর পর)।
     * Activity চাইলে glView.queueEvent দিয়ে ডাকতে পারে।
     */
    fun ensureMediaOnGlThread() {
        if (destroyed || errorReported) return
        if (isVideo) ensureVideo() else ensurePhoto()
    }

    // ---------------------------------------------------------- video

    private fun ensureVideo() {
        synchronized(mediaLock) {
            if (mediaPlayer != null || destroyed) return

            val texIds = IntArray(1)
            GLES20.glGenTextures(1, texIds, 0)
            mediaTextureId = texIds[0]
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, mediaTextureId)
            GLES20.glTexParameteri(
                GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR
            )
            GLES20.glTexParameteri(
                GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR
            )
            GLES20.glTexParameteri(
                GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE
            )
            GLES20.glTexParameteri(
                GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE
            )
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)

            val st = SurfaceTexture(mediaTextureId)
            st.setOnFrameAvailableListener(
                { frameAvailable = true }, mainHandler
            )
            surfaceTexture = st
            val surf = Surface(st)
            surface = surf

            val player = MediaPlayer()
            mediaPlayer = player
            playerPrepared = false
            try {
                player.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build()
                )
                player.setSurface(surf)
                player.setDataSource(appContext, mediaUri)
                player.isLooping = false
                player.setOnPreparedListener { mp ->
                    synchronized(mediaLock) {
                        if (mp !== mediaPlayer) return@setOnPreparedListener
                        playerPrepared = true
                        if (mp.videoWidth > 0 && mp.videoHeight > 0) {
                            mediaAspect =
                                mp.videoWidth.toFloat() / mp.videoHeight.toFloat()
                            updateScreenAspect()
                        }
                        try {
                            if (savedPositionMs > 0) mp.seekTo(savedPositionMs)
                            when {
                                playbackEnded -> {
                                    // শেষ frame দেখিয়ে থেমে থাকো।
                                    mp.start()
                                    mp.pause()
                                    isPlaying = false
                                }
                                desiredPlaying -> {
                                    mp.start()
                                    isPlaying = true
                                }
                                else -> {
                                    // প্রথম frame দেখানোর জন্য start করে থামাও।
                                    mp.start()
                                    mp.pause()
                                    isPlaying = false
                                }
                            }
                        } catch (e: IllegalStateException) {
                            reportError()
                        }
                    }
                }
                player.setOnCompletionListener { mp ->
                    synchronized(mediaLock) {
                        if (mp !== mediaPlayer) return@setOnCompletionListener
                        playbackEnded = true
                        desiredPlaying = false
                        isPlaying = false
                        try {
                            savedPositionMs = mp.duration.coerceAtLeast(0)
                            mp.pause()
                        } catch (e: IllegalStateException) {
                            // শেষ অবস্থায় pause না হলেও শেষ frame থাকবে।
                        }
                    }
                }
                player.setOnErrorListener { mp, _, _ ->
                    synchronized(mediaLock) {
                        if (mp === mediaPlayer) isPlaying = false
                    }
                    reportError()
                    true
                }
                player.setOnVideoSizeChangedListener { mp, width, height ->
                    if (width > 0 && height > 0) {
                        synchronized(mediaLock) {
                            if (mp !== mediaPlayer) return@setOnVideoSizeChangedListener
                        }
                        mediaAspect = width.toFloat() / height.toFloat()
                        updateScreenAspect()
                    }
                }
                player.prepareAsync()
            } catch (e: IOException) {
                releaseLocked()
                reportError()
            } catch (e: IllegalStateException) {
                releaseLocked()
                reportError()
            } catch (e: SecurityException) {
                releaseLocked()
                reportError()
            }
        }
    }

    /** mediaLock ধরা অবস্থায় player/surface মুক্ত করে। */
    private fun releaseLocked() {
        mediaPlayer?.release()
        mediaPlayer = null
        playerPrepared = false
        isPlaying = false
        surface?.release()
        surface = null
        surfaceTexture?.setOnFrameAvailableListener(null)
        surfaceTexture?.release()
        surfaceTexture = null
        frameAvailable = false
        mediaReady = false
    }

    private fun updateVideoTexture() {
        if (!isVideo || !frameAvailable) return
        synchronized(mediaLock) {
            val st = surfaceTexture ?: return
            if (!frameAvailable) return
            try {
                st.updateTexImage()
                st.getTransformMatrix(videoTexMatrix)
                frameAvailable = false
                mediaReady = true
            } catch (e: RuntimeException) {
                frameAvailable = false
            }
        }
    }

    // ---------------------------------------------------------- photo

    private fun ensurePhoto() {
        if (mediaReady && mediaTextureId != 0) return
        val bitmap = try {
            decodeDownsampled(mediaUri)
        } catch (e: OutOfMemoryError) {
            null
        } catch (e: RuntimeException) {
            null
        }
        if (bitmap == null) {
            reportError()
            return
        }
        mediaAspect = bitmap.width.toFloat() / max(1, bitmap.height).toFloat()
        updateScreenAspect()
        mediaTextureId = GlUtils.createTexture(bitmap)
        // Power-of-two মাপ হলে mipmap + অনুভূমিক repeat (৩৬০° seam-এর জন্য)।
        if (isPowerOfTwo(bitmap.width) && isPowerOfTwo(bitmap.height)) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, mediaTextureId)
            GLES20.glTexParameteri(
                GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_LINEAR
            )
            GLES20.glTexParameteri(
                GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_REPEAT
            )
            GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        }
        bitmap.recycle()
        mediaReady = true
    }

    /**
     * ContentResolver থেকে ছবি পড়ে: সর্বোচ্চ মাত্রা 4096 px এবং মোট
     * প্রায় ৮ মেগাপিক্সেলের মধ্যে downsample, EXIF orientation প্রয়োগ।
     */
    private fun decodeDownsampled(uri: Uri): Bitmap? {
        val resolver = appContext.contentResolver

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { input ->
            BitmapFactory.decodeStream(input, null, bounds)
        } ?: return null
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / sample > MAX_PHOTO_DIMENSION ||
            (bounds.outWidth / sample).toLong() *
            (bounds.outHeight / sample) > MAX_PHOTO_PIXELS
        ) {
            sample *= 2
        }

        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = resolver.openInputStream(uri)?.use { input ->
            BitmapFactory.decodeStream(input, null, options)
        } ?: return null

        return applyExifOrientation(uri, decoded)
    }

    private fun applyExifOrientation(uri: Uri, bitmap: Bitmap): Bitmap {
        val orientation = try {
            appContext.contentResolver.openInputStream(uri)?.use { input ->
                ExifInterface(input).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (e: IOException) {
            ExifInterface.ORIENTATION_NORMAL
        } catch (e: RuntimeException) {
            ExifInterface.ORIENTATION_NORMAL
        }
        val matrix = GraphicsMatrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        return try {
            val rotated = Bitmap.createBitmap(
                bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true
            )
            if (rotated !== bitmap) bitmap.recycle()
            rotated
        } catch (e: OutOfMemoryError) {
            bitmap
        }
    }

    private fun isPowerOfTwo(value: Int): Boolean =
        value > 0 && (value and (value - 1)) == 0

    // ---------------------------------------------------------- সহায়ক

    private fun updateScreenAspect() {
        // SBS-তে প্রতি চোখ অর্ধেক দেখে, তাই পর্দার aspect অর্ধেকের aspect।
        mediaScreen.setAspectRatio(
            if (sbsEnabled) mediaAspect / 2f else mediaAspect
        )
    }

    private fun updateFps() {
        fpsFrameCount++
        val now = System.nanoTime()
        val elapsedNs = now - fpsWindowStartNs
        if (elapsedNs >= 500_000_000L) {
            fps = (fpsFrameCount * 1_000_000_000L / elapsedNs).toInt()
            fpsFrameCount = 0
            fpsWindowStartNs = now
        }
    }

    /** Error একবারই জানানো হয়, সবসময় main thread-এ। */
    private fun reportError() {
        if (errorReported || destroyed) return
        errorReported = true
        mainHandler.post { onExit() }
    }

    private companion object {
        const val MAX_PHOTO_DIMENSION = 4096
        const val MAX_PHOTO_PIXELS = 8_388_608L // 4096 x 2048
    }
}
