package com.cinexaft.hypercontrol.hook.securitycenter

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.text.format.DateFormat
import android.util.Log
import com.cinexaft.hypercontrol.base.Entry.Hooks
import com.cinexaft.hypercontrol.base.Entry.State
import java.io.File
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Battery protection page: keeps the native info rows, fills their values and adds capacity rows. */
object SecurityBatteryInfo {
    private const val TAG = "HyperControl.SecurityCenter"
    private const val FEATURE = 27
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
    private val main = Handler(Looper.getMainLooper())
    private val work = Executors.newSingleThreadExecutor { task ->
        Thread(task, "HC-Battery").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
    }
    private val pages = mutableListOf<Page>()
    private val creating = ThreadLocal<Page>()
    private val mutating = ThreadLocal<Boolean>()
    private var attempted = false
    @Volatile private var installed = false
    private var lastEnabled = false

    // The fragment itself is never retained by the process-wide listener. Removed native preferences
    // must stay alive to support OFF -> ON; release them explicitly in the native onDestroy hook.
    private class Page(fragment: Any) {
        val fragment = WeakReference(fragment)
        val rows = linkedMapOf<String, Row>()
        val generation = AtomicInteger()
        var enhanced = false
        var destroyed = false
    }

    private class Row(val preference: Any, val parent: Any?, val injected: Boolean = false) {
        var removedByHost = false
        var text: Any? = null
        var visible = true
    }

    @JvmStatic
    @Synchronized
    fun install(loader: ClassLoader) {
        if (attempted) return
        attempted = true
        val pref = loader.loadClass("androidx.preference.Preference")
        val group = loader.loadClass("androidx.preference.PreferenceGroup")
        val fragment = loader.loadClass(FRAGMENT)
        val createPreferences = fragment.getDeclaredMethod("onCreatePreferences", Bundle::class.java, String::class.java)
        val removePreference = group.getDeclaredMethod("removePreference", pref)
        val destroy = method(fragment, "onDestroy", 0) ?: return
        // No preserved rows or listener without a proven cleanup lifecycle.
        if (!Hooks.install(destroy) { chain ->
                val owner = chain.thisObject
                try { chain.proceed() }
                finally {
                    onMain {
                        snapshotPages().filter { it.fragment.get() === owner }.forEach { forget(it) }
                    }
                }
            }) return
        if (!Hooks.install(createPreferences) createHook@ { chain ->
                if (!installed) return@createHook chain.proceed()
                val owner = chain.thisObject ?: return@createHook chain.proceed()
                val page = Page(owner)
                synchronized(pages) {
                    pages.filter { it.fragment.get() === owner }.toList().forEach { forget(it) }
                    pages.add(page)
                }
                val previous = creating.get()
                creating.set(page)
                val result = try { chain.proceed() }
                catch (error: Throwable) { forget(page); throw error }
                finally { if (previous == null) creating.remove() else creating.set(previous) }
                safely {
                    capture(page)
                    if (State.enabled(FEATURE)) enhance(page)
                }
                result
            }) return
        // Record removals in both modes: toggling ON can restore rows already removed by native code,
        // while toggling OFF replays exactly the native removals rather than leaving extra rows visible.
        if (!Hooks.install(removePreference) removeHook@ { chain ->
                val parent = chain.thisObject
                val preference = chain.getArg(0)
                val key = preference?.let { call(it, "getKey") as? String }
                if (mutating.get() == true || parent == null || preference == null ||
                    key == null || (key !in KEEP && key != CATEGORY)) return@removeHook chain.proceed()
                val page = creating.get() ?: snapshotPages().singleOrNull { candidate ->
                    candidate.rows.values.any { it.preference === preference || it.preference === parent }
                }
                if (page == null) return@removeHook chain.proceed()
                safely {
                    val row = page.rows.getOrPut(key) { Row(preference, parent).also { remember(it) } }
                    if (!row.injected) row.removedByHost = true
                }
                if (State.enabled(FEATURE)) false else chain.proceed()
            }) return
        installed = true
        Log.i(TAG, "battery live restore revision 2 installed")
        lastEnabled = State.enabled(FEATURE)
        State.addListener {
            val enabled = State.enabled(FEATURE)
            if (enabled != lastEnabled) {
                lastEnabled = enabled
                snapshotPages().forEach { page ->
                    safely { if (enabled) enhance(page) else restore(page, removePreserved = true) }
                }
            }
        }
        // Associate a refresh message with its actual fragment, not a global "last opened" page.
        val handlerFields = fragment.declaredFields.filter {
            !Modifier.isStatic(it.modifiers) && it.type != Handler::class.java && Handler::class.java.isAssignableFrom(it.type)
        }
        val handleMessage = handlerFields.mapNotNull {
            runCatching { it.type.getDeclaredMethod("handleMessage", Message::class.java) }.getOrNull()
        }.distinct().singleOrNull()
        if (handleMessage == null) Log.w(TAG, "battery refresh handler not found")
        else Hooks.install(handleMessage) { chain ->
            val targets = if ((chain.getArg(0) as? Message)?.what == 1) snapshotPages().filter { page ->
                val owner = page.fragment.get()
                owner != null && handlerFields.any { field ->
                    runCatching { field.isAccessible = true; field.get(owner) === chain.thisObject }.getOrDefault(false)
                }
            } else emptyList()
            // Let native code update native values, never snapshot our own text as the OFF baseline.
            targets.forEach { page -> safely { restore(page, removePreserved = false) } }
            val result = chain.proceed()
            targets.forEach { page -> safely { capture(page); if (State.enabled(FEATURE)) enhance(page) } }
            result
        }
    }

