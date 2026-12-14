package com.biskyt.mypodplayer.lab

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Process
import java.io.File

/** What one method cost: time, processor time, peak memory, battery charge and average current. */
data class Cost(val wallMs: Long, val cpuMs: Long, val peakRssMb: Long, val chargeUah: Long?, val avgCurrentMa: Long?) {
    override fun toString() =
        "${wallMs / 1000.0} s, CPU ${cpuMs / 1000.0} s, peak memory $peakRssMb MB, " +
            "battery ${chargeUah?.let { "$it µAh" } ?: "not known"}, average current ${avgCurrentMa?.let { "$it mA" } ?: "not known"}"
}

/** Measures [block]: a thread samples the memory and the battery current every 200 ms while it runs. */
class Measure(private val context: Context) {
    private val battery = context.getSystemService(BatteryManager::class.java)

    fun charging(): Boolean {
        val status = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        return (status?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
    }

    fun <T> run(block: () -> T): Pair<T, Cost> {
        var peak = rssMb()
        val currents = mutableListOf<Long>()
        val running = java.util.concurrent.atomic.AtomicBoolean(true)
        val sampler = Thread {
            while (running.get()) {
                peak = maxOf(peak, rssMb())
                battery.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW).takeIf { it != Long.MIN_VALUE && it != 0L }?.let {
                    synchronized(currents) { currents += it }
                }
                Thread.sleep(SAMPLE_MS)
            }
        }.apply { start() }
        val charge0 = charge()
        val cpu0 = Process.getElapsedCpuTime()
        val t0 = System.currentTimeMillis()
        val result = try {
            block()
        } finally {
            running.set(false)
            sampler.join()
        }
        val wall = System.currentTimeMillis() - t0
        val cpu = Process.getElapsedCpuTime() - cpu0
        val charge1 = charge()
        val used = if (charge0 != null && charge1 != null) charge0 - charge1 else null
        // CURRENT_NOW is in µA on most phones; Samsung gives mA on some models. Below 20 000 it is taken as mA.
        val avg = synchronized(currents) { currents.takeIf { it.isNotEmpty() }?.average()?.toLong() }?.let {
            val a = kotlin.math.abs(it)
            if (a > MA_LIMIT) a / 1000 else a
        }
        return result to Cost(wall, cpu, peak, used, avg)
    }

    private fun charge(): Long? = battery.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER).takeIf { it > 0 }

    private fun rssMb(): Long = runCatching {
        File("/proc/self/status").readLines().first { it.startsWith("VmRSS:") }.filter { it.isDigit() }.toLong() / 1024
    }.getOrDefault(0)

    private companion object {
        const val SAMPLE_MS = 200L
        const val MA_LIMIT = 20_000
    }
}
