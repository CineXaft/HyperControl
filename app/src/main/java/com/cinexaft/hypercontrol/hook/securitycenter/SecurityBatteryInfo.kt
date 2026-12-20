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
import io.github.libxposed.api.XposedInterface.Chain
import java.io.File
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Modifier
import java.text.SimpleDateFormat
import java.util.Date
import java.util.IdentityHashMap
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs

object SecurityBatteryInfo {
    private const val TAG = "HyperControl.SecurityCenter"
    private const val MORE_BATTERY_INFO = 27
    private const val CATEGORY = "preference_key_category_battery_info"
    private const val UPDATE_ROWS = 1
    private const val UPDATE_HEALTH = 2
    private const val UNKNOWN = "--"

    private enum class Item(val key: String) {
        TEMPERATURE("reference_current_temp"),
        CYCLES("reference_cycle_count"),
        MANUFACTURED("reference_production_date"),
        FIRST_USE("reference_first_use_date"),
        DESIGN_CAPACITY("reference_battery_design_capacity"),
        FULL_CAPACITY("reference_battery_full_capacity"),
        HEALTH("reference_battery_health"),
        // The spelling is part of the host's preference key.
        CHARGE_TIME("reference_toady_charge_time")
    }

    private val items = Item.values()
    private val byKey = items.associateBy { it.key }
    private val pages = IdentityHashMap<Handler, Page>()
    private lateinit var host: Host

    /** All lookups here use the host loader. Neither ROM shares our preference classes. */
    private class Host(loader: ClassLoader) {
        val fragment = loader.loadClass("com.miui.powercenter.nightcharge.ChargeProtectFragment")
        private val preference = loader.loadClass("androidx.preference.Preference")
        val group = loader.loadClass("androidx.preference.PreferenceGroup")
        val text = loader.loadClass("miuix.preference.TextPreference")
        val preferenceFields = ArrayList<Field>()
        val handler: Field

        init {
            var handlerField: Field? = null
            for (field in fragment.declaredFields) {
                if (Modifier.isStatic(field.modifiers)) continue
                val type = field.type
                if (preference.isAssignableFrom(type)) {
                    field.isAccessible = true
                    preferenceFields.add(field)
                } else if (type != Handler::class.java && Handler::class.java.isAssignableFrom(type)) {
                    check(handlerField == null) { "Ambiguous battery page handler" }
                    handlerField = field
                }
            }
            handler = checkNotNull(handlerField) { "Missing battery page handler" }
            handler.isAccessible = true
        }

        val key = preference.getMethod("getKey")
        val parent = preference.getMethod("getParent")
        val context = preference.getMethod("getContext")
        val isVisible = preference.getMethod("isVisible")
        val setVisible = preference.getMethod("setVisible", Boolean::class.javaPrimitiveType)
        val getText = text.getMethod("getText")
        val provider = text.getMethod("getTextProvider")
        val setText = text.getMethod("setText", String::class.java)
        val find = group.getMethod("findPreference", CharSequence::class.java)
        val add = group.getMethod("addPreference", preference)
        val remove = group.getMethod("removePreference", preference)

        private val constructor = text.getConstructor(Context::class.java)
        private val setTitle = preference.getMethod("setTitle", CharSequence::class.java)
        private val setKey = preference.getMethod("setKey", String::class.java)
        private val setClickable = text.getMethod("setClickable", Boolean::class.javaPrimitiveType)
        private val setOrder = preference.getMethod("setOrder", Int::class.javaPrimitiveType)

        fun capacityRow(context: Context, item: Item, chinese: Boolean): Row {
            val design = item == Item.DESIGN_CAPACITY
            val title = if (design) {
                if (chinese) "设计容量" else "Design capacity"
            } else {
                if (chinese) "满充容量" else "Full-charge capacity"
            }
            val row = constructor.newInstance(context)
            setKey.invoke(row, item.key)
            setClickable.invoke(row, false)
            setOrder.invoke(row, if (design) Int.MAX_VALUE - 2 else Int.MAX_VALUE - 1)
            setTitle.invoke(row, title)
            return Row(row, created = true)
        }
    }

