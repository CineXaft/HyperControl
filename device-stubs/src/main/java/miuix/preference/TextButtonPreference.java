package miuix.preference;

import android.content.Context;
import android.view.View;

/** Compile only. Settings provides the MIUIX text button preference. */
public class TextButtonPreference extends androidx.preference.Preference {
    public TextButtonPreference(Context context) { super(context); }
    public void setOnClickListener(View.OnClickListener listener) {}
}
