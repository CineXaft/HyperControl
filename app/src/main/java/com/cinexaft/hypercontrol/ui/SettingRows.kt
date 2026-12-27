package com.cinexaft.hypercontrol.ui

import android.provider.Settings.Global
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.Toast
import androidx.preference.Preference as AndroidPreference
import androidx.preference.PreferenceViewHolder
import com.android.settingslib.miuisettings.preference.SwitchPreference
import com.cinexaft.hypercontrol.R
import com.cinexaft.hypercontrol.base.Entry.State
import com.cinexaft.hypercontrol.base.ModuleStrings
import miuix.preference.DropDownPreference
import java.lang.ref.WeakReference

private const val TAG = "HyperControl"

private fun readError(key: String, error: RuntimeException, save: Boolean = false) {
    Log.w(TAG, if (save) "Cannot save $key" else "Cannot read $key", error)
}

/** Both selectors store their value in Global and redraw without rebuilding the page. */
internal class SettingChoice(page: Page, setting: String, titleRes: Int, offRes: Int, onRes: Int) :
    DropDownPreference(page.context), SettingRow {
    override val settingKey = State.cfg(setting)
    private val resolver = page.context.contentResolver
    private var boundView: WeakReference<View>? = null

    init {
        key = setting
        isPersistent = false
        title = page.text(titleRes)
        setEntries(arrayOf(page.text(offRes), page.text(onRes)))
        setEntryValues(arrayOf("0", "1"))
        setOnPreferenceChangeListener { _, selected ->
            boundView?.get()?.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            val ok = (selected == "0" || selected == "1") && try {
                Global.putString(resolver, settingKey, selected as String)
            } catch (error: RuntimeException) {
                readError(settingKey, error, true)
                false
            }
            if (!ok) Toast.makeText(context, page.text(R.string.hc_savefailed), Toast.LENGTH_LONG).show()
            ok
        }
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        boundView = WeakReference(holder.itemView)
    }

    override fun applyRawValue(raw: String?) {
        val selected = if (raw == "1") "1" else "0"
        if (value != selected) value = selected
        isEnabled = true
    }

    override fun applyReadError() {
        isEnabled = false
    }

    override fun refresh() {
        UiExecutor.runAsync {
            val result = try {
                Global.getString(resolver, settingKey)
            } catch (error: RuntimeException) {
                readError(settingKey, error)
                READ_ERR
            }
            UiExecutor.runUi {
                if (result === READ_ERR) applyReadError()
                else applyRawValue(result as? String)
            }
        }
    }

    private companion object { val READ_ERR = Any() }
}

internal class SettingToggle(page: Page, setting: String, titleRes: Int, summaryRes: Int) :
    SwitchPreference(page.context), SettingRow, AndroidPreference.OnPreferenceChangeListener {
    override val settingKey = State.cfg(setting)
    private val resolver = page.context.contentResolver
    private val resources = page.resources
    private val description = page.text(summaryRes).trim().ifEmpty { null }
    private var readFailed = false
    private var boundView: WeakReference<View>? = null

    init {
        key = setting
        isPersistent = false
        title = page.text(titleRes)
        summary = description
        setOnPreferenceChangeListener(this)
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        boundView = WeakReference(holder.itemView)
    }

    override fun applyRawValue(raw: String?) {
        val checked = raw == "1"
        if (isChecked != checked) isChecked = checked
        if (readFailed) {
            summary = description
            isEnabled = true
            readFailed = false
        }
    }

    override fun applyReadError() {
        if (!readFailed) {
            readFailed = true
            isEnabled = false
            summary = ModuleStrings.get(resources, R.string.hc_read_failed)
        }
    }

    override fun refresh() {
        UiExecutor.runAsync {
            val result = try {
                Global.getString(resolver, settingKey)
            } catch (error: RuntimeException) {
                readError(settingKey, error)
                READ_ERR
            }
            UiExecutor.runUi {
                if (result === READ_ERR) applyReadError()
                else applyRawValue(result as? String)
            }
        }
    }

    override fun onPreferenceChange(preference: AndroidPreference, value: Any?): Boolean {
        boundView?.get()?.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        try {
            if (value is Boolean && Global.putInt(resolver, settingKey, if (value) 1 else 0)) return true
        } catch (error: RuntimeException) {
            readError(settingKey, error, true)
        }
        Toast.makeText(context, ModuleStrings.get(resources, R.string.hc_savefailed), Toast.LENGTH_LONG).show()
        return false
    }

    private companion object { val READ_ERR = Any() }
}