    @JvmStatic
    @Synchronized
    fun install(loader: ClassLoader) {
        if (::host.isInitialized) return
        val api = Host(loader)
        val create = api.fragment.getDeclaredMethod("onCreatePreferences", Bundle::class.java, String::class.java)
        val destroy = api.fragment.getDeclaredMethod("onDestroy")
        val message = api.handler.type.getDeclaredMethod("handleMessage", Message::class.java)
        host = api
        // No page can be registered until both cleanup and native updates are hooked.
        if (!Hooks.install(destroy, ::onDestroy)) return
        if (!Hooks.install(message, ::onMessage)) return
        if (!Hooks.install(create, ::onCreate)) return
        State.on(MORE_BATTERY_INFO) {
            val enabled = State.enb(MORE_BATTERY_INFO)
            for (page in pages.values.toList()) {
                safely {
                    if (enabled) page.enable() else page.restore()
                }
            }
        }
    }

    private fun onCreate(chain: Chain): Any? {
        val fragment = chain.thisObject ?: return chain.proceed()
        discard(fragment, rebuilding = true)
        val result = chain.proceed()
        safely {
            val page = discoverPage(fragment) ?: return@safely
            val previous = pages.put(page.handler, page)
            if (previous != null) previous.generation++
            if (State.enb(MORE_BATTERY_INFO)) page.enable()
        }
        return result
    }

    private fun discoverPage(fragment: Any): Page? {
        val handler = host.handler.get(fragment) as? Handler ?: return null
        var category: Any? = null
        val rows = arrayOfNulls<Row>(items.size)
        for (field in host.preferenceFields) {
            val preference = field.get(fragment) ?: continue
            if (host.group.isInstance(preference)) {
                if (host.key.invoke(preference) == CATEGORY) category = preference
            } else if (host.text.isInstance(preference)) {
                val key = host.key.invoke(preference) as? String ?: continue
                val item = byKey[key] ?: continue
                if (rows[item.ordinal] != null) return null
                rows[item.ordinal] = Row(preference)
            }
        }
        val group = category ?: return null
        if (host.parent.invoke(group) == null) return null
        if (rows[Item.TEMPERATURE.ordinal] == null || rows[Item.CYCLES.ordinal] == null) return null
        val context = host.context.invoke(group) as Context
        return Page(fragment, handler, group, rows, context)
    }

    private fun onDestroy(chain: Chain): Any? {
        try {
            return chain.proceed()
        } finally {
            discard(chain.thisObject)
        }
    }

    private fun discard(fragment: Any?, rebuilding: Boolean = false) {
        val iterator = pages.values.iterator()
        var previous: Page? = null
        while (iterator.hasNext()) {
            val page = iterator.next()
            val owner = page.fragment.get()
            if (owner == null || owner === fragment) {
                page.generation++
                iterator.remove()
                if (rebuilding && owner != null) previous = page
            }
        }
        previous?.let { safely { it.restore() } }
    }

    private fun onMessage(chain: Chain): Any? {
        val what = (chain.getArg(0) as? Message)?.what
        if (what != UPDATE_ROWS && what != UPDATE_HEALTH) return chain.proceed()
        val handler = chain.thisObject as? Handler ?: return chain.proceed()
        val page = pages[handler] ?: return chain.proceed()
        if (!page.active) return chain.proceed()

        // Give the host back the original membership before it decides which rows to remove.
        // A health-only update must leave both the other rows and their pending sample intact.
        safely {
            if (what == UPDATE_ROWS) page.restore() else page.health?.detach(page.category)
        }
        val result = chain.proceed()
        if (pages[handler] === page && State.enb(MORE_BATTERY_INFO)) {
            safely {
                if (what == UPDATE_ROWS) page.enable()
                else if (page.active) page.health?.attach(page.category, Item.HEALTH)
            }
        }
        return result
    }

