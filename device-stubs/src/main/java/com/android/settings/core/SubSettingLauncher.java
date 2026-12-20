package com.android.settings.core;

import android.content.Context;
import android.os.Bundle;

/** Compile only. Both Settings hosts supply this API. */
public class SubSettingLauncher {
    public SubSettingLauncher(Context context) {}
    public SubSettingLauncher setDestination(String name) { return this; }
    public SubSettingLauncher setArguments(Bundle args) { return this; }
    public SubSettingLauncher setSourceMetricsCategory(int category) { return this; }
    public void launch() {}
}
