package io.nekohasekai.sagernet.alink

import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.Choreographer
import android.view.Surface
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import kotlin.math.abs

internal enum class LiquidQuality(val frames: Int, val particles: Int) {
    AUTO(30, 45), ULTRA(60, 160), BALANCED(30, 54), ECO(12, 0);

    companion object {
        fun choose(preferred: LiquidQuality, saver: Boolean, hot: Boolean, lowRam: Boolean): LiquidQuality = when {
            saver || hot -> ECO
            preferred != AUTO -> preferred
            lowRam -> ECO
            else -> BALANCED
        }
    }
}

internal class LiquidSettings(context: Context) {
    private val prefs = context.getSharedPreferences("alink_appearance", Context.MODE_PRIVATE)
    var quality: LiquidQuality
        get() = LiquidQuality.entries.firstOrNull { it.name == prefs.getString("quality", null) } ?: LiquidQuality.AUTO
        set(value) { prefs.edit().putString("quality", value.name).apply() }
    var ornaments: Boolean
        get() = prefs.getBoolean("ornaments", true)
        set(value) { prefs.edit().putBoolean("ornaments", value).apply() }
    var reduceMotion: Boolean
        get() = prefs.getBoolean("reduceMotion", false)
        set(value) { prefs.edit().putBoolean("reduceMotion", value).apply() }
    var tilt: Boolean
        get() = prefs.getBoolean("tilt", true)
        set(value) { prefs.edit().putBoolean("tilt", value).apply() }
}

internal class LiquidFrame {
    var x = 0f
    var y = 0f
    var time = 0f
    var quality = LiquidQuality.BALANCED
    var animated = false
}

/** One clock and one sensor for the visible UI. The VPN service has no dependency on either. */
internal class SpatialMotionController(
    private val context: Context,
    private val settings: LiquidSettings,
    private val rotation: () -> Int,
    private val draw: (LiquidFrame) -> Unit,
) : Choreographer.FrameCallback, SensorEventListener {
    private val manager = context.getSystemService(SensorManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    private val lowRam = context.getSystemService(android.app.ActivityManager::class.java)?.isLowRamDevice == true
    private val choreographer = Choreographer.getInstance()
    private val sensor = manager?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
        ?: manager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        ?: manager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val matrix = FloatArray(9)
    private val frame = LiquidFrame()
    private var visible = false
    private var scheduled = false
    private var listening = false
    private var last = 0L
    private var lastVsync = 0L
    private var slowFrames = 0
    private var adaptiveEco = false
    private var goodFrames = 0
    private var zeroX = 0f
    private var zeroY = 0f
    private var calibrated = false
    private var targetX = 0f
    private var targetY = 0f
    private var vx = 0f
    private var vy = 0f

    private val powerChanges = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refresh()
    }
    private val scaleChanges = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = refresh()
    }
    private val thermal = if (Build.VERSION.SDK_INT >= 29) thermalListener() else null

    @RequiresApi(29)
    private fun thermalListener() = PowerManager.OnThermalStatusChangedListener { refresh() }

    fun start() {
        if (visible) return
        visible = true
        calibrated = false
        slowFrames = 0
        adaptiveEco = false
        goodFrames = 0
        ContextCompat.registerReceiver(context, powerChanges, IntentFilter().apply {
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        context.contentResolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, scaleChanges)
        if (Build.VERSION.SDK_INT >= 29 && thermal != null) power?.addThermalStatusListener(context.mainExecutor, thermal)
        refresh()
    }

    fun stop() {
        if (!visible) return
        visible = false
        context.unregisterReceiver(powerChanges)
        context.contentResolver.unregisterContentObserver(scaleChanges)
        if (Build.VERSION.SDK_INT >= 29 && thermal != null) power?.removeThermalStatusListener(thermal)
        refresh()
    }

    fun refresh() {
        val saver = power?.isPowerSaveMode == true
        val hot = Build.VERSION.SDK_INT >= 29 && (power?.currentThermalStatus ?: 0) >= PowerManager.THERMAL_STATUS_SEVERE
        frame.quality = LiquidQuality.choose(settings.quality, saver, hot, lowRam || adaptiveEco)
        val enabled = visible && power?.isInteractive != false && ValueAnimator.areAnimatorsEnabled()
        frame.animated = enabled && settings.ornaments
        val useSensor = enabled && settings.tilt && frame.quality != LiquidQuality.ECO && sensor != null
        if (useSensor && !listening) {
            calibrated = false
            listening = manager?.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME) == true
        } else if (!useSensor && listening) {
            manager?.unregisterListener(this)
            listening = false
        }
        if (!listening) {
            targetX = 0f; targetY = 0f
            frame.x = 0f; frame.y = 0f
            vx = 0f; vy = 0f
        }
        if (!frame.animated && !listening) {
            choreographer.removeFrameCallback(this)
            scheduled = false
            last = 0L
            lastVsync = 0L
        } else if (!scheduled) {
            scheduled = true
            choreographer.postFrameCallback(this)
        }
        draw(frame)
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (lastVsync != 0L && frame.animated && settings.quality == LiquidQuality.AUTO) {
            val lagged = frameTimeNanos - lastVsync > 43_000_000L
            if (adaptiveEco) {
                goodFrames = if (lagged) 0 else goodFrames + 1
                if (goodFrames >= 180) {
                    adaptiveEco = false
                    goodFrames = 0
                    slowFrames = 0
                    refresh()
                }
            } else if (frame.quality == LiquidQuality.BALANCED) {
                slowFrames = (slowFrames + if (lagged) 1 else -1).coerceIn(0, 10)
                if (slowFrames == 10) {
                    adaptiveEco = true
                    refresh()
                }
            }
        }
        lastVsync = frameTimeNanos
        val period = 1_000_000_000L / frame.quality.frames
        val delta = frameTimeNanos - last
        if (last == 0L || delta + 1_000_000 >= period) {
            val seconds = if (last == 0L) 0f else (delta / 1_000_000_000f).coerceAtMost(.12f)
            last = frameTimeNanos
            if (frame.animated) frame.time += seconds
            vx = (vx + (targetX - frame.x) * .145f) * .72f
            vy = (vy + (targetY - frame.y) * .145f) * .72f
            val x = (frame.x + vx).coerceIn(-1f, 1f)
            val y = (frame.y + vy).coerceIn(-1f, 1f)
            if (frame.animated || abs(x - frame.x) + abs(y - frame.y) > .001f) {
                frame.x = x; frame.y = y
                draw(frame)
            }
        }
        if (scheduled) choreographer.postFrameCallback(this)
    }

    override fun onSensorChanged(event: SensorEvent) {
        val a: Float
        val b: Float
        if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) {
            a = event.values[0] / SensorManager.GRAVITY_EARTH
            b = event.values[1] / SensorManager.GRAVITY_EARTH
        } else {
            SensorManager.getRotationMatrixFromVector(matrix, event.values)
            a = matrix[6]; b = matrix[7]
        }
        val display = rotation()
        val x = when (display) { Surface.ROTATION_90 -> b; Surface.ROTATION_180 -> -a; Surface.ROTATION_270 -> -b; else -> a }
        val y = when (display) { Surface.ROTATION_90 -> -a; Surface.ROTATION_180 -> -b; Surface.ROTATION_270 -> a; else -> b }
        if (!calibrated) { zeroX = x; zeroY = y; calibrated = true }
        targetX += (((x - zeroX) * 3f).coerceIn(-1f, 1f) - targetX) * .22f
        targetY += (((y - zeroY) * 3f).coerceIn(-1f, 1f) - targetY) * .22f
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