    private fun snapshotPages(): List<Page> = synchronized(pages) {
        pages.removeAll { it.destroyed || it.fragment.get() == null }
        pages.toList()
    }

    private fun forget(page: Page) {
        page.destroyed = true
        page.generation.incrementAndGet()
        page.rows.clear()
        synchronized(pages) { pages.remove(page) }
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post { block() }
    }

    private inline fun safely(block: () -> Unit) {
        try { block() } catch (error: Throwable) { Log.w(TAG, "battery live update failed", error) }
    }

    private fun capture(page: Page) {
        val owner = page.fragment.get() ?: return
        val category = find(owner, CATEGORY) ?: page.rows[CATEGORY]?.preference
        if (category != null) {
            page.rows.getOrPut(CATEGORY) { Row(category, call(category, "getParent")) }
            for (key in KEEP) {
                val preference = find(owner, key) ?: continue
                page.rows.getOrPut(key) { Row(preference, category) }
            }
        }
        page.rows.values.filterNot { it.injected }.forEach { remember(it) }
    }

    private fun remember(row: Row) {
        row.text = call(row.preference, "getText")
        row.visible = call(row.preference, "isVisible") as? Boolean ?: true
    }

    private fun restore(page: Page, removePreserved: Boolean) {
        page.generation.incrementAndGet() // invalidate background samples even on an ON -> OFF -> ON burst
        if (!page.enhanced) return
        val previous = mutating.get()
        mutating.set(true)
        try {
            // Child rows before their category. Native text/visibility is restored even on detached rows.
            page.rows.entries.sortedBy { it.key == CATEGORY }.forEach { (key, row) -> safely {
                // Health/status rows may receive native asynchronous text after initial capture.
                // Only restore fields that enhance() actually overrides; do not erase native updates.
                if (!row.injected && key in setOf(TEMP, CYCLE, MADE, FIRST, DESIGN, FULL)) {
                    call(row.preference, "setText", row.text)
                    call(row.preference, "setVisible", row.visible)
                }
                if (row.injected || (removePreserved && row.removedByHost))
                    row.parent?.let { call(it, "removePreference", row.preference) }
            } }
            page.enhanced = false
        } finally { if (previous == null) mutating.remove() else mutating.set(previous) }
    }