    /** Only the UI thread reads or mutates preferences. Workers can check the generation. */
    private class Page(
        owner: Any,
        val handler: Handler,
        val category: Any,
        val rows: Array<Row?>,
        private val context: Context
    ) {
        val fragment = WeakReference(owner)
        val health get() = rows[Item.HEALTH.ordinal]
        @Volatile var generation = 0
        var active = false
            private set

        fun enable() {
            if (active) return
            active = true
            val locale = Locale.getDefault()
            for (item in items) {
                safely {
                    val capacity = item == Item.DESIGN_CAPACITY || item == Item.FULL_CAPACITY
                    val row = if (capacity) capacityRow(item, locale.language == "zh") else rows[item.ordinal]
                    if (row == null || !row.attach(category, item, capacity)) return@safely
                    if (item != Item.HEALTH && item != Item.CHARGE_TIME) row.capture()
                }
            }
            val application = context.applicationContext ?: context
            Sampler.request(WeakReference(this), ++generation, application, locale)
        }

        private fun capacityRow(item: Item, chinese: Boolean): Row? {
            val existing = host.find.invoke(category, item.key)
            val previous = rows[item.ordinal]
            if (existing != null) {
                if (!host.text.isInstance(existing)) return null
                if (previous?.preference === existing) return previous
                return Row(existing).also { rows[item.ordinal] = it }
            }
            return previous ?: host.capacityRow(context, item, chinese).also { rows[item.ordinal] = it }
        }

        fun restore() {
            if (!active) return
            generation++
            active = false
            for (row in rows) {
                if (row == null) continue
                row.restore()
                safely { row.detach(category) }
            }
        }

        fun render(values: Array<String?>) {
            for (index in values.indices) {
                safely { rows[index]?.render(category, values[index]) }
            }
        }
    }

    private class Row(val preference: Any, private val created: Boolean = false) {
        private var attachedByModule = false
        private var editable = false
        private var originalText: String? = null
        private var originalVisibility = false
        private var writtenText: String? = null
        private var changedVisibility = false

        fun attach(category: Any, item: Item, checkedKey: Boolean = false): Boolean {
            val parent = host.parent.invoke(preference)
            if (parent != null) return parent === category
            if (!checkedKey && host.find.invoke(category, item.key) != null) return false
            host.add.invoke(category, preference)
            attachedByModule = host.parent.invoke(preference) === category
            return attachedByModule
        }

        fun detach(category: Any) {
            if (!attachedByModule) return
            if (host.parent.invoke(preference) === category) host.remove.invoke(category, preference)
            attachedByModule = false
        }

        fun capture() {
            if (host.provider.invoke(preference) != null) return
            val value = host.getText.invoke(preference)
            if (value != null && value !is String) return
            originalVisibility = host.isVisible.invoke(preference) == true
            editable = true
        }

        fun render(category: Any, value: String?) {
            if (!editable || host.parent.invoke(preference) !== category) return
            if (host.provider.invoke(preference) != null) return
            val visible = value != null
            if (visible != originalVisibility && host.isVisible.invoke(preference) == originalVisibility) {
                host.setVisible.invoke(preference, visible)
                changedVisibility = true
            }
            if (value == null || host.provider.invoke(preference) != null) return
            val nativeText = host.getText.invoke(preference)
            if (nativeText != null && nativeText !is String) return
            if (value == nativeText) return
            originalText = nativeText as String?
            host.setText.invoke(preference, value)
            writtenText = value
        }

        fun restore() {
            if (!editable) return
            editable = false
            // A native asynchronous update owns its new value even if the module wrote first.
            if (!created && writtenText != null) safely {
                if (host.provider.invoke(preference) == null && host.getText.invoke(preference) == writtenText) {
                    host.setText.invoke(preference, originalText)
                }
            }
            if (!created && changedVisibility) safely {
                if (host.isVisible.invoke(preference) != originalVisibility) {
                    host.setVisible.invoke(preference, originalVisibility)
                }
            }
            writtenText = null
            originalText = null
            changedVisibility = false
        }
    }

    private object Sampler {
        private val main = Handler(Looper.getMainLooper())
        private val worker = Executors.newSingleThreadExecutor { task ->
            Thread(task, "HC-Battery").apply {
                isDaemon = true
                priority = Thread.MIN_PRIORITY
            }
        }
        private val batteryChanged = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        private val supplyDirectories = arrayOf("/sys/class/power_supply/battery", "/sys/class/power_supply/bms")

