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
import com.cinexaft.hypercontrol.base.Entry.State
import com.cinexaft.hypercontrol.base.NativeScreen.Page
import com.cinexaft.hypercontrol.base.PageBridge.Strings

class MobileTextPreference(page: Page, slot: Int = State.TXT, titleRes: Int = R.string.hc_mobile_text) :
    EditTextPreference(page.context),
    Preference.OnPreferenceChangeListener, OnBindEditTextListener {

    private val resolver = page.context.contentResolver
    private val resources = page.resources
    private val blur = slot == State.CC_BLUR
    private val emptyText = page.text(if (blur) R.string.hc_blur_hint else R.string.hc_empty_text)

    val settingKey = State.cfg(State.key(slot))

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

    fun refresh() {
        try {
            val value = Settings.Global.getString(resolver, settingKey).orEmpty()
            // setText always triggers a rebind, including on our own write notification.
            if (text != value) setText(value)
            if (!isEnabled || summary == null || value != lastSummaryValue) updateSummary(value)
            isEnabled = true
        } catch (error: Throwable) {
            Log.w("HyperControl", "Cannot read $settingKey", error)
            isEnabled = false
            summary = Strings.get(resources, R.string.hc_read_failed)
        }
    }

    private var lastSummaryValue: String? = null

    private fun updateSummary(value: String) {
        if (blur) {
            val percent = value.toIntOrNull()?.takeIf { it in 0..100 }
            summary = if (percent == null) emptyText else "$percent%"
            lastSummaryValue = value
            return
        }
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
        editText.inputType = if (blur) InputType.TYPE_CLASS_NUMBER else InputType.TYPE_CLASS_TEXT
        editText.setSingleLine(true)
        editText.hint = emptyText
    }

    override fun onPreferenceChange(preference: Preference, value: Any?): Boolean {
        if (value !is String) return false
        val percent = if (blur) value.toIntOrNull() else null
        val message = if (blur && value.isNotEmpty() && (percent == null || percent !in 0..100)) {
            R.string.hc_blur_hint
        } else if ('\n' in value || '\r' in value) {
            R.string.hc_singleline
        } else {
            try {
                val saved = when {
                    !blur -> Settings.Global.putString(resolver, settingKey, value)
                    percent == null -> Settings.Global.putString(resolver, settingKey, null)
                    else -> Settings.Global.putInt(resolver, settingKey, percent)
                }
                if (saved) {
                    updateSummary(value)
                    return true
                }
            } catch (error: Throwable) {
                Log.w("HyperControl", "Cannot save $settingKey", error)
            }
            if (blur) R.string.hc_blur_failed else R.string.hc_textfailed
        }
        Toast.makeText(context, Strings.get(resources, message), Toast.LENGTH_LONG).show()
        return false
    }
}
