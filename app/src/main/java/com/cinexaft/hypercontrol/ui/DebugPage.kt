package com.cinexaft.hypercontrol.ui

import android.content.Context
import android.net.Uri
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.preference.PreferenceScreen
import com.android.settingslib.miuisettings.preference.Preference
import com.android.settingslib.miuisettings.preference.SwitchPreference
import com.cinexaft.hypercontrol.R
import com.cinexaft.hypercontrol.base.DebugRoot.Option
import com.cinexaft.hypercontrol.base.NativeScreen.Page
import com.cinexaft.hypercontrol.base.PageBridge.Strings
import java.util.concurrent.Executors

internal class DebugPage(screen: PreferenceScreen) {
    private val context = screen.context.applicationContext
    private val resolver = context.contentResolver
    private val rows = Row.entries.associateWith { row ->
        Control(requireNotNull(screen.findPreference<SwitchPreference>(row.key)))
    }
    private val wireless = requireNotNull(screen.findPreference<Preference>(WIRELESS_ROW))
    private val usbDefault = requireNotNull(screen.findPreference<Preference>(USB_DEFAULT_ROW))
    private var visible = false
    private var observing = false
    private val observer = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) {
            refresh(Row.USB)
            refresh(Row.INSTALL)
        }

        override fun onChange(selfChange: Boolean, uri: Uri?) {
            when (uri) {
                usbUri -> refresh(Row.USB)
                installUri -> refresh(Row.INSTALL)
                else -> onChange(selfChange)
            }
        }
    }

    init {
        for ((row, control) in rows) {
            control.preference.setOnPreferenceChangeListener { _, requested ->
                requested is Boolean && toggle(row, requested)
            }
        }
        wireless.setOnPreferenceClickListener {
            openPage(it.context, wireless, R.string.hc_debug_wireless, SystemDebugSettings::openWirelessPage)
            true
        }
        usbDefault.setOnPreferenceClickListener {
            openPage(it.context, usbDefault, R.string.hc_debug_usb_default, SystemDebugSettings::openDefaultUsbPage)
            true
        }
    }

    fun resume() {
        if (visible) return
        visible = true
        if (!observing) {
            try {
                resolver.registerContentObserver(usbUri, false, observer)
                observing = true
                resolver.registerContentObserver(installUri, false, observer)
            } catch (error: RuntimeException) {
                Log.w(TAG, "Cannot observe debug settings", error)
            }
        }
        for (row in Row.entries) refresh(row)
        val allowed = SystemDebugSettings.canManageDebugging(context)
        wireless.isEnabled = allowed
        wireless.summary = text(if (allowed) R.string.hc_debug_wireless_desc else R.string.hc_debug_restricted)
        usbDefault.isEnabled = allowed
        usbDefault.summary = text(if (allowed) R.string.hc_debug_usb_default_desc else R.string.hc_debug_restricted)
    }

    fun pause() {
        visible = false
        if (observing) {
            resolver.unregisterContentObserver(observer)
            observing = false
        }
    }

    private fun refresh(row: Row) {
        if (!visible) return
        val control = rows.getValue(row)
        if (control.reading || control.writing) {
            control.refreshAgain = true
            return
        }
        control.refreshAgain = false
        control.reading = true
        worker(row).execute {
            val state = SystemDebugSettings.read(context, row.option)
            main.post {
                control.reading = false
                if (!visible || control.writing) return@post
                render(row, control, state)
                if (control.refreshAgain) refresh(row)
            }
        }
    }

    private fun toggle(row: Row, enabled: Boolean): Boolean {
        val control = rows.getValue(row)
        if (!visible || !control.preference.isEnabled || control.writing) return false
        control.writing = true
        worker(row).execute {
            val failure = try {
                SystemDebugSettings.request(context, row.option, enabled)
            } catch (error: RuntimeException) {
                Log.w(TAG, "Root request for ${row.option.id} failed", error)
                text(R.string.hc_debug_root_failed)
            }
            val state = SystemDebugSettings.read(context, row.option)
            val confirmed = state.checked == enabled
            main.post {
                control.writing = false
                if (!visible) return@post
                render(row, control, state)
                when {
                    failure != null -> notify(failure)
                    !confirmed -> notify(text(R.string.hc_debug_unconfirmed))
                }
                if (control.refreshAgain) refresh(row)
            }
        }
        return true // Android applies the native switch change immediately.
    }

    private fun openPage(host: Context, preference: Preference, title: Int, launch: (Context, String) -> Unit) {
        if (!visible || !preference.isEnabled) return
        if (!SystemDebugSettings.canManageDebugging(context)) {
            notify(text(R.string.hc_debug_restricted))
            return
        }
        try {
            launch(host, text(title))
        } catch (error: RuntimeException) {
            Log.w(TAG, "Cannot open native debugging page", error)
            notify(text(R.string.hc_unavailable))
        }
    }

    private fun render(row: Row, control: Control, state: SystemDebugSettings.SwitchState) {
        control.preference.apply {
            isChecked = state.checked == true
            isEnabled = state.canChange && state.available && state.checked != null
            summary = text(when {
                !state.canChange -> R.string.hc_debug_restricted
                !state.available -> R.string.hc_unavailable
                state.checked == null -> R.string.hc_read_failed
                else -> row.summary
            })
        }
    }

    private fun text(id: Int) = Strings.get(context, id)

    private fun notify(message: CharSequence) = Toast.makeText(context, message, Toast.LENGTH_LONG).show()

    private class Control(val preference: SwitchPreference) {
        var reading = false
        var writing = false
        var refreshAgain = false
    }

    private enum class Row(val option: Option, val title: Int, val summary: Int) {
        USB(Option.USB_DEBUGGING, R.string.hc_debug_usb, R.string.hc_debug_usb_desc),
        INSTALL(Option.USB_INSTALL, R.string.hc_debug_install, R.string.hc_debug_install_desc),
        INPUT(Option.USB_INPUT, R.string.hc_debug_input, R.string.hc_debug_input_desc);

        val key get() = "hc.debug.${option.id}"
    }

    companion object {
        private const val TAG = "HyperControl.Debug"
        private const val WIRELESS_ROW = "hc.debug.wireless"
        private const val USB_DEFAULT_ROW = "hc.debug.usb_default"
        private val main = Handler(Looper.getMainLooper())
        private val usbUri = Settings.Global.getUriFor(Settings.Global.ADB_ENABLED)
        private val installUri = Uri.parse("content://${com.cinexaft.hypercontrol.base.DebugRoot.INSTALL_AUTHORITY}/${com.cinexaft.hypercontrol.base.DebugRoot.INSTALL_KEY}")
        private val workers = Row.entries.map { it.option.writeGroup() }.distinct().associateWith { group ->
            Executors.newSingleThreadExecutor { Thread(it, "HyperControlDebug-${group.id}") }
        }

        private fun worker(row: Row) = workers.getValue(row.option.writeGroup())

        fun create(page: Page) {
            page.group(null)
            for (row in Row.entries) {
                page.add(SwitchPreference(page.context).apply {
                    key = row.key
                    title = page.text(row.title)
                    summary = page.text(R.string.hc_debug_loading)
                    isPersistent = false
                    isEnabled = false
                    setIconSpaceReserved(false)
                })
            }
            page.add(Preference(page.context).apply {
                key = WIRELESS_ROW
                title = page.text(R.string.hc_debug_wireless)
                summary = page.text(R.string.hc_debug_wireless_desc)
                isEnabled = false
                setIconSpaceReserved(false)
            })
            page.add(Preference(page.context).apply {
                key = USB_DEFAULT_ROW
                title = page.text(R.string.hc_debug_usb_default)
                summary = page.text(R.string.hc_debug_usb_default_desc)
                isEnabled = false
                setIconSpaceReserved(false)
            })
        }
    }
}
