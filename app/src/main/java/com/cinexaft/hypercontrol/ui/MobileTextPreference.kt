package com.cinexaft.hypercontrol.ui

import android.provider.Settings
import android.text.InputType
import android.util.Log
import android.widget.EditText
import android.widget.Toast
import androidx.preference.EditTextPreference.OnBindEditTextListener
import androidx.preference.Preference
import com.android.settingslib.miuisettings.preference.EditTextPreference
import com.cinexaft.hypercontrol.R
import com.cinexaft.hypercontrol.base.ModuleStrings
import com.cinexaft.hypercontrol.base.Entry.State


class MobileTextPreference(page: Page, slot: Int = State.TXT, titleRes: Int = R.string.hc_mobile_text) :
    EditTextPreference(page.context),
    Preference.OnPreferenceChangeListener, OnBindEditTextListener, SettingRow {

    private val resolver = page.context.contentResolver
    private val resources = page.resources
    private val emptyText = page.text(R.string.hc_empty_text)

    override val settingKey = State.cfg(State.key(slot))

    init {
        key = State.key(slot)
        isPersistent = false
        val label = page.text(titleRes)
        setTitle(label)
        setDialogTitle(label)
        setPositiveButtonText(page.text(R.string.hc_save))
        setNegativeButtonText(page.text(R.string.hc_cancel))
        setOnPreferenceChangeListener(this)
        setOnBindEditTextListener(this)
    }

    override fun applyRawValue(raw: String?) {
        val value = raw.orEmpty()
        // setText always triggers a rebind, including on our own write notification.
        if (text != value) setText(value)
        if (!isEnabled || summary == null || value != lastSummaryValue) updateSummary(value)
        isEnabled = true
    }

    override fun applyReadError() {
        isEnabled = false
        summary = ModuleStrings.get(resources, R.string.hc_read_failed)
    }

    override fun refresh() {
        UiExecutor.runAsync {
            val result = try {
                Settings.Global.getString(resolver, settingKey)
            } catch (error: Throwable) {
                Log.w("HyperControl", "Cannot read $settingKey", error)
                READ_ERR
            }
            UiExecutor.runUi {
                if (result === READ_ERR) applyReadError()
                else applyRawValue(result as? String)
            }
        }
    }

    private var lastSummaryValue: String? = null

    private fun updateSummary(value: String) {
        val display = value.ifEmpty { emptyText }
        // Only scan the visible prefix. Keep whole Unicode code points around the ellipsis.
        var end = 0
        var count = 0
        while (end < display.length && count < 14) {
            end += Character.charCount(display.codePointAt(end))
            count++
        }
        summary = if (end < display.length && end + Character.charCount(display.codePointAt(end)) < display.length) {
            display.substring(0, end) + "…"
        } else {
            display
        }
        lastSummaryValue = value
    }

    override fun onBindEditText(editText: EditText) {
        editText.inputType = InputType.TYPE_CLASS_TEXT
        editText.setSingleLine(true)
        editText.hint = emptyText
    }

    override fun onPreferenceChange(preference: Preference, value: Any?): Boolean {
        if (value !is String) return false
        val message = if ('\n' in value || '\r' in value) {
            R.string.hc_singleline
        } else {
            try {
                val saved = Settings.Global.putString(resolver, settingKey, value)
                if (saved) {
                    updateSummary(value)
                    return true
                }
            } catch (error: Throwable) {
                Log.w("HyperControl", "Cannot save $settingKey", error)
            }
            R.string.hc_textfailed
        }
        Toast.makeText(context, ModuleStrings.get(resources, message), Toast.LENGTH_LONG).show()
        return false
    }

    private companion object { val READ_ERR = Any() }
}
