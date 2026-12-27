package com.android.settingslib.miuisettings.preference;

import android.content.Context;
import miuix.preference.TextPreference;

/** Compile only. Settings provides the MIUIX value preference. */
public class ValuePreference extends TextPreference {
    public ValuePreference(Context context) { super(context); }
    public void setValue(String value) {}
    public void setValue(int resId) {}
    public CharSequence getValue() { return null; }
    public void setShowRightArrow(boolean show) {}
}