        fun request(target: WeakReference<Page>, generation: Int, context: Context, locale: Locale) {
            worker.execute {
                if (target.get()?.generation != generation || !State.enb(MORE_BATTERY_INFO)) return@execute
                safely {
                    val values = sample(context, locale)
                    main.post {
                        val page = target.get() ?: return@post
                        if (page.generation == generation && page.active && State.enb(MORE_BATTERY_INFO)) {
                            page.render(values)
                        }
                    }
                }
            }
        }

        private fun sample(context: Context, locale: Locale): Array<String?> {
            val values = arrayOfNulls<String>(Item.HEALTH.ordinal)
            values[Item.TEMPERATURE.ordinal] = temperature(context, locale) ?: UNKNOWN
            values[Item.CYCLES.ordinal] = cycles(context, locale.language == "zh") ?: UNKNOWN
            val dates = BatteryDates(context, locale)
            values[Item.MANUFACTURED.ordinal] = dates.format(first("manufacturing_date") ?: first("production_date"), 7)
            values[Item.FIRST_USE.ordinal] = dates.format(first("first_usage_date"), 8)
            values[Item.DESIGN_CAPACITY.ordinal] = capacity("charge_full_design")
            values[Item.FULL_CAPACITY.ordinal] = capacity("charge_full")
            return values
        }

        private fun temperature(context: Context, locale: Locale): String? {
            val tenths = runCatching {
                context.registerReceiver(null, batteryChanged)
                    ?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            }.getOrNull()?.takeUnless { it == Int.MIN_VALUE }
            val degrees = if (tenths != null) {
                tenths / 10.0
            } else {
                val raw = first("temp")?.toDoubleOrNull() ?: return null
                if (abs(raw) >= 10_000) raw / 1000 else raw / 10
            }
            return String.format(locale, "%.1f °C", degrees)
        }

        private class ChargeApi(loader: ClassLoader) {
            private val type = loader.loadClass("miui.util.IMiCharge")
            private val instance = type.getMethod("getInstance")
            private val cycles = type.getMethod("getBatteryCycleCount")

            fun read(): Int? = cycles.invoke(instance.invoke(null))?.toString()?.toIntOrNull()
        }

        private var chargeApi: ChargeApi? = null

        private fun cycles(context: Context, chinese: Boolean): String? {
            val count = first("cycle_count")?.toIntOrNull()?.takeIf { it >= 0 } ?: runCatching {
                val api = chargeApi ?: ChargeApi(context.classLoader).also { chargeApi = it }
                api.read()
            }.getOrNull()?.takeIf { it >= 0 } ?: return null
            return if (chinese) "$count 次" else "$count cycles"
        }

        private fun capacity(name: String): String {
            val raw = first(name)?.toLongOrNull()?.takeIf { it > 0 } ?: return UNKNOWN
            val milliampHours = if (raw > 100_000) raw / 1000 else raw
            return "$milliampHours mAh"
        }

        private class BatteryDates(private val context: Context, private val locale: Locale) {
            private val inputDate by lazy(LazyThreadSafetyMode.NONE) {
                SimpleDateFormat("yyyyMMdd", Locale.US).apply { isLenient = false }
            }
            private val manager by lazy(LazyThreadSafetyMode.NONE) { context.getSystemService(BatteryManager::class.java) }
            private val output by lazy(LazyThreadSafetyMode.NONE) {
                SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "yMMM"), locale)
            }

            fun format(raw: String?, property: Int): String? {
                val digits = raw?.trim()
                val parsed = if (digits != null && digits.length == 8 && digits.all(Char::isDigit)
                    && digits != "00000000" && digits != "99999999") {
                    runCatching { inputDate.parse(digits) }.getOrNull()
                } else null
                val date = parsed ?: runCatching { manager?.getLongProperty(property) }.getOrNull()
                    ?.takeIf { it in 1L..253402300799L }?.let { Date(it * 1000) } ?: return null
                return output.format(date)
            }
        }

        private fun first(name: String): String? {
            for (directory in supplyDirectories) {
                try {
                    val value = File(directory, name).bufferedReader().use { it.readLine() }
                    if (value != null) return value
                } catch (_: Exception) {
                    // Paths and read access differ between the two power supply drivers.
                }
            }
            return null
        }
    }

    private inline fun safely(block: () -> Unit) {
        try {
            block()
        } catch (error: Throwable) {
            Log.w(TAG, "Battery page update failed", error)
        }
    }
}
