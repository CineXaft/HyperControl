package miuix.preference;

import android.content.Context;

/** Compile only. Settings provides the MIUIX text preference. */
public class TextPreference extends androidx.preference.Preference {
    public TextPreference(Context context) { super(context); }
    public void setText(String text) {}
    public void setText(int resId) {}
    public CharSequence getText() { return null; }
}
