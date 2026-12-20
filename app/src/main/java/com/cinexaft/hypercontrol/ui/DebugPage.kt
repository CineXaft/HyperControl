package com.cinexaft.hypercontrol.ui

import android.content.ContentResolver
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.preference.Preference
import androidx.preference.PreferenceScreen
import com.android.settingslib.miuisettings.preference.SwitchPreference
import com.cinexaft.hypercontrol.R
import com.cinexaft.hypercontrol.base.NativeScreen.Page
import com.cinexaft.hypercontrol.base.PageBridge
import com.cinexaft.hypercontrol.ui.SystemDebugSettings.SwitchState
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

internal class DebugPage(screen: PreferenceScreen) {
    private val context = screen.context.applicationContext
    private val contentResolver: ContentResolver = context.contentResolver
    private val moduleResources = PageBridge.Strings.resources(screen.context)
    private val usbPreference = requireNotNull(screen.findPreference<SwitchPreference>(USB_KEY))
    private val wirelessPreference = requireNotNull(screen.findPreference<Preference>(WIRELESS_KEY))
    private val usbDefaultPreference = requireNotNull(screen.findPreference<Preference>(USB_DEFAULT_KEY))

    private var isVisible = false
    private var isObserving = false
    private var isReading = false
    private var isWriting = false
    private var refreshPending = false
    private var lastKnownUsbEnabled = false
    private var visitId = 0L

