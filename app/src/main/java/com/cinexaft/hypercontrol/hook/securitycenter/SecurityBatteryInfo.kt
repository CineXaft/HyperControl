package com.cinexaft.hypercontrol.hook.securitycenter

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Bundle
import android.os.Handler
import android.os.Message
import android.text.format.DateFormat
import android.util.Log
import com.cinexaft.hypercontrol.base.Entry.Hooks
import com.cinexaft.hypercontrol.base.Entry.State
import java.io.File
import java.lang.ref.WeakReference
import java.lang.reflect.Modifier
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Battery protection page: keeps the native info rows, fills their values and adds capacity rows. */
object SecurityBatteryInfo {
    private const val TAG = "HyperControl.SecurityCenter"
    private const val FEATURE = 18
    private const val FRAGMENT = "com.miui.powercenter.nightcharge.ChargeProtectFragment"
    private const val CATEGORY = "preference_key_category_battery_info"
    private const val DESIGN = "reference_battery_design_capacity"
    private const val FULL = "reference_battery_full_capacity"
    private const val TEMP = "reference_current_temp"
    private const val CYCLE = "reference_cycle_count"
    private const val MADE = "reference_production_date"
    private const val FIRST = "reference_first_use_date"
    private const val EMPTY = "--"
    private val KEEP = setOf("reference_battery_health", TEMP, "reference_toady_charge_time", CYCLE, MADE, FIRST, DESIGN, FULL)
    private const val POWER = "/sys/class/power_supply/"
    private var last: WeakReference<Any>? = null

    @JvmStatic
    fun install(loader: ClassLoader) {
        val pref = loader.loadClass("androidx.preference.Preference")
        val group = loader.loadClass("androidx.preference.PreferenceGroup")
        val fragment = loader.loadClass(FRAGMENT)
        // The native page removes some rows for unsupported layouts; keep them while the switch is on.
        Hooks.install(group.getDeclaredMethod("removePreference", pref)) { chain ->
            val key = chain.getArg(0)?.let { call(it, "getKey") as? String }
            if (State.enabled(FEATURE) && key != null && key in KEEP) false else chain.proceed()
        }
        Hooks.install(fragment.getDeclaredMethod("onCreatePreferences", Bundle::class.java, String::class.java)) { chain ->
            val result = chain.proceed()
            chain.thisObject?.let { last = WeakReference(it); refresh(it) }
            result
        }
        // The refresh handler is the one Handler-typed field of the fragment; anything else is rejected.
        val handleMessage = fragment.declaredFields.filter { !Modifier.isStatic(it.modifiers) }.map { it.type }
            .filter { it != Handler::class.java && Handler::class.java.isAssignableFrom(it) }.distinct()
            .mapNotNull { runCatching { it.getDeclaredMethod("handleMessage", Message::class.java) }.getOrNull() }
            .singleOrNull()
        if (handleMessage == null) Log.w(TAG, "battery refresh handler not found")
        else Hooks.install(handleMessage) { chain ->
            val result = chain.proceed()
            if ((chain.getArg(0) as? Message)?.what == 1) last?.get()?.let { refresh(it) }
            result
        }
    }

    private fun refresh(fragment: Any) {
        if (!State.enabled(FEATURE)) return
        try {
            val context = call(fragment, "getContext") as? Context ?: return
            val category = find(fragment, CATEGORY) ?: return
            val zh = Locale.getDefault().language == "zh"
            ensure(fragment, category, context, DESIGN, if (zh) "设计容量" else "Design capacity")
            ensure(fragment, category, context, FULL, if (zh) "满充容量" else "Full-charge capacity")
            set(find(fragment, MADE), date(context, 7, "manufacturing_date", "production_date"), true)
            set(find(fragment, FIRST), date(context, 8, "first_usage_date", null), true)
            set(find(fragment, TEMP), temperature(context) ?: EMPTY, false)
            set(find(fragment, CYCLE), cycles(context, zh) ?: EMPTY, false)
            set(find(fragment, DESIGN), capacity("charge_full_design"), false)
            set(find(fragment, FULL), capacity("charge_full"), false)
        } catch (error: Throwable) {
            Log.w(TAG, "battery info refresh failed", error)
        }
    }

