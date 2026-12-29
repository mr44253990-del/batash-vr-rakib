package com.rakibfriendgroup.batashvr.vr

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.HandlerThread
import android.view.Display
import android.view.Surface
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * মাথার দিক (head orientation) ট্র্যাকার — clean-room original implementation।
 *
 * Sensor: TYPE_GAME_ROTATION_VECTOR primary (magnetometer ছাড়া, VR-এর জন্য স্থির),
 * না থাকলে TYPE_ROTATION_VECTOR fallback, তাও না থাকলে touch-only mode।
 *
 * Coordinate convention (contract):
 *  - identity orientation = সামনে -Z, ডানে +X, উপরে +Y (OpenGL camera space)।
 *  - getViewMatrix: column-major 16 float view matrix (head orientation-এর inverse)।
 *  - getForward: normalized forward vector (3 float)।
 *
 * পদ্ধতি:
 *  1. Rotation vector থেকে device->world (ENU: X=পূর্ব, Y=উত্তর, Z=উপরে) matrix।
 *  2. Display rotation অনুযায়ী SensorManager.remapCoordinateSystem দিয়ে landscape
 *     remap — ফলে matrix-এর column গুলো হয় display right / display up / screen-out।
 *  3. ENU থেকে GL world-এ reframe: GL = (ENU.x, ENU.z, -ENU.y)।
 *  4. Quaternion-এ রূপান্তর + হালকা time-based smoothing (slerp, tau ~30ms)।
 *  5. Recenter: বর্তমান forward-এর yaw বের করে তার inverse rotation ধরে রাখা হয়,
 *     ফলে recenter-এর মুহূর্তে yaw শূন্য হয়; pitch/roll স্বাভাবিক থাকে (horizon
 *     বাঁকা হয় না)। প্রথম sensor sample-এ একবার auto-recenter হয় যাতে app
 *     সামনের panel-এর দিকে মুখ করে শুরু হয়।
 *  6. Sensitivity yaw/pitch-এ গুণ হয় (roll অপরিবর্তিত)। Seated mode-এ pitch-এ
 *     নরম (soft) সীমা: 60°-এর পর অতিরিক্ত pitch কমে আসে, হঠাৎ আটকে যায় না।
 *  7. Touch drag offset (addTouchDelta) sensor orientation-এর উপর যোগ হয় —
 *     sensor থাকলেও কাজ করে, sensor না থাকলে এটাই একমাত্র look control।
 *     Offset recenter পর্যন্ত থাকে (dwell gaze যাতে drag দিয়ে করা যায়)।
 *
 * Thread-safety: sensor callback আলাদা HandlerThread-এ আসে; getViewMatrix /
 * getForward GL thread থেকে, addTouchDelta / recenter UI thread থেকে ডাকা হয়।
 * সব shared state একই lock-এর ভিতরে। প্রতি frame-এ allocation নেই।
 */
class HeadTracker(ctx: Context) : SensorEventListener {

    private val appCtx: Context = ctx.applicationContext
    private val sensorManager: SensorManager? =
        appCtx.getSystemService(Context.SENSOR_SERVICE) as? SensorManager