    private fun enhance(page: Page) {
        if (page.destroyed || !State.enabled(FEATURE)) return
        val owner = page.fragment.get() ?: return
        val context = call(owner, "getContext") as? Context ?: return
        val category = find(owner, CATEGORY) ?: page.rows[CATEGORY]?.preference ?: return
        // An enabled page may originally have been built while OFF. Restore native removed rows first.
        page.rows[CATEGORY]?.takeIf { it.removedByHost }?.let { row ->
            row.parent?.let { call(it, "addPreference", row.preference) }
        }
        page.rows.values.filter { it.removedByHost || it.injected }.forEach { row ->
            row.parent?.let { call(it, "addPreference", row.preference) }
        }
        val zh = Locale.getDefault().language == "zh"
        // Mark first so a failed partial enhancement can still be rolled back by the OFF listener.
        page.enhanced = true
        ensure(page, owner, category, context, DESIGN, if (zh) "设计容量" else "Design capacity")
        ensure(page, owner, category, context, FULL, if (zh) "满充容量" else "Full-charge capacity")
        val version = page.generation.incrementAndGet()
        val app = context.applicationContext ?: context
        work.execute {
            if (page.destroyed || page.generation.get() != version || !State.enabled(FEATURE)) return@execute
            try {
                val values = mapOf(
                    MADE to date(app, 7, "manufacturing_date", "production_date"),
                    FIRST to date(app, 8, "first_usage_date", null),
                    TEMP to (temperature(app) ?: EMPTY), CYCLE to (cycles(app, zh) ?: EMPTY),
                    DESIGN to capacity("charge_full_design"), FULL to capacity("charge_full"),
                )
                main.post {
                    if (!page.destroyed && page.generation.get() == version && State.enabled(FEATURE)) safely {
                        values.forEach { (key, value) -> set(page.rows[key]?.preference, value, key == MADE || key == FIRST) }
                    }
                }
            } catch (error: Throwable) { Log.w(TAG, "battery info sampling failed", error) }
        }
    }

    private fun ensure(page: Page, fragment: Any, category: Any, context: Context, key: String, title: String) {
        if (find(fragment, key) != null) return
        // Reattach our existing row instead of creating duplicates on quick toggles.
        page.rows[key]?.let { call(category, "addPreference", it.preference); return }
        val type = fragment.javaClass.classLoader?.loadClass("miuix.preference.TextPreference") ?: return
        val row = type.getDeclaredConstructor(Context::class.java).apply { isAccessible = true }.newInstance(context)
        var order = 0
        val count = call(category, "getPreferenceCount") as? Int ?: 0
        for (i in 0 until count) order = maxOf(order, call(call(category, "getPreference", i) ?: continue, "getOrder") as? Int ?: 0)
        call(row, "setKey", key); call(row, "setTitle", title as CharSequence)
        call(row, "setClickable", false); call(row, "setOrder", order + 1)
        page.rows[key] = Row(row, category, injected = true)
        call(category, "addPreference", row)
    }

    private fun set(pref: Any?, text: String?, hideEmpty: Boolean) {
        if (pref == null) return
        call(pref, "setVisible", !hideEmpty || !text.isNullOrBlank())
        if (text != null) call(pref, "setText", text)
    }

    private fun find(fragment: Any, key: String): Any? = call(fragment, "findPreference", key)

    private fun method(owner: Class<*>, name: String, count: Int): Method? {
        var type: Class<*>? = owner
        while (type != null) {
            type.declaredMethods.singleOrNull { it.name == name && it.parameterCount == count }?.let { return it }
            type = type.superclass
        }
        return null
    }

    private fun temperature(context: Context): String? {
        val tenths = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?.getIntExtra("temperature", Int.MIN_VALUE)?.takeIf { it != Int.MIN_VALUE }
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
            val method = type.declaredMethods.singleOrNull { m ->
                !m.isBridge && !m.isSynthetic && m.name == name && m.parameterCount == args.size && m.parameterTypes.indices.all {
                    if (args[it] == null) !m.parameterTypes[it].isPrimitive
                    else box(m.parameterTypes[it]).isInstance(args[it])
                }
            }
            if (method != null) { method.isAccessible = true; return method.invoke(target, *args) }
            type = type.superclass
        }
        return null
    }
}
