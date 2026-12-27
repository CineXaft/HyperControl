package com.cinexaft.hypercontrol.base;

import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.content.res.Resources;

/** Pure-Java module localization with per-locale resource caching. */
public final class ModuleStrings {
    public static final String MODULE = "com.cinexaft.hypercontrol";
    public static final String SETTINGS_PAGE = MODULE + ".ui.NativeScreen";

    private static volatile Resources cachedResources;
    private static volatile String cachedConfigKey;

    private ModuleStrings() {}

    public static String appLabel(Context context, String packageName) {
        try {
            PackageManager packages = context.getPackageManager();
            return packages.getApplicationInfo(packageName, 0).loadLabel(packages).toString();
        } catch (PackageManager.NameNotFoundException | SecurityException ignored) {
            return packageName;
        }
    }

    public static Resources resources(Context host) {
        if (host == null) return null;
        Configuration config = host.getResources().getConfiguration();
        String key = config.getLocales().toLanguageTags() + "|" + (config.uiMode & Configuration.UI_MODE_NIGHT_MASK);
        Resources existing = cachedResources;
        if (existing != null && key.equals(cachedConfigKey)) return existing;
        synchronized (ModuleStrings.class) {
            existing = cachedResources;
            if (existing != null && key.equals(cachedConfigKey)) return existing;
            try {
                Resources resolved = host.createPackageContext(MODULE, 0)
                        .createConfigurationContext(config)
                        .getResources();
                cachedResources = resolved;
                cachedConfigKey = key;
                return resolved;
            } catch (PackageManager.NameNotFoundException | SecurityException ignored) {
                return null;
            }
        }
    }

    public static String get(Resources resources, int id) {
        if (resources == null) return "";
        try {
            return resources.getString(id);
        } catch (Resources.NotFoundException ignored) {
            return "";
        }
    }

    public static String get(Context host, int id) {
        return get(resources(host), id);
    }
}
