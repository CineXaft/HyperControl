package com.cinexaft.hypercontrol.ui

import android.content.Context
import android.content.res.Resources
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings.Global
import android.util.Log
import androidx.preference.Preference as AndroidPreference
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceScreen
import com.android.settingslib.miuisettings.preference.PreferenceCategory
import com.cinexaft.hypercontrol.R
import com.cinexaft.hypercontrol.base.ModuleStrings
import com.cinexaft.hypercontrol.base.Entry.State
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Shared timed-out daemon executor for parasitic Settings UI background I/O. */
internal object UiExecutor {
    val main = Handler(Looper.getMainLooper())
    private val pool = ThreadPoolExecutor(
        1, 2, 15L, TimeUnit.SECONDS, LinkedBlockingQueue(),
    ) { task ->
        Thread(task, "HC-UI").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY - 1
        }
    }.apply { allowCoreThreadTimeOut(true) }

    fun runAsync(task: () -> Unit) = pool.execute(task)
    fun runUi(task: () -> Unit) {
        if (Looper.myLooper() === Looper.getMainLooper()) task() else main.post(task)
    }
}

/** A Settings page and its native preference tree. Reading and redrawing are separate concerns. */
class Page constructor(internal val screen: PreferenceScreen) {
    @JvmField val context: Context = screen.context
    internal val resources: Resources? = ModuleStrings.resources(context)
    private var group: PreferenceGroup = screen
    private var observer: PageObserver? = null
    internal var battery: BatteryPage? = null
    internal var homeRefresh: (() -> Unit)? = null
    internal val activeLabels = LinkedHashMap<String, (String?) -> Unit>()
    private var countGeneration = 0

    fun text(id: Int): String = ModuleStrings.get(resources, id)

    fun group(title: CharSequence?) = apply {
        val category = PreferenceCategory(context)
        if (title != null) category.title = title
        screen.addPreference(category)
        group = category
    }

    fun group(titleRes: Int) = group(text(titleRes))
    fun feature(id: Int, titleRes: Int, summaryRes: Int) = option(State.key(id), titleRes, summaryRes)
    fun option(setting: String, titleRes: Int, summaryRes: Int) = add(SettingToggle(this, setting, titleRes, summaryRes))
    fun choice(id: Int, titleRes: Int, offRes: Int, onRes: Int) =
        add(SettingChoice(this, State.key(id), titleRes, offRes, onRes))

    fun add(preference: AndroidPreference) = apply {
        group.addPreference(preference)
        if (preference is SettingRow) {
            val list = observer ?: PageObserver(context).also { observer = it }
            list.add(preference)
        }
    }

    internal fun refreshCounts() {
        if (activeLabels.isEmpty()) return
        val generation = ++countGeneration
        val resolver = context.contentResolver
        UiExecutor.runAsync {
            val labels = activeLabels.keys.associateWith { target ->
                try {
                    val count = PageFeatures.count(target) { Global.getString(resolver, it) }
                    if (count > 0) resources?.getString(R.string.hc_module_active_count, count) else null
                } catch (error: RuntimeException) {
                    Log.w("HyperControl", "Cannot count active settings for $target", error)
                    null
                }
            }
            UiExecutor.runUi {
                if (generation != countGeneration) return@runUi
                for ((target, render) in activeLabels) render(labels[target])
            }
        }
    }

    internal fun startObserving() { observer?.start() }
    internal fun stopObserving() {
        countGeneration++
        observer?.stop()
    }

}

/** Only rows that can be edited need to be redrawn when settings change from elsewhere. */
interface SettingRow {
    val settingKey: String
    fun applyRawValue(raw: String?)
    fun applyReadError() {}
    fun refresh()
}

/** Exact-URI observer with single-batch async initial read; zero UI-thread Binder IPC on page open. */
private class PageObserver(context: Context) : ContentObserver(UiExecutor.main) {
    private val resolver = context.contentResolver
    private val rows = LinkedHashMap<String, SettingRow>()
    private var registered = false
    private var generation = 0

    fun add(row: SettingRow) { rows[row.settingKey] = row }

    fun start() {
        if (registered) return
        if (rows.isEmpty()) return
        try {
            for (key in rows.keys) {
                resolver.registerContentObserver(Global.getUriFor(key), false, this)
            }
            registered = true
        } catch (error: RuntimeException) {
            Log.w("HyperControl", "Cannot observe page settings", error)
        }
        refreshAllAsync()
    }

    fun stop() {
        generation++
        if (!registered) return
        registered = false
        try { resolver.unregisterContentObserver(this) }
        catch (error: RuntimeException) { Log.w("HyperControl", "Cannot unregister page observer", error) }
    }

    override fun onChange(selfChange: Boolean) { if (registered) refreshAllAsync() }

    override fun onChange(selfChange: Boolean, uri: Uri?) {
        if (!registered) return
        val key = uri?.lastPathSegment
        if (key == null || key == "global") refreshAllAsync() else rows[key]?.refresh()
    }

    private fun refreshAllAsync() {
        val ticket = ++generation
        val keys = ArrayList(rows.keys)
        UiExecutor.runAsync {
            val values = HashMap<String, Any?>(keys.size * 2)
            for (key in keys) {
                values[key] = try {
                    Global.getString(resolver, key)
                } catch (error: RuntimeException) {
                    Log.w("HyperControl", "Cannot read $key", error)
                    READ_ERROR
                }
            }
            UiExecutor.runUi {
                if (!registered || ticket != generation) return@runUi
                for ((key, row) in rows) {
                    val raw = values[key]
                    if (raw === READ_ERROR) row.applyReadError()
                    else row.applyRawValue(raw as? String)
                }
            }
        }
    }

    companion object {
        private val READ_ERROR = Any()
    }
}
