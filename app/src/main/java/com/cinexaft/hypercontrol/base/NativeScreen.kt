package com.cinexaft.hypercontrol.base

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ContentResolver
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.Resources
import android.database.ContentObserver
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings.Global
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.widget.ImageView
import android.widget.Toast
import androidx.preference.Preference as AndroidPreference
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceManager
import androidx.preference.PreferenceScreen
import com.android.settings.SettingsPreferenceFragment
import com.android.settingslib.miuisettings.preference.IconPreference
import com.android.settingslib.miuisettings.preference.Preference
import com.android.settingslib.miuisettings.preference.PreferenceCategory
import com.android.settingslib.miuisettings.preference.SwitchPreference
import com.cinexaft.hypercontrol.R
import com.cinexaft.hypercontrol.base.Entry.State
import com.cinexaft.hypercontrol.base.Entry.Targets
import com.cinexaft.hypercontrol.base.Entry.Targets.FRAMEWORK
import com.cinexaft.hypercontrol.base.Entry.Targets.SETTINGS
import com.cinexaft.hypercontrol.base.Entry.Targets.SYSTEM_UI
import com.cinexaft.hypercontrol.base.PageBridge.Strings
import com.cinexaft.hypercontrol.ui.AppPages
import com.cinexaft.hypercontrol.ui.DebugPage
import com.cinexaft.hypercontrol.ui.MobileTextPreference
import com.cinexaft.hypercontrol.ui.ShortcutPages
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import miuix.appcompat.app.ActionBar
import miuix.appcompat.app.ActionBarTransitionListener
import miuix.appcompat.app.AlertDialog
import miuix.appcompat.app.AppCompatActivity
import miuix.appcompat.internal.util.FloatingEffectHelper
import miuix.core.util.MiuixUIUtils
import miuix.preference.DropDownPreference

class NativeScreen : SettingsPreferenceFragment() {
    private var target: String? = null
    private lateinit var page: Page
    private var debugPage: DebugPage? = null
    private var restartButton: RestartButton? = null

    override fun getMetricsCategory() = 0

    override fun onCreatePreferences(savedState: Bundle?, rootKey: String?) {
        val args = arguments
        target = PageBridge.target(args)
        page = Pages.build(preferenceManager, target, args?.getString(TITLE_KEY))
        preferenceScreen = page.screen
    }

    override fun onStart() {
        super.onStart()
        page.startObserving()
        activity?.title = page.screen.title
    }

    override fun onResume() {
        super.onResume()
        val destination = target ?: return
        if (destination == Pages.DEBUG) {
            val controller = debugPage ?: DebugPage(page.screen).also { debugPage = it }
            controller.resume()
            return
        }
        if (!Targets.canRun(destination) || !page.restartable) return
        val host = activity as? AppCompatActivity ?: return
        val bar = host.getAppCompatActionBar() ?: return
        if (restartButton?.bar === bar) return
        restartButton?.detach()
        restartButton = RestartButton(bar, host, destination, page)
    }

    override fun onPause() {
        debugPage?.pause()
        super.onPause()
    }

    override fun onStop() {
        page.stopObserving()
        super.onStop()
    }

    override fun onDestroyView() {
        // A resumed fragment always pauses before its view is destroyed.
        debugPage = null
        restartButton?.detach()
        restartButton = null
        super.onDestroyView()
    }

    override fun onPreferenceTreeClick(screen: PreferenceScreen, preference: AndroidPreference): Boolean {
        val intent = preference.intent ?: return super.onPreferenceTreeClick(screen, preference)
        try {
            startActivity(intent)
        } catch (error: RuntimeException) {
            if (error !is ActivityNotFoundException && error !is SecurityException) throw error
            Log.w(TAG, "Shortcut unavailable", error)
            context?.let { Toast.makeText(it, page.text(R.string.hc_unavailable), Toast.LENGTH_LONG).show() }
        }
        return true
    }

