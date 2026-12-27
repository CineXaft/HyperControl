package com.cinexaft.hypercontrol.ui

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.widget.TextView
import androidx.preference.PreferenceViewHolder
import com.android.settingslib.miuisettings.preference.ValuePreference
import com.cinexaft.hypercontrol.R
import java.io.File

/** Native MIUIX battery telemetry list backed by shared async sampling. */
internal class BatteryPage(page: Page) {
    private val context = page.context.applicationContext
    private val locale = page.context.resources.configuration.locales[0]
    private var visit = 0
    private val rows: Map<Int, ValuePreference>

    init {
        val metrics = page.group(null)
        rows = listOf(
            R.string.hc_battery_health,
            R.string.hc_battery_temperature,
            R.string.hc_battery_cycles,
            R.string.hc_battery_design,
            R.string.hc_battery_full,
        ).associateWith { id ->
            object : ValuePreference(page.context) {
                override fun onBindViewHolder(holder: PreferenceViewHolder) {
                    val label = holder.findViewById(android.R.id.title) as? TextView
                    val primary = label?.textColors
                    super.onBindViewHolder(holder)
                    if (primary != null) label.setTextColor(primary)
                }
            }.apply {
                title = page.text(id)
                setValue("--")
                setShowRightArrow(false)
                isSelectable = false
                isPersistent = false
                setIconSpaceReserved(false)
            }.also { metrics.add(it) }
        }
    }

    fun pause() { visit++ }

    fun refresh() {
        val current = ++visit
        UiExecutor.runAsync {
            val values = runCatching { sample() }.onFailure {
                android.util.Log.w("HyperControl", "Cannot read battery information", it)
            }.getOrDefault(emptyMap())
            UiExecutor.runUi {
                if (current == visit) {
                    rows.forEach { (id, row) -> row.setValue(values[id] ?: "--") }
                }
            }
        }
    }

    private fun sample(): Map<Int, String?> {
        val intent = runCatching { context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }.getOrNull()
        fun extra(key: String) = intent?.getIntExtra(key, Int.MIN_VALUE)?.takeUnless { it == Int.MIN_VALUE }
        val charge = runCatching { context.classLoader.loadClass("miui.util.IMiCharge").getMethod("getInstance").invoke(null) }.getOrNull()
        fun mi(name: String) = runCatching { charge?.javaClass?.getMethod(name)?.invoke(charge)?.toString()?.trim()?.toLongOrNull() }.getOrNull()
        val health = runCatching {
            context.getSystemService(BatteryManager::class.java)?.getLongProperty(10) // BATTERY_PROPERTY_STATE_OF_HEALTH
        }.getOrNull()?.takeIf { it in 1..100 } ?: mi("getBatterySoh")?.takeIf { it in 1..100 }
        val temp = extra(BatteryManager.EXTRA_TEMPERATURE)?.div(10.0)
            ?: node("temp")?.let { it / (if (it >= 10000 || it <= -10000) 1000.0 else 10.0) }
        val cycles = node("cycle_count")?.takeIf { it >= 0 } ?: mi("getBatteryCycleCount")?.takeIf { it >= 0 }
            ?: extra(BatteryManager.EXTRA_CYCLE_COUNT)?.takeIf { it >= 0 }
        val design = capacity(node("charge_full_design")) ?: runCatching {
            val profile = context.classLoader.loadClass("com.android.internal.os.PowerProfile")
            val instance = profile.getConstructor(Context::class.java).newInstance(context)
            capacity((profile.getMethod("getBatteryCapacity").invoke(instance) as Number).toLong())
        }.getOrNull()
        return mapOf(
            R.string.hc_battery_health to health?.let { "$it%" },
            R.string.hc_battery_temperature to temp?.let { String.format(locale, "%.1f °C", it) },
            R.string.hc_battery_cycles to cycles?.toString(),
            R.string.hc_battery_design to design,
            R.string.hc_battery_full to (capacity(node("charge_full")) ?: capacity(mi("getBatteryChargeFull"))),
        )
    }

    private fun node(name: String) = listOf("battery", "bms").firstNotNullOfOrNull { supply ->
        runCatching { File("/sys/class/power_supply/$supply/$name").readText().trim().toLongOrNull() }.getOrNull()
    }

    private fun capacity(raw: Long?): String? {
        if (raw == null || raw <= 0) return null
        return "${if (raw > 100_000) raw / 1000 else raw} mAh"
    }
}
