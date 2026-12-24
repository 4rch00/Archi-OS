package com.nuvio.app.music

import android.app.ActivityManager
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.PowerManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/** The artwork that follows a tilt of the phone, and who gets it without asking. */
internal object MusicTilt {
    /**
     * Whether the effect is on for a listener who never chose: a phone (not a tablet, which usually rests flat or in a
     * dock) that has a motion sensor and is not a low-memory device.
     */
    fun capableByDefault(context: Context): Boolean {
        val sensors = context.getSystemService(SensorManager::class.java) ?: return false
        val hasSensor = sensors.getDefaultSensor(Sensor.TYPE_GRAVITY) != null ||
            sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null
        val phone = context.resources.configuration.smallestScreenWidthDp < 600
        val lowRam = context.getSystemService(ActivityManager::class.java)?.isLowRamDevice == true
        return hasSensor && phone && !lowRam
    }

    /** Battery saver is on: the effect rests, since it keeps the sensor awake. */
    fun powerSaving(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true

    /** The sensor reading of one axis (in g) at which the effect reaches its full movement. */
    const val FULL_TILT = 0.24f

    /** How a raw reading (in g) becomes -1..1 against how the phone has been held lately. */
    fun relative(fast: Float, slow: Float): Float = ((fast - slow) / FULL_TILT).coerceIn(-1f, 1f)
}

/**
 * How far the phone is tilted left-right (x) and forward-back (y), each from -1 to 1, measured against how it has been
 * held for the last second or two, so holding it at a new angle settles back to the middle. It is (0, 0) while [enabled]
 * is false. The sensor is read only while the screen is on show, and let go as soon as it is not.
 */
@Composable
internal fun rememberTilt(enabled: Boolean): State<Offset> {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val tilt = remember { mutableStateOf(Offset.Zero) }
    DisposableEffect(enabled, owner) {
        tilt.value = Offset.Zero
        val manager = context.getSystemService(SensorManager::class.java)
        val sensor = manager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: manager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (!enabled || manager == null || sensor == null) return@DisposableEffect onDispose { }
        var fastX = 0f
        var fastY = 0f
        var slowX = 0f
        var slowY = 0f
        var primed = false
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val x = (event.values[0] / SensorManager.GRAVITY_EARTH).coerceIn(-1f, 1f)
                val y = (event.values[2] / SensorManager.GRAVITY_EARTH).coerceIn(-1f, 1f)
                if (!primed) {
                    fastX = x; fastY = y; slowX = x; slowY = y
                    primed = true
                }
                fastX += (x - fastX) * 0.18f
                fastY += (y - fastY) * 0.18f
                slowX += (x - slowX) * 0.006f
                slowY += (y - slowY) * 0.006f
                tilt.value = Offset(MusicTilt.relative(fastX, slowX), MusicTilt.relative(fastY, slowY))
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
                Lifecycle.Event.ON_STOP -> {
                    manager.unregisterListener(listener)
                    primed = false
                    tilt.value = Offset.Zero
                }
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            manager.unregisterListener(listener)
        }
    }
    return tilt
}
