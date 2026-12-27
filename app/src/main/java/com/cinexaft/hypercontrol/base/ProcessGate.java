package com.cinexaft.hypercontrol.base;

import android.app.Application;

/** Exact process allowlist so auxiliary host sub-processes exit without loading host DEXs. */
public final class ProcessGate {
    public static final int NONE = 0;
    public static final int DEFAULT = 1;
    public static final int SC_SIDEBAR = 1 << 1;
    public static final int SC_CLIPBOARD = 1 << 2;
    public static final int SC_PASSKEY = 1 << 3;

    private ProcessGate() {}

    public static String currentProcess(String fallbackPackage) {
        String name = Application.getProcessName();
        return (name == null || name.isEmpty()) ? fallbackPackage : name;
    }

    public static int roles(String packageName, String processName) {
        if (packageName == null || processName == null) return NONE;
        return switch (packageName) {
            case Entry.Targets.SETTINGS,
                 Entry.Targets.SYSTEM_UI,
                 Entry.Targets.POWER,
                 Entry.Targets.HTML,
                 Entry.Targets.DOWNLOADS,
                 Entry.Targets.WECHAT,
                 Entry.Targets.MISHARE,
                 Entry.Targets.CAMERA,
                 Entry.Targets.SCANNER ->
                    packageName.equals(processName) ? DEFAULT : NONE;
            case Entry.Targets.XMS ->
                    (packageName.equals(processName) || "com.xiaomi.xmsf:services".equals(processName))
                            ? DEFAULT : NONE;
            case Entry.Targets.SECURITY -> securityRoles(processName);
            default -> NONE;
        };
    }

    private static int securityRoles(String processName) {
        return switch (processName) {
            case Entry.Targets.SECURITY -> SC_SIDEBAR | SC_CLIPBOARD | SC_PASSKEY;
            case "com.miui.securitycenter:ui" -> SC_SIDEBAR;
            case "com.miui.securitycenter.remote" -> SC_CLIPBOARD;
            case "com.miui.securitycenter.cache", "com.miui.securitycenter:cache" -> SC_PASSKEY;
            default -> NONE;
        };
    }
}