    /** The preference hierarchy survives view recreation. Index its live rows once as they are added. */
    class Page internal constructor(internal val screen: PreferenceScreen) {
        @JvmField val context: Context = screen.context
        internal val resources = Strings.resources(context)
        private var currentGroup: PreferenceGroup = screen
        private var observer: PageObserver? = null

        fun text(id: Int): String = Strings.get(resources, id)

        fun group(title: CharSequence?) = apply {
            val category = PreferenceCategory(context)
            if (title != null) category.title = title
            screen.addPreference(category)
            currentGroup = category
        }

        internal var restartable = true

        fun group(titleRes: Int) = group(text(titleRes))

        fun feature(id: Int, titleRes: Int, summaryRes: Int) = option(State.key(id), titleRes, summaryRes)

        fun option(setting: String, titleRes: Int, summaryRes: Int) =
            add(Toggle(this, setting, titleRes, summaryRes))

        fun choice(id: Int, titleRes: Int, offRes: Int, onRes: Int) =
            add(Choice(this, State.key(id), titleRes, offRes, onRes))

        fun add(preference: AndroidPreference) = apply {
            currentGroup.addPreference(preference)
            val key = when (preference) {
                is Toggle -> preference.settingKey
                is Choice -> preference.settingKey
                is MobileTextPreference -> preference.settingKey
                else -> return@apply
            }
            val index = observer ?: PageObserver(context.contentResolver).also { observer = it }
            index.add(key, preference)
        }

        internal fun startObserving() { observer?.start() }
        internal fun stopObserving() { observer?.stop() }

        // Keep the original builder API for existing callers, including DebugPage.
        fun grp(title: CharSequence?) = group(title)
        fun grp(tr: Int) = group(tr)
        fun fx(id: Int, tr: Int, sr: Int) = feature(id, tr, sr)
        fun opt(cfg: String, tr: Int, sr: Int) = option(cfg, tr, sr)
    }

    private class PageObserver(private val resolver: ContentResolver) : ContentObserver(mainHandler) {
        private val rows = LinkedHashMap<String, AndroidPreference>()
        private var registered = false

        fun add(key: String, preference: AndroidPreference) {
            rows[key] = preference
        }

        fun start() {
            if (registered) return
            try {
                // One registration per visible page. Single-setting pages can filter in the provider.
                if (rows.size == 1) {
                    resolver.registerContentObserver(Global.getUriFor(rows.keys.first()), false, this)
                } else {
                    resolver.registerContentObserver(Global.CONTENT_URI, true, this)
                }
                registered = true
            } catch (error: Throwable) {
                Log.w(TAG, "Cannot observe page settings", error)
            }
            // Register before taking the first snapshot, even when returning to an existing view.
            refreshAll()
        }

        fun stop() {
            if (!registered) return
            registered = false
            try {
                resolver.unregisterContentObserver(this)
            } catch (error: Throwable) {
                Log.w(TAG, "Cannot unregister page observer", error)
            }
        }

        override fun onChange(selfChange: Boolean) {
            if (registered) refreshAll()
        }

        override fun onChange(selfChange: Boolean, uri: Uri?) {
            if (!registered) return
            val key = uri?.pathSegments?.getOrNull(1)
            if (key == null) refreshAll() else rows[key]?.let { refresh(it) }
        }

        private fun refreshAll() {
            for (row in rows.values) refresh(row)
        }

        private fun refresh(row: AndroidPreference) {
            when (row) {
                is Toggle -> row.refresh()
                is Choice -> row.refresh()
                is MobileTextPreference -> row.refresh()
            }
        }
    }

