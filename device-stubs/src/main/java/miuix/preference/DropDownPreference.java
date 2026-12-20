package miuix.preference;

import android.content.Context;

/** Compile only. Settings provides the MIUIX preference and its spinner. */
public class DropDownPreference extends androidx.preference.Preference {
    public DropDownPreference(Context context) { super(context); }
    public void setEntries(CharSequence[] entries) {}
    public void setEntryValues(CharSequence[] values) {}
    public void setValue(String value) {}
    public String getValue() { return null; }
}