    private val sensor: Sensor? = sensorManager?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
        ?: sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)

    /** Rotation sensor আছে কিনা। না থাকলে touch-only fallback। */
    val hasSensor: Boolean get() = sensor != null

    /** Yaw/pitch গুণক (Prefs range 0.5..1.8)। যেকোনো thread থেকে বসানো যায়। */
    @Volatile var sensitivity: Float = 1.0f

    /** বসে খেলার mode: pitch-এ নরম সীমা। */
    @Volatile var seatedMode: Boolean = true

    private val lock = Any()

    // ---- lock-এর ভিতরে guarded state ----
    // Smoothed head orientation quaternion (x, y, z, w), GL world frame-এ।
    private var qx = 0f; private var qy = 0f; private var qz = 0f; private var qw = 1f
    private var hasOrientation = false
    // Recenter inverse-yaw quaternion (শুধু Y অক্ষের ঘূর্ণন)।
    private var rx = 0f; private var ry = 0f; private var rz = 0f; private var rw = 1f
    private var needInitialRecenter = true
    // Touch drag offset (radian)।
    private var touchYaw = 0f
    private var touchPitch = 0f
    private var lastSensorNs = 0L
    private var displayRotation = Surface.ROTATION_90

    // Pre-allocated scratch (শুধু lock-এর ভিতরে ব্যবহার হয়)।
    private val rotMat = FloatArray(9)
    private val remappedMat = FloatArray(9)
    private val euler = FloatArray(3) // yaw, pitch, roll

    private var sensorThread: HandlerThread? = null
    @Volatile private var running = false

    /** Sensor শুনতে শুরু করো। VrActivity.onResume থেকে ডাকো। বারবার ডাকলে নিরাপদ। */
    fun start() {
        if (running) return
        val sm = sensorManager ?: return
        val s = sensor ?: return // touch-only: কিছু করার নেই
        displayRotation = currentDisplayRotation()
        val thread = HandlerThread("batash-head-tracker").apply { start() }
        sensorThread = thread
        running = sm.registerListener(this, s, SensorManager.SENSOR_DELAY_GAME, Handler(thread.looper))
        if (!running) {
            thread.quitSafely()
            sensorThread = null
        }
    }

    /** Sensor বন্ধ করো। VrActivity.onPause থেকে ডাকো। */
    fun stop() {
        if (!running && sensorThread == null) return
        running = false
        sensorManager?.unregisterListener(this)
        sensorThread?.quitSafely()
        sensorThread = null
        synchronized(lock) { lastSensorNs = 0L }
    }

    /**
     * বর্তমান দিককে "সামনে" ধরো: forward-এর yaw শূন্য করা হয় (inverse yaw ধরে রাখা হয়),
     * touch offset-ও মুছে যায়। Sensor data এখনো না এলে পরের প্রথম sample-এ recenter হবে।
     */
    fun recenter() {
        synchronized(lock) {
            touchYaw = 0f
            touchPitch = 0f
            if (hasOrientation) {
                applyRecenterLocked()
            } else {
                needInitialRecenter = true
            }
        }
    }

    /**
     * Touch drag দিয়ে look offset। ডানে drag = ডানে তাকানো, উপরে drag = উপরে তাকানো।
     * Sensor থাকলেও offset যোগ হয়; recenter করলে মুছে যায়।
     */
    fun addTouchDelta(dxPx: Float, dyPx: Float) {
        synchronized(lock) {
            // Yaw positive = বামে ঘোরা (Ry), তাই ডানে drag-এ yaw কমে।
            touchYaw -= dxPx * TOUCH_RAD_PER_PX
            // উপরে drag-এ dy negative, pitch (উপরে তাকানো) বাড়ে।
            touchPitch -= dyPx * TOUCH_RAD_PER_PX
            touchPitch = touchPitch.coerceIn(-MAX_PITCH_RAD, MAX_PITCH_RAD)
            // Yaw wrap করে রাখো যাতে float precision না হারায়।
            if (touchYaw > PI_F) touchYaw -= TWO_PI_F
            else if (touchYaw < -PI_F) touchYaw += TWO_PI_F
        }
    }

    /** Column-major 16-float view matrix লেখো [out]-এ (identity = সামনে -Z)। */
    fun getViewMatrix(out: FloatArray) {
        if (out.size < 16) return
        synchronized(lock) {
            computeEulerLocked()
            val yaw = euler[0]; val pitch = euler[1]; val roll = euler[2]
            // Head orientation R = Ry(yaw) * Rx(pitch) * Rz(roll)।
            // View matrix = R-এর transpose (inverse), column-major-এ লেখা।
            val cy = cos(yaw); val sy = sin(yaw)
            val cp = cos(pitch); val sp = sin(pitch)
            val cr = cos(roll); val sr = sin(roll)
            // R-এর row গুলো:
            // row0: (cy*cr + sy*sp*sr, -cy*sr + sy*sp*cr, sy*cp)
            // row1: (cp*sr,             cp*cr,            -sp)
            // row2: (-sy*cr + cy*sp*sr, sy*sr + cy*sp*cr, cy*cp)
            // Column-major out[col*4+row] = view[row][col] = R[col][row]।
            out[0] = cy * cr + sy * sp * sr
            out[1] = -cy * sr + sy * sp * cr
            out[2] = sy * cp
            out[3] = 0f
            out[4] = cp * sr
            out[5] = cp * cr
            out[6] = -sp
            out[7] = 0f
            out[8] = -sy * cr + cy * sp * sr
            out[9] = sy * sr + cy * sp * cr
            out[10] = cy * cp
            out[11] = 0f
            out[12] = 0f; out[13] = 0f; out[14] = 0f; out[15] = 1f
        }
    }

    /** Normalized forward vector লেখো [out]-এ (3 float)। */
    fun getForward(out: FloatArray) {
        if (out.size < 3) return
        synchronized(lock) {
            computeEulerLocked()
            val yaw = euler[0]; val pitch = euler[1]
            val cp = cos(pitch)
            out[0] = -cp * sin(yaw)
            out[1] = sin(pitch)
            out[2] = -cp * cos(yaw)
            // ইতিমধ্যে unit length; তবু normalize করে নিশ্চিত করা।
            val len = sqrt(out[0] * out[0] + out[1] * out[1] + out[2] * out[2])
            if (len > 1e-6f) {
                out[0] /= len; out[1] /= len; out[2] /= len
            } else {
                out[0] = 0f; out[1] = 0f; out[2] = -1f
            }
        }
    }

    // ---------------------------------------------------------------- sensor

    override fun onSensorChanged(event: SensorEvent?) {
        if (event == null) return
        if (event.sensor.type != Sensor.TYPE_GAME_ROTATION_VECTOR &&
            event.sensor.type != Sensor.TYPE_ROTATION_VECTOR
        ) return
        synchronized(lock) {
            // 1) Device -> world (ENU) rotation matrix।
            SensorManager.getRotationMatrixFromVector(rotMat, event.values)
            // 2) Display rotation অনুযায়ী remap: column = display right/up/out।
            //    (Android-এর প্রমাণিত table; ROTATION_90 = device counter-clockwise ঘোরানো,
            //     অর্থাৎ সাধারণ landscape যেখানে ফোনের উপরের দিক বামে থাকে।)
            when (displayRotation) {
                Surface.ROTATION_0 ->
                    SensorManager.remapCoordinateSystem(
                        rotMat, SensorManager.AXIS_X, SensorManager.AXIS_Y, remappedMat
                    )
                Surface.ROTATION_90 ->
                    SensorManager.remapCoordinateSystem(
                        rotMat, SensorManager.AXIS_Y, SensorManager.AXIS_MINUS_X, remappedMat
                    )
                Surface.ROTATION_180 ->
                    SensorManager.remapCoordinateSystem(
                        rotMat, SensorManager.AXIS_MINUS_X, SensorManager.AXIS_MINUS_Y, remappedMat
                    )
                Surface.ROTATION_270 ->
                    SensorManager.remapCoordinateSystem(
                        rotMat, SensorManager.AXIS_MINUS_Y, SensorManager.AXIS_X, remappedMat
                    )
                else -> System.arraycopy(rotMat, 0, remappedMat, 0, 9)
            }
            // 3) ENU -> GL world reframe: GL row0 = ENU row0, GL row1 = ENU row2,
            //    GL row2 = -ENU row1। (row-major matrix)
            val m00 = remappedMat[0]; val m01 = remappedMat[1]; val m02 = remappedMat[2]
            val m10 = remappedMat[6]; val m11 = remappedMat[7]; val m12 = remappedMat[8]
            val m20 = -remappedMat[3]; val m21 = -remappedMat[4]; val m22 = -remappedMat[5]
            // 4) Matrix -> quaternion (x, y, z, w)।
            var nx: Float; var ny: Float; var nz: Float; var nw: Float
            val trace = m00 + m11 + m22
            if (trace > 0f) {
                val s = sqrt(trace + 1f) * 2f
                nw = 0.25f * s
                nx = (m21 - m12) / s
                ny = (m02 - m20) / s
                nz = (m10 - m01) / s
            } else if (m00 > m11 && m00 > m22) {
                val s = sqrt(1f + m00 - m11 - m22) * 2f
                nw = (m21 - m12) / s
                nx = 0.25f * s
                ny = (m01 + m10) / s
                nz = (m02 + m20) / s
            } else if (m11 > m22) {
                val s = sqrt(1f + m11 - m00 - m22) * 2f
                nw = (m02 - m20) / s
                nx = (m01 + m10) / s
                ny = 0.25f * s
                nz = (m12 + m21) / s
            } else {
                val s = sqrt(1f + m22 - m00 - m11) * 2f
                nw = (m10 - m01) / s
                nx = (m02 + m20) / s
                ny = (m12 + m21) / s
                nz = 0.25f * s
            }
            val qLen = sqrt(nx * nx + ny * ny + nz * nz + nw * nw)
            if (qLen < 1e-6f) return
            nx /= qLen; ny /= qLen; nz /= qLen; nw /= qLen

            if (!hasOrientation) {
                qx = nx; qy = ny; qz = nz; qw = nw
                hasOrientation = true
                lastSensorNs = event.timestamp
                if (needInitialRecenter) {
                    applyRecenterLocked()
                    needInitialRecenter = false
                }
                return
            }

            // 5) হালকা smoothing: time-based slerp (tau ~30ms), latency প্রায় বাড়ে না।
            var dtSec = (event.timestamp - lastSensorNs) / 1e9f
            lastSensorNs = event.timestamp
            if (dtSec < 0f) dtSec = 0f
            if (dtSec > 0.25f) dtSec = 0.25f
            val alpha = 1f - exp(-dtSec / SMOOTH_TAU_SEC)
            // Shortest path: বিপরীত hemisphere হলে target উল্টে নাও।
            var dot = qx * nx + qy * ny + qz * nz + qw * nw
            if (dot < 0f) {
                nx = -nx; ny = -ny; nz = -nz; nw = -nw
                dot = -dot
            }
            if (dot > 0.9995f) {
                // প্রায় একই দিক: nlerp যথেষ্ট।
                qx += alpha * (nx - qx)
                qy += alpha * (ny - qy)
                qz += alpha * (nz - qz)
                qw += alpha * (nw - qw)
            } else {
                val theta = kotlin.math.acos(dot.coerceIn(-1f, 1f))
                val sinTheta = sin(theta)
                val a = sin((1f - alpha) * theta) / sinTheta
                val b = sin(alpha * theta) / sinTheta
                qx = a * qx + b * nx
                qy = a * qy + b * ny
                qz = a * qz + b * nz
                qw = a * qw + b * nw
            }
            val len2 = sqrt(qx * qx + qy * qy + qz * qz + qw * qw)
            if (len2 > 1e-6f) {
                qx /= len2; qy /= len2; qz /= len2; qw /= len2
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        // Game rotation vector-এর accuracy দিয়ে কিছু করার নেই।
    }

    // ---------------------------------------------------------------- internal

    private fun currentDisplayRotation(): Int {
        return try {
            val dm = appCtx.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
            dm?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_90
        } catch (e: Exception) {
            Surface.ROTATION_90
        }
    }

    /** Lock ধরে ডাকতে হবে। বর্তমান forward-এর yaw-এর inverse ধরে রাখে। */
    private fun applyRecenterLocked() {
        // Forward = q * (0,0,-1)
        val fx = -2f * (qx * qz + qw * qy)
        val fz = -(1f - 2f * (qx * qx + qy * qy))
        val horiz = sqrt(fx * fx + fz * fz)
        if (horiz < 0.01f) {
            // প্রায় সোজা উপরে/নিচে তাকানো: yaw অনির্ধারিত, আগের recenter-ই থাকুক।
            return
        }
        // Ry(yaw) forward-কে (-sin yaw, ., -cos yaw) করে, তাই yaw = atan2(-fx, -fz)।
        val yaw = atan2(-fx, -fz)
        // Inverse yaw quaternion: Ry(-yaw)।
        val half = -yaw * 0.5f
        rx = 0f
        ry = sin(half)
        rz = 0f
        rw = cos(half)
    }

    /**
     * Lock ধরে ডাকতে হবে। চূড়ান্ত yaw/pitch/roll (radian) [euler]-এ লেখে:
     * recenter inverse প্রয়োগ, Euler (YXZ) extraction, sensitivity, seated soft
     * pitch limit, তারপর touch offset যোগ।
     */
    private fun computeEulerLocked() {
        var yaw = 0f
        var pitch = 0f
        var roll = 0f
        if (hasOrientation) {
            // qCorrected = qRecenterInverse * qHead
            val cx = rw * qx + rx * qw + ry * qz - rz * qy
            val cy = rw * qy - rx * qz + ry * qw + rz * qx
            val cz = rw * qz + rx * qy - ry * qx + rz * qw
            val cw = rw * qw - rx * qx - ry * qy - rz * qz
            // Forward / up vector (quaternion rotation matrix-এর column থেকে)।
            val fx = -2f * (cx * cz + cw * cy)
            val fy = -2f * (cy * cz - cw * cx)
            val fz = -(1f - 2f * (cx * cx + cy * cy))
            val ux = 2f * (cx * cy - cw * cz)
            val uy = 1f - 2f * (cx * cx + cz * cz)
            val uz = 2f * (cy * cz + cw * cx)
            yaw = atan2(-fx, -fz)
            pitch = asin(fy.coerceIn(-1f, 1f))
            // Roll: YX প্রয়োগের পর প্রত্যাশিত up-এর সাপেক্ষে আসল up-এর ঘূর্ণন।
            val sp = sin(pitch); val cp = cos(pitch)
            val u0x = sp * sin(yaw)
            val u0y = cp
            val u0z = sp * cos(yaw)
            // cross(u0, u)
            val crx = u0y * uz - u0z * uy
            val cry = u0z * ux - u0x * uz
            val crz = u0x * uy - u0y * ux
            val crossDotForward = crx * fx + cry * fy + crz * fz
            val dotUp = u0x * ux + u0y * uy + u0z * uz
            roll = atan2(-crossDotForward, dotUp)
        }

        val sens = sensitivity.coerceIn(0.1f, 3f)
        yaw *= sens
        pitch *= sens

        // Seated mode: 60°-এর পর pitch নরমভাবে কমে (soft limit), সর্বোচ্চ 85°।
        if (seatedMode) {
            val a = abs(pitch)
            if (a > SEATED_SOFT_RAD) {
                val softened = SEATED_SOFT_RAD + (a - SEATED_SOFT_RAD) * 0.25f
                pitch = (if (pitch < 0f) -softened else softened)
                    .coerceIn(-SEATED_MAX_RAD, SEATED_MAX_RAD)
            }
        }

        yaw += touchYaw
        pitch = (pitch + touchPitch).coerceIn(-MAX_PITCH_RAD, MAX_PITCH_RAD)

        euler[0] = yaw
        euler[1] = pitch
        euler[2] = roll
    }

    private companion object {
        const val PI_F = 3.1415927f
        const val TWO_PI_F = 6.2831855f
        /** Drag sensitivity: ~0.2° প্রতি pixel। */
        const val TOUCH_RAD_PER_PX = 0.0035f
        const val SMOOTH_TAU_SEC = 0.03f
        const val SEATED_SOFT_RAD = 1.0472f   // 60°
        const val SEATED_MAX_RAD = 1.4835f    // 85°
        const val MAX_PITCH_RAD = 1.5533f     // 89°
    }
}