    private class Choice(page: Page, setting: String, titleRes: Int, offRes: Int, onRes: Int) :
        DropDownPreference(page.context) {
        val settingKey = State.cfg(setting)
        private val resolver = page.context.contentResolver

        init {
            key = setting
            isPersistent = false
            title = page.text(titleRes)
            setEntries(arrayOf(page.text(offRes), page.text(onRes)))
            setEntryValues(arrayOf("0", "1"))
            refresh()
            setOnPreferenceChangeListener { _, selected ->
                val saved = try {
                    (selected == "0" || selected == "1") && Global.putString(resolver, settingKey, selected as String)
                } catch (error: RuntimeException) {
                    Log.w(TAG, "Cannot save $settingKey", error)
                    false
                }
                if (!saved) Toast.makeText(context, page.text(R.string.hc_savefailed), Toast.LENGTH_LONG).show()
                saved
            }
        }

        fun refresh() {
            try {
                val selected = if (Global.getInt(resolver, settingKey, 0) == 1) "1" else "0"
                if (value != selected) value = selected
                isEnabled = true
            } catch (error: RuntimeException) {
                Log.w(TAG, "Cannot read $settingKey", error)
                isEnabled = false
            }
        }
    }

    private class Toggle(page: Page, setting: String, titleRes: Int, summaryRes: Int) :
        SwitchPreference(page.context), AndroidPreference.OnPreferenceChangeListener {
        val settingKey = State.cfg(setting)
        private val resolver = page.context.contentResolver
        private val moduleResources = page.resources
        private val description = page.text(summaryRes)
        private var readFailed = false

        init {
            key = setting
            isPersistent = false
            title = page.text(titleRes)
            summary = description
            setOnPreferenceChangeListener(this)
        }

        fun refresh() {
            try {
                val checked = Global.getInt(resolver, settingKey, 0) == 1
                if (isChecked != checked) isChecked = checked
                if (readFailed) {
                    summary = description
                    isEnabled = true
                    readFailed = false
                }
            } catch (error: Throwable) {
                Log.w(TAG, "Cannot read $settingKey", error)
                if (!readFailed) {
                    readFailed = true
                    isEnabled = false
                    summary = Strings.get(moduleResources, R.string.hc_read_failed)
                }
            }
        }

        override fun onPreferenceChange(preference: AndroidPreference, value: Any?): Boolean {
            try {
                if (value is Boolean && Global.putInt(resolver, settingKey, if (value) 1 else 0)) return true
            } catch (error: Throwable) {
                Log.w(TAG, "Cannot save $settingKey", error)
            }
            Toast.makeText(context, Strings.get(moduleResources, R.string.hc_savefailed), Toast.LENGTH_LONG).show()
            return false
        }
    }

    object Pages {
        private const val OTHER = "hc.other"
        const val EXTENDED = "hc.power_menu_settings"
        const val ADS = "hc.ad_service_settings"
        const val DEBUG = "hc.debug_settings"

        internal fun create(mgr: PreferenceManager, target: String?, ht: String?): PreferenceScreen =
            build(mgr, target, ht).screen

        internal fun build(manager: PreferenceManager, target: String?, homeTitle: String?): Page {
            val screen = manager.createPreferenceScreen(manager.context)
            val page = Page(screen)
            screen.title = if (target == null) {
                homeTitle ?: Strings.appLabel(page.context, Strings.MODULE)
            } else {
                title(page, target)
            }
            when (target) {
                null -> home(page)
                FRAMEWORK -> AppPages.core(page)
                SETTINGS -> AppPages.settings(page)
                SYSTEM_UI -> if (Targets.canRun(SYSTEM_UI)) AppPages.systemUi(page)
                Targets.POWER -> AppPages.power(page)
                Targets.HTML -> AppPages.html(page)
                Targets.DOWNLOADS -> AppPages.downloads(page)
                Targets.SECURITY -> AppPages.security(page)
                Targets.XMS -> AppPages.xms(page)
                Targets.WECHAT -> AppPages.wechat(page)
                Targets.MISHARE -> AppPages.miShare(page)
                OTHER -> AppPages.other(page)
                EXTENDED -> ShortcutPages.extended(page)
                ADS -> ShortcutPages.ads(page)
                DEBUG -> DebugPage.create(page)
                else -> page.add(Preference(page.context).apply { title = page.text(R.string.hc_unavailable) })
            }
            return page
        }