    private fun ensure(fragment: Any, category: Any, context: Context, key: String, title: String) {
        if (find(fragment, key) != null) return
        val type = fragment.javaClass.classLoader?.loadClass("miuix.preference.TextPreference") ?: return
        val row = type.getDeclaredConstructor(Context::class.java).apply { isAccessible = true }.newInstance(context)
        var order = 0
        val count = call(category, "getPreferenceCount") as? Int ?: 0
        for (i in 0 until count) order = maxOf(order, call(call(category, "getPreference", i) ?: continue, "getOrder") as? Int ?: 0)
        call(row, "setKey", key); call(row, "setTitle", title as CharSequence)
        call(row, "setClickable", false); call(row, "setOrder", order + 1)
        call(category, "addPreference", row)
    }

    private fun set(pref: Any?, text: String?, hideEmpty: Boolean) {
        if (pref == null) return
        call(pref, "setVisible", !hideEmpty || !text.isNullOrBlank())
        if (text != null) call(pref, "setText", text)
    }

    private fun find(fragment: Any, key: String): Any? = call(fragment, "findPreference", key)

    private fun temperature(context: Context): String? {
        val tenths = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?.getIntExtra("temperature", Int.MIN_VALUE)?.takeIf { it != Int.MIN_VALUE && it != 0 }
        val celsius = tenths?.let { it / 10.0 } ?: first("battery/temp", "bms/temp")?.toDoubleOrNull()?.let { if (Math.abs(it) >= 10000) it / 1000 else it / 10 }
        return celsius?.let { String.format(Locale.getDefault(), "%.1f °C", it) }
    }

    private fun cycles(context: Context, zh: Boolean): String? {
        val count = first("battery/cycle_count", "bms/cycle_count")?.toIntOrNull()?.takeIf { it >= 0 } ?: runCatching {
            val type = Class.forName("miui.util.IMiCharge", false, context.classLoader)
            type.getMethod("getBatteryCycleCount").invoke(type.getMethod("getInstance").invoke(null))?.toString()?.toIntOrNull()
        }.getOrNull()?.takeIf { it >= 0 } ?: return null
        return if (zh) "$count 次" else "$count cycles"
    }

    private fun capacity(name: String): String {
        val raw = first("battery/$name", "bms/$name")?.toLongOrNull()?.takeIf { it > 0 } ?: return EMPTY
        return "${if (raw > 100_000) raw / 1000 else raw} mAh"
    }

    private fun date(context: Context, property: Int, vararg files: String?): String? {
        val seconds = runCatching { context.getSystemService(BatteryManager::class.java).getLongProperty(property) }.getOrDefault(0L)
        val candidates = listOf(first(*files.filterNotNull().flatMap { listOf("battery/$it", "bms/$it") }.toTypedArray()),
            if (seconds > 0) SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(seconds * 1000L)) else null)
        for (value in candidates) {
            val text = value?.trim() ?: continue
            if (text.length != 8 || !text.all(Char::isDigit) || text == "00000000" || text == "99999999") continue
            val parsed = runCatching { SimpleDateFormat("yyyyMMdd", Locale.US).apply { isLenient = false }.parse(text) }.getOrNull() ?: continue
            return SimpleDateFormat(DateFormat.getBestDateTimePattern(Locale.getDefault(), "yMMM"), Locale.getDefault()).format(parsed)
        }
        return null
    }

    private fun first(vararg paths: String): String? = paths.asSequence().mapNotNull { path ->
        runCatching { File(POWER + path).takeIf { it.exists() }?.bufferedReader()?.use { it.readLine() } }.getOrNull()
    }.firstOrNull()

    private fun box(type: Class<*>): Class<*> = when (type) {
        Boolean::class.javaPrimitiveType -> Boolean::class.javaObjectType
        Int::class.javaPrimitiveType -> Int::class.javaObjectType
        else -> type
    }

    private fun call(target: Any, name: String, vararg args: Any?): Any? {
        var type: Class<*>? = target.javaClass
        while (type != null) {
            val method = type.declaredMethods.firstOrNull { m ->
                m.name == name && m.parameterCount == args.size && m.parameterTypes.indices.all { box(m.parameterTypes[it]).isInstance(args[it]) }
            }
            if (method != null) { method.isAccessible = true; return method.invoke(target, *args) }
            type = type.superclass
        }
        return null
    }
}
