package dev.airdesk.vr

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager

/** Monitors battery temperature and thermal status with hysteresis. */
class ThermalGuard(private val context: Context, private val onChange: (Level) -> Unit) {
    enum class Level { COOL, WARM, HOT, CRITICAL }

    private val power = context.getSystemService(PowerManager::class.java)
    private var status = 0

    @Volatile var batteryTemp = 0f; private set
    @Volatile var batteryPercent = -1; private set
    var level = Level.COOL; private set

    private var thermalListener: Any? = null
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent) = readBattery(i)
    }

    fun start() {
        if (Build.VERSION.SDK_INT >= 29) {
            val l = PowerManager.OnThermalStatusChangedListener { s -> status = s; evaluate() }
            thermalListener = l
            power.addThermalStatusListener(context.mainExecutor, l)
        }
        context.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let(::readBattery)
    }

    fun stop() {
        if (Build.VERSION.SDK_INT >= 29) {
            (thermalListener as? PowerManager.OnThermalStatusChangedListener)?.let {
                power.removeThermalStatusListener(it)
            }
            thermalListener = null
        }
        runCatching { context.unregisterReceiver(receiver) }
    }

    private fun readBattery(i: Intent) {
        batteryTemp = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f
        batteryPercent = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        evaluate()
    }

    private fun evaluate() {
        val next = classify(status, batteryTemp, level)
        if (next != level) {
            level = next
            onChange(next)
        }
    }

    companion object {
        fun classify(status: Int, temp: Float, current: Level): Level {
            fun over(limit: Float, l: Level) = temp >= if (current >= l) limit - 1.5f else limit
            return when {
                status >= 4 /* THERMAL_STATUS_CRITICAL */ || over(47f, Level.CRITICAL) -> Level.CRITICAL
                status >= 3 /* THERMAL_STATUS_SEVERE */ || over(43f, Level.HOT) -> Level.HOT
                status >= 2 /* THERMAL_STATUS_MODERATE */ || over(39f, Level.WARM) -> Level.WARM
                else -> Level.COOL
            }
        }
    }
}