        private fun title(page: Page, target: String, app: ApplicationInfo? = null): String = when (target) {
            FRAMEWORK -> page.text(R.string.hc_framework)
            OTHER -> page.text(R.string.hc_other)
            EXTENDED -> page.text(R.string.hc_extended)
            ADS -> page.text(R.string.hc_ads)
            DEBUG -> page.text(R.string.hc_debug)
            else -> app?.loadLabel(page.context.packageManager)?.toString() ?: Strings.appLabel(page.context, target)
        }

        private fun home(page: Page) {
            page.group(null)
            val resources = page.context.resources
            val layout = resources.getIdentifier("miuix_preference_settings_main_layout", "layout", SETTINGS)
            val size = hostDimension(resources, "header_icon_size", 28)
            for (target in Targets.APPS) link(page, target, layout, size)
            link(page, OTHER, layout, size)
        }

        internal fun link(page: Page, target: String, layout: Int = -1, px: Int = 0) {
            val context = page.context
            if (target == SYSTEM_UI && !Targets.canRun(target)) return
            val app = try {
                if (layout < 0 || target == OTHER) null else context.packageManager.getApplicationInfo(target, 0)
            } catch (_: PackageManager.NameNotFoundException) {
                return
            } catch (error: SecurityException) {
                Log.w(TAG, "Cannot access $target", error)
                return
            }
            val row = if (layout < 0) {
                Preference(context).apply { setIconSpaceReserved(false) }
            } else {
                IconPreference(context, true).apply {
                    if (layout != 0) layoutResource = layout
                    try {
                        icon = homeIcon(context, app, px)
                    } catch (error: Exception) {
                        Log.w(TAG, "Cannot load icon for $target", error)
                    }
                }
            }
            val label = title(page, target, app)
            row.title = label
            row.fragment = SettingsHook.SCREEN
            row.extras.putString(PageBridge.TARGET_KEY, target)
            row.extras.putString(TITLE_KEY, label)
            page.add(row)
        }

        private fun homeIcon(context: Context, app: ApplicationInfo?, size: Int): Drawable? {
            val packages = context.packageManager
            val drawable = if (app != null) {
                packages.getApplicationIcon(app)
            } else {
                val resources = context.resources
                var id = resources.getIdentifier("ic_other_advanced_settings", "drawable", SETTINGS)
                if (id == 0) id = resources.getIdentifier("ic_more_applications_settings", "drawable", SETTINGS)
                if (id == 0) packages.defaultActivityIcon else context.getDrawable(id)
            } ?: return null

            // The host centers icons without clipping. Bound launcher drawables without rasterizing them.
            if (drawable.intrinsicWidth == size && drawable.intrinsicHeight == size) return drawable
            return LayerDrawable(arrayOf(drawable)).apply {
                setLayerSize(0, size, size)
                setLayerGravity(0, Gravity.CENTER)
            }
        }
    }

    private class RestartButton(
        val bar: ActionBar,
        host: AppCompatActivity,
        target: String,
        page: Page
    ) : ActionBarTransitionListener {
        private val button = ImageView(host)

        init {
            val action = when (target) {
                FRAMEWORK -> R.string.hc_reboot
                SYSTEM_UI -> R.string.hc_restart
                else -> R.string.hc_stop
            }
            val label = page.text(action)
            val resources = host.resources
            val refreshAttr = resources.getIdentifier("actionBarRefreshIcon", "attr", SETTINGS)
            val icon = TypedValue()
            if (refreshAttr != 0 && host.theme.resolveAttribute(refreshAttr, icon, true) && icon.resourceId != 0) {
                button.setImageDrawable(host.getDrawable(icon.resourceId))
            } else {
                button.setImageResource(android.R.drawable.ic_popup_sync)
            }
            val size = hostDimension(resources, "miuix_theme_title_button_width", 40)
            button.scaleType = ImageView.ScaleType.CENTER_INSIDE
            button.minimumWidth = size
            button.minimumHeight = size
            button.contentDescription = if (target == FRAMEWORK) label else "$label ${page.screen.title}"
            button.isClickable = true
            button.isFocusable = true
            button.setOnClickListener { Restart.request(host, target) }
            bar.setEndView(button)
            bar.addActionBarTransitionListener(this)
        }

        override fun onActionBarMove(from: Float, to: Float) = Unit
        override fun onActionBarResizing(state: Int, progress: Float, height: Int) = Unit
        override fun onExpandStateChanged(state: Int) = Unit

        override fun onOverlayMaskStateChanged(overlayMask: Boolean) {
            FloatingEffectHelper.updateViewFloatingState(button, !overlayMask, MiuixUIUtils.isLightTheme(button.context), true)
        }

        fun detach() {
            bar.removeActionBarTransitionListener(this)
            bar.setEndView(null)
        }
    }