    private val retryRefresh = Runnable { refresh(allowRetry = false) }
    private val contentObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean) {
            refresh()
        }
    }

    init {
        usbPreference.setOnPreferenceChangeListener { _, value ->
            value is Boolean && requestUsbChange(value)
        }

        val openNativePage = Preference.OnPreferenceClickListener { preference ->
            if (isVisible && preference.isEnabled) {
                if (!SystemDebugSettings.canDbg(context)) {
                    showMessage(text(R.string.hc_debug_restricted))
                } else {
                    try {
                        SystemDebugSettings.open(
                            preference.context,
                            preference === wirelessPreference,
                            preference.title ?: ""
                        )
                    } catch (error: RuntimeException) {
                        Log.w(TAG, "Cannot open native debugging page", error)
                        showMessage(text(R.string.hc_unavailable))
                    }
                }
            }
            true
        }
        wirelessPreference.onPreferenceClickListener = openNativePage
        usbDefaultPreference.onPreferenceClickListener = openNativePage
    }

    fun resume() {
        if (isVisible) return
        isVisible = true
        visitId++
        registerObserver()
        refresh()
        updateNativePageAccess()
    }

    fun pause() {
        if (!isVisible) return
        isVisible = false
        visitId++
        mainHandler.removeCallbacks(retryRefresh)
        unregisterObserver()
    }

    private fun registerObserver() {
        if (isObserving) return
        try {
            contentResolver.registerContentObserver(
                Settings.Global.getUriFor(Settings.Global.ADB_ENABLED),
                false,
                contentObserver
            )
            isObserving = true
        } catch (error: RuntimeException) {
            Log.w(TAG, "Cannot observe debug settings", error)
        }
    }

    private fun unregisterObserver() {
        if (!isObserving) return
        isObserving = false
        try {
            contentResolver.unregisterContentObserver(contentObserver)
        } catch (error: RuntimeException) {
            Log.w(TAG, "Cannot stop observing debug settings", error)
        }
    }

    private fun updateNativePageAccess() {
        val allowed = SystemDebugSettings.canDbg(context)
        wirelessPreference.isEnabled = allowed
        wirelessPreference.summary = text(
            if (allowed) R.string.hc_debug_wireless_desc else R.string.hc_debug_restricted
        )
        usbDefaultPreference.isEnabled = allowed
        usbDefaultPreference.summary = text(
            if (allowed) R.string.hc_debug_usb_default_desc else R.string.hc_debug_restricted
        )
    }

    private fun refresh(allowRetry: Boolean = true) {
        if (!isVisible) return
        mainHandler.removeCallbacks(retryRefresh)
        if (isReading || isWriting) {
            refreshPending = true
            return
        }

        refreshPending = false
        isReading = true
        val requestedVisit = visitId
        debugWorker.execute {
            val state = SystemDebugSettings.read(context)
            mainHandler.post {
                isReading = false
                if (!isVisible || isWriting) return@post
                if (requestedVisit != visitId) {
                    refresh()
                    return@post
                }
                render(state)
                if (refreshPending) {
                    refresh()
                } else if (allowRetry) {
                    retryUnknownState(state)
                }
            }
        }
    }

    private fun retryUnknownState(state: SwitchState) {
        if (state.canChange && state.checked == null) {
            mainHandler.postDelayed(retryRefresh, RETRY_DELAY_MILLIS)
        }
    }

    private fun requestUsbChange(enabled: Boolean): Boolean {
        if (!isVisible || !usbPreference.isEnabled || isWriting) return false

        mainHandler.removeCallbacks(retryRefresh)
        isWriting = true
        val requestedVisit = visitId
        debugWorker.execute {
            val failure = SystemDebugSettings.request(context, enabled)
            val state = SystemDebugSettings.read(context)
            mainHandler.post {
                isWriting = false
                if (!isVisible) return@post
                if (requestedVisit != visitId) {
                    refresh()
                    return@post
                }

                render(state)
                when {
                    failure != null -> showMessage(failure)
                    state.checked != null && state.checked != enabled ->
                        showMessage(text(R.string.hc_debug_unconfirmed))
                }
                if (refreshPending) refresh() else retryUnknownState(state)
            }
        }
        return true
    }

    private fun render(state: SwitchState) {
        state.checked?.let { lastKnownUsbEnabled = it }
        usbPreference.isChecked = lastKnownUsbEnabled
        usbPreference.isEnabled = state.canChange && state.checked != null
        usbPreference.summary = text(
            when {
                !state.canChange -> R.string.hc_debug_restricted
                state.checked == null -> R.string.hc_read_failed
                else -> R.string.hc_debug_usb_desc
            }
        )
    }

    private fun text(resourceId: Int): String =
        PageBridge.Strings.get(moduleResources, resourceId)

    private fun showMessage(message: CharSequence) {
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }

    companion object {
        private const val TAG = "HyperControl.Debug"
        private const val USB_KEY = "hc.debug.usb"
        private const val WIRELESS_KEY = "hc.debug.wireless"
        private const val USB_DEFAULT_KEY = "hc.debug.usb_default"
        private const val RETRY_DELAY_MILLIS = 350L

        private val mainHandler = Handler(Looper.getMainLooper())
        private val debugWorker: ExecutorService = Executors.newSingleThreadExecutor { task ->
            Thread(task, "HyperControlDebug-usb")
        }

        fun create(page: Page) {
            page.group(null)

            fun addRow(preference: Preference, key: String, titleResource: Int,
                       summaryResource: Int) {
                preference.apply {
                    this.key = key
                    title = page.text(titleResource)
                    summary = page.text(summaryResource)
                    isEnabled = false
                    setIconSpaceReserved(false)
                }
                page.add(preference)
            }

            addRow(
                SwitchPreference(page.context).apply { isPersistent = false },
                USB_KEY,
                R.string.hc_debug_usb,
                R.string.hc_debug_loading
            )
            addRow(
                com.android.settingslib.miuisettings.preference.Preference(page.context),
                WIRELESS_KEY,
                R.string.hc_debug_wireless,
                R.string.hc_debug_wireless_desc
            )
            addRow(
                com.android.settingslib.miuisettings.preference.Preference(page.context),
                USB_DEFAULT_KEY,
                R.string.hc_debug_usb_default,
                R.string.hc_debug_usb_default_desc
            )
        }
    }
}
