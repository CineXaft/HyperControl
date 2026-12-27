package com.cinexaft.hypercontrol.ui

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.os.Bundle
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.preference.Preference as AndroidPreference
import androidx.preference.PreferenceManager
import androidx.preference.PreferenceScreen
import com.android.settings.SettingsPreferenceFragment
import com.android.settingslib.miuisettings.preference.IconPreference
import com.android.settingslib.miuisettings.preference.Preference
import com.android.settingslib.miuisettings.preference.ValuePreference
import com.cinexaft.hypercontrol.R
import com.cinexaft.hypercontrol.base.Entry.State
import com.cinexaft.hypercontrol.base.Entry.Targets
import com.cinexaft.hypercontrol.base.ModuleStrings
import com.cinexaft.hypercontrol.base.Registry
import com.cinexaft.hypercontrol.provider.RestartProvider
import miuix.appcompat.app.ActionBar
import miuix.appcompat.app.ActionBarTransitionListener
import miuix.appcompat.app.AlertDialog
import miuix.appcompat.app.AppCompatActivity
import miuix.appcompat.internal.util.FloatingEffectHelper
import miuix.core.util.MiuixUIUtils
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** Settings' adaptor. Only this class and PageBridge cross into the Settings process. */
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
        page.homeRefresh?.invoke()
        activity?.title = page.screen.title
    }

    override fun onResume() {
        super.onResume()
        page.refreshCounts()
        val destination = target ?: return
        page.battery?.let { return it.refresh() }
        if (destination == Pages.DEBUG) {
            (debugPage ?: DebugPage(page.screen).also { debugPage = it }).resume()
            return
        }
        val restartTarget = PageFeatures.restartTarget(destination) ?: return
        val host = activity as? AppCompatActivity ?: return
        val bar = host.getAppCompatActionBar() ?: return
        if (restartButton?.bar === bar) return
        restartButton?.detach()
        restartButton = RestartButton(bar, host, restartTarget, page)
    }

    override fun onPause() {
        page.battery?.pause()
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

    /** Build the native preference tree without retaining host classes across loaders. */
    object Pages {
        private const val OTHER = "hc.other"
        // Routing is owned by SystemUI. MiSound supplies the icon, not a required module scope.
        internal const val SOUND = "com.miui.misound"
        const val EXTENDED = "hc.power_menu_settings"
        const val ADS = "hc.ad_service_settings"
        const val DEBUG = "hc.debug_settings"
        const val BATTERY = "hc.battery_info"
        const val SYSTEM_UI_STATUS = "hc.systemui.status"
        const val SYSTEM_UI_CONTROL_CENTER = "hc.systemui.control_center"
        const val FRAMEWORK_GENERAL = "hc.framework.general"

        internal fun build(manager: PreferenceManager, target: String?, homeTitle: String?): Page {
            val screen = manager.createPreferenceScreen(manager.context)
            val page = Page(screen)
            screen.title = if (target == null) homeTitle ?: ModuleStrings.appLabel(page.context, ModuleStrings.MODULE)
                else title(page, target)
            when (target) {
                null -> home(page)
                OTHER -> AppPages.other(page)
                SOUND -> AppPages.sound(page)
                EXTENDED -> ShortcutPages.extended(page)
                ADS -> ShortcutPages.ads(page)
                DEBUG -> DebugPage.create(page)
                BATTERY -> page.battery = BatteryPage(page)
                SYSTEM_UI_STATUS -> AppPages.statusBar(page)
                SYSTEM_UI_CONTROL_CENTER -> AppPages.controlCenter(page)
                FRAMEWORK_GENERAL -> AppPages.frameworkGeneral(page)
                else -> when (Registry.find(target)) {
                    Registry.FRAMEWORK -> AppPages.core(page)
                    Registry.SETTINGS -> AppPages.settings(page)
                    Registry.SYSTEM_UI -> AppPages.systemUi(page)
                    Registry.POWER -> AppPages.power(page)
                    Registry.HTML -> AppPages.html(page)
                    Registry.DOWNLOADS -> AppPages.downloads(page)
                    Registry.SECURITY -> AppPages.security(page)
                    Registry.XMS -> AppPages.xms(page)
                    Registry.WECHAT -> AppPages.wechat(page)
                    Registry.MISHARE -> AppPages.miShare(page)
                    Registry.CAMERA -> page.feature(State.PALETTE, R.string.hc_camera_palette, R.string.hc_camera_palette_desc)
                    Registry.SCANNER, null -> page.add(Preference(page.context).apply { title = page.text(R.string.hc_unavailable) })
                }
            }
            return page
        }

        private fun title(page: Page, target: String, app: ApplicationInfo? = null): String = when (target) {
            Targets.FRAMEWORK -> page.text(R.string.hc_framework)
            SOUND -> page.text(R.string.hc_sound)
            OTHER -> page.text(R.string.hc_other)
            EXTENDED -> page.text(R.string.hc_extended)
            ADS -> page.text(R.string.hc_ads)
            DEBUG -> page.text(R.string.hc_debug)
            BATTERY -> page.text(R.string.hc_battery_info)
            SYSTEM_UI_STATUS -> page.text(R.string.hc_ui1)
            SYSTEM_UI_CONTROL_CENTER -> page.text(R.string.hc_control_center)
            FRAMEWORK_GENERAL -> page.text(R.string.hc_framework_general)
            else -> app?.loadLabel(page.context.packageManager)?.toString() ?: ModuleStrings.appLabel(page.context, target)
        }

        private fun home(page: Page) {
            val resources = page.context.resources
            val layout = resources.getIdentifier("miuix_preference_settings_main_layout", "layout", Targets.SETTINGS)
            val size = hostDimension(resources, "header_icon_size", 28)

            page.group(null)
            val rowsByTarget = LinkedHashMap<String, HomeCountIconPreference>(16)
            val arrowId = page.context.resources.getIdentifier("arrow_right", "id", Targets.SETTINGS)
            val targets = ArrayList<String>(16)
            for (target in Registry.PAGES) {
                targets.add(target)
                if (target == Targets.SYSTEM_UI) targets.add(SOUND)
            }
            targets.add(OTHER)

            val configKey = HomeMetaCache.configKey(page.context)
            for (target in targets) {
                val cached = HomeMetaCache.get(configKey, target)
                if (cached != null && !cached.installed && target != SOUND && target != OTHER) continue
                val label = cached?.label ?: staticTitle(page, target) ?: target
                val row = HomeCountIconPreference(page.context, arrowId).apply {
                    if (layout != 0) layoutResource = layout
                    title = label
                    if (cached?.icon != null) icon = cached.icon
                    fragment = ModuleStrings.SETTINGS_PAGE
                    extras.putString(PageBridge.TARGET_KEY, target)
                    extras.putString(TITLE_KEY, label)
                }
                rowsByTarget[target] = row
                if (target != OTHER) page.activeLabels[target] = row::setActiveLabel
                page.add(row)
            }

            val hostContext = page.context
            var refreshTicket = 0
            page.homeRefresh = {
                val ticket = ++refreshTicket
                UiExecutor.runAsync {
                    val hydrated = HashMap<String, HomeMetaCache.Entry>(targets.size * 2)
                    for (target in targets) {
                        var entry = HomeMetaCache.get(configKey, target)
                        if (entry == null) {
                            entry = loadHomeMeta(hostContext, page, target, size)
                            HomeMetaCache.put(configKey, target, entry)
                        }
                        hydrated[target] = entry
                    }
                    UiExecutor.runUi {
                        if (ticket != refreshTicket) return@runUi
                        for ((target, row) in rowsByTarget) {
                            val meta = hydrated[target]
                            if (meta != null) {
                                if (!meta.installed && target != SOUND && target != OTHER) {
                                    row.isVisible = false
                                    continue
                                }
                                row.isVisible = true
                                if (row.title != meta.label) {
                                    row.title = meta.label
                                    row.extras.putString(TITLE_KEY, meta.label)
                                }
                                if (meta.icon != null && row.icon !== meta.icon) {
                                    row.icon = meta.icon
                                }
                            }
                        }
                    }
                }
            }
        }

        private class HomeCountIconPreference(
            context: Context,
            private val arrowId: Int,
        ) : IconPreference(context, true) {
            private var activeLabel: String? = null
            private var activeView: TextView? = null

            fun setActiveLabel(label: String?) {
                activeLabel = label
                activeView?.takeIf { it.getTag(TAG_HOME_OWNER) === this }?.apply {
                    text = label
                    visibility = if (label == null) View.GONE else View.VISIBLE
                }
            }

            override fun onBindViewHolder(holder: androidx.preference.PreferenceViewHolder) {
                super.onBindViewHolder(holder)
                var countView = holder.itemView.getTag(TAG_HOME_ACTIVE) as? TextView
                if (countView == null) {
                    val arrow = if (arrowId != 0) holder.itemView.findViewById<View>(arrowId) else null
                    val parent = arrow?.parent as? ViewGroup
                    if (arrow != null && parent != null) {
                        countView = TextView(context).apply {
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                            val color = TypedValue()
                            if (context.theme.resolveAttribute(android.R.attr.textColorSecondary, color, true)) {
                                setTextColor(if (color.resourceId != 0) context.getColor(color.resourceId) else color.data)
                            }
                            fontFeatureSettings = "tnum"
                            setSingleLine(true)
                            gravity = Gravity.CENTER_VERTICAL or Gravity.END
                        }
                        val layoutParams = ViewGroup.MarginLayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply { marginStart = (8f * context.resources.displayMetrics.density + 0.5f).toInt() }
                        parent.addView(countView, parent.indexOfChild(arrow), layoutParams)
                        holder.itemView.setTag(TAG_HOME_ACTIVE, countView)
                    }
                }
                activeView = countView
                countView?.setTag(TAG_HOME_OWNER, this)
                setActiveLabel(activeLabel)
            }

            private companion object {
                const val TAG_HOME_ACTIVE = 0x48430020
                const val TAG_HOME_OWNER = 0x48430021
            }
        }

        private fun staticTitle(page: Page, target: String): String? = when (target) {
            Targets.FRAMEWORK -> page.text(R.string.hc_framework)
            SOUND -> page.text(R.string.hc_sound)
            OTHER -> page.text(R.string.hc_other)
            EXTENDED -> page.text(R.string.hc_extended)
            ADS -> page.text(R.string.hc_ads)
            DEBUG -> page.text(R.string.hc_debug)
            BATTERY -> page.text(R.string.hc_battery_info)
            else -> null
        }

        private fun loadHomeMeta(context: Context, page: Page, target: String, size: Int): HomeMetaCache.Entry {
            val app = try {
                if (target == OTHER) null else context.packageManager.getApplicationInfo(target, 0)
            } catch (_: PackageManager.NameNotFoundException) {
                if (target == SOUND) null else return HomeMetaCache.Entry(false, target, null)
            } catch (error: SecurityException) {
                Log.w(TAG, "Cannot access $target", error)
                return HomeMetaCache.Entry(false, target, null)
            }
            val label = title(page, target, app)
            val icon = try { homeIcon(context, app, size) } catch (error: Exception) {
                Log.w(TAG, "Cannot load icon for $target", error)
                null
            }
            return HomeMetaCache.Entry(true, label, icon)
        }

        internal fun link(page: Page, target: String) {
            val row = if (PageFeatures.restartTarget(target) != null) {
                ValuePreference(page.context).apply {
                    setShowRightArrow(true)
                    page.activeLabels[target] = { setValue(it.orEmpty()) }
                }
            } else {
                Preference(page.context)
            }
            row.setIconSpaceReserved(false)
            val label = title(page, target)
            row.title = label
            row.fragment = ModuleStrings.SETTINGS_PAGE
            row.extras.putString(PageBridge.TARGET_KEY, target)
            row.extras.putString(TITLE_KEY, label)
            page.add(row)
        }

        private fun homeIcon(context: Context, app: ApplicationInfo?, size: Int): Drawable? {
            val packages = context.packageManager
            val drawable = if (app != null) packages.getApplicationIcon(app) else {
                val resources = context.resources
                var id = resources.getIdentifier("ic_other_advanced_settings", "drawable", Targets.SETTINGS)
                if (id == 0) id = resources.getIdentifier("ic_more_applications_settings", "drawable", Targets.SETTINGS)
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
        private var spinAnim: ObjectAnimator? = null

        init {
            val action = when (target) {
                Targets.FRAMEWORK -> R.string.hc_reboot
                Targets.SYSTEM_UI -> R.string.hc_restart
                else -> R.string.hc_stop
            }
            val label = page.text(action)
            val resources = host.resources
            val refreshAttr = resources.getIdentifier("actionBarRefreshIcon", "attr", Targets.SETTINGS)
            val icon = TypedValue()
            if (refreshAttr != 0 && host.theme.resolveAttribute(refreshAttr, icon, true) && icon.resourceId != 0) {
                button.setImageDrawable(host.getDrawable(icon.resourceId))
            } else button.setImageResource(android.R.drawable.ic_popup_sync)
            val size = hostDimension(resources, "miuix_theme_title_button_width", 40)
            button.scaleType = ImageView.ScaleType.CENTER_INSIDE
            button.minimumWidth = size
            button.minimumHeight = size
            button.contentDescription = when (target) {
                Targets.FRAMEWORK -> label
                Targets.SYSTEM_UI -> "$label ${ModuleStrings.appLabel(host, target)}"
                else -> "$label ${page.screen.title}"
            }
            button.isClickable = true
            button.isFocusable = true
            button.setOnClickListener {
                button.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                Restart.request(host, target, ::setSpinning)
            }
            bar.setEndView(button)
            bar.addActionBarTransitionListener(this)
        }

        private fun setSpinning(spinning: Boolean) {
            UiExecutor.runUi {
                if (spinning) {
                    if (spinAnim == null) {
                        spinAnim = ObjectAnimator.ofFloat(button, View.ROTATION, 0f, 360f).apply {
                            duration = 720L
                            repeatCount = ValueAnimator.INFINITE
                            interpolator = LinearInterpolator()
                            start()
                        }
                    }
                } else {
                    spinAnim?.cancel()
                    spinAnim = null
                    button.animate().rotation(0f).setDuration(180L).start()
                }
            }
        }

        override fun onActionBarMove(from: Float, to: Float) = Unit
        override fun onActionBarResizing(state: Int, progress: Float, height: Int) = Unit
        override fun onExpandStateChanged(state: Int) = Unit
        override fun onOverlayMaskStateChanged(overlayMask: Boolean) {
            FloatingEffectHelper.updateViewFloatingState(button, !overlayMask, MiuixUIUtils.isLightTheme(button.context), true)
        }
        fun detach() {
            spinAnim?.cancel()
            spinAnim = null
            bar.removeActionBarTransitionListener(this)
            bar.setEndView(null)
        }
    }

    private object Restart {
        private val busy = AtomicBoolean(false)

        fun request(activity: Activity, target: String, onSpin: (Boolean) -> Unit) {
            if (activity.isFinishing || activity.isDestroyed || !Targets.canRun(target)) return
            val context = activity.applicationContext
            if (!busy.compareAndSet(false, true)) {
                notify(context, ModuleStrings.get(context, R.string.hc_busy))
                return
            }
            if (target != Targets.FRAMEWORK) {
                enqueue(context, target, onSpin)
                return
            }
            var submitted = false
            try {
                val resources = ModuleStrings.resources(activity)
                AlertDialog.Builder(activity)
                    .setTitle(ModuleStrings.get(resources, R.string.hc_rebootquestion))
                    .setMessage(ModuleStrings.get(resources, R.string.hc_confirmsystem))
                    .setPositiveButton(ModuleStrings.get(resources, R.string.hc_reboot)) { _, _ ->
                        submitted = true
                        enqueue(context, target, onSpin)
                    }
                    .setNegativeButton(ModuleStrings.get(resources, R.string.hc_cancel), null)
                    .setOnDismissListener { if (!submitted) busy.set(false) }
                    .show()
            } catch (error: RuntimeException) {
                busy.set(false)
                Log.e(TAG, "Cannot show reboot confirmation", error)
                notify(context, ModuleStrings.get(context, R.string.hc_unavailable))
            }
        }

        private fun enqueue(context: Context, target: String, onSpin: (Boolean) -> Unit) {
            onSpin(true)
            try {
                UiExecutor.runAsync {
                    try {
                        val result = context.contentResolver.call(RestartProvider.URI, RestartProvider.METHOD, target, null)
                        notify(context, result?.getString("message") ?: ModuleStrings.get(context, R.string.hc_call_failed))
                    } catch (error: RuntimeException) {
                        Log.e(TAG, "Restart provider call failed", error)
                        notify(context, ModuleStrings.get(context, R.string.hc_call_failed))
                    } finally {
                        busy.set(false)
                        onSpin(false)
                    }
                }
            } catch (error: RuntimeException) {
                busy.set(false)
                onSpin(false)
                Log.e(TAG, "Cannot submit restart request", error)
                notify(context, ModuleStrings.get(context, R.string.hc_call_failed))
            }
        }

        private fun notify(context: Context, text: String) {
            UiExecutor.runUi { Toast.makeText(context, text, Toast.LENGTH_LONG).show() }
        }
    }

    /** Process-scoped cache of Home module labels and bounded icons keyed by locale + night mode. */
    private object HomeMetaCache {
        class Entry(val installed: Boolean, val label: String, val icon: Drawable?)

        @Volatile private var activeConfig: String? = null
        private val entries = ConcurrentHashMap<String, Entry>(20)

        fun configKey(context: Context): String {
            val c = context.resources.configuration
            return c.locales.toLanguageTags() + "|" + (c.uiMode and Configuration.UI_MODE_NIGHT_MASK)
        }

        fun get(config: String, target: String): Entry? {
            if (config != activeConfig) return null
            return entries[target]
        }

        fun put(config: String, target: String, entry: Entry) {
            if (config != activeConfig) {
                entries.clear()
                activeConfig = config
            }
            entries[target] = entry
        }
    }

    companion object {
        const val TITLE_KEY = "title"
        private const val TAG = "HyperControl"
        internal fun hostDimension(resources: Resources, name: String, fallbackDp: Int): Int {
            val id = resources.getIdentifier(name, "dimen", Targets.SETTINGS)
            if (id != 0) try {
                val size = resources.getDimensionPixelSize(id)
                if (size > 0) return size
            } catch (_: Resources.NotFoundException) {
                // Some Settings variants define the identifier without a matching configuration.
            }
            return (fallbackDp * resources.displayMetrics.density + 0.5f).toInt()
        }
    }
}