    private object Restart {
        private val provider = Uri.parse("content://com.cinexaft.hypercontrol.restart")
        private val busy = AtomicBoolean(false)
        private val queue = Executors.newSingleThreadExecutor { Thread(it, "HyperControlRestart") }

        fun request(activity: Activity, target: String) {
            if (activity.isFinishing || activity.isDestroyed || !Targets.canRun(target)) return
            val context = activity.applicationContext
            if (!busy.compareAndSet(false, true)) {
                notify(context, Strings.get(context, R.string.hc_busy))
                return
            }
            if (target != FRAMEWORK) {
                enqueue(context, target)
                return
            }

            var submitted = false
            try {
                val resources = Strings.resources(activity)
                AlertDialog.Builder(activity)
                    .setTitle(Strings.get(resources, R.string.hc_rebootquestion))
                    .setMessage(Strings.get(resources, R.string.hc_confirmsystem))
                    .setPositiveButton(Strings.get(resources, R.string.hc_reboot)) { _, _ ->
                        submitted = true
                        enqueue(context, target)
                    }
                    .setNegativeButton(Strings.get(resources, R.string.hc_cancel), null)
                    .setOnDismissListener { if (!submitted) busy.set(false) }
                    .show()
            } catch (error: RuntimeException) {
                busy.set(false)
                Log.e(TAG, "Cannot show reboot confirmation", error)
                notify(context, Strings.get(context, R.string.hc_unavailable))
            }
        }

        private fun enqueue(context: Context, target: String) {
            try {
                queue.execute {
                    try {
                        val result = context.contentResolver.call(provider, RestartProvider.METHOD, target, null)
                        notify(context, result?.getString("message") ?: Strings.get(context, R.string.hc_call_failed))
                    } catch (error: RuntimeException) {
                        Log.e(TAG, "Restart provider call failed", error)
                        notify(context, Strings.get(context, R.string.hc_call_failed))
                    } finally {
                        busy.set(false)
                    }
                }
            } catch (error: RuntimeException) {
                busy.set(false)
                Log.e(TAG, "Cannot submit restart request", error)
                notify(context, Strings.get(context, R.string.hc_call_failed))
            }
        }

        private fun notify(context: Context, text: String) {
            mainHandler.post { Toast.makeText(context, text, Toast.LENGTH_LONG).show() }
        }
    }

    companion object {
        const val TITLE_KEY = "title"
        private const val TAG = "HyperControl"
        private val mainHandler = Handler(Looper.getMainLooper())

        private fun hostDimension(resources: Resources, name: String, fallbackDp: Int): Int {
            val id = resources.getIdentifier(name, "dimen", SETTINGS)
            if (id != 0) {
                try {
                    val size = resources.getDimensionPixelSize(id)
                    if (size > 0) return size
                } catch (_: Resources.NotFoundException) {
                    // Some Settings variants define the identifier without a matching configuration.
                }
            }
            return (fallbackDp * resources.displayMetrics.density + 0.5f).toInt()
        }
    }
}
