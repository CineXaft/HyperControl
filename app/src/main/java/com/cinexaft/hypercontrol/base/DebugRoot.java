package com.cinexaft.hypercontrol.base;

/** Fixed Root operations for the debugging page. No caller-supplied shell text. */
public final class DebugRoot {
    public static final String METHOD = "set_debug_switch";
    public static final String ENABLED = "enabled";
    public static final String INPUT_PROPERTY = "persist.security.adbinput";
    public static final String INSTALL_AUTHORITY = "com.miui.securitycenter.remoteprovider";
    public static final String INSTALL_KEY = "security_adb_install_enable";

    private static final String USB = "adb_enabled";
    public static final String INSTALL_METHOD = "com.cinexaft.hypercontrol.USB_INSTALL";
    public static final String INSTALL_STATUS = "hc_usb_install";
    public static final String INSTALL_CONFIRMED = "confirmed";

    private DebugRoot() { }

    public enum Option {
        USB_DEBUGGING("usb"), USB_INPUT("input"), USB_INSTALL("install");

        public final String id;
        Option(String id) { this.id = id; }

        public Option writeGroup() { return this; }
    }

    static Option parse(String id) {
        for (Option option : Option.values()) {
            if (option.id.equals(id)) return option;
        }
        throw new IllegalArgumentException("Unknown debug switch");
    }

    static String command(Option option, boolean enabled, long expirySeconds) {
        // If su surfaces a late consent prompt, do not apply a request which already timed out.
        String guard = "[ \"$(/system/bin/id -u)\" = 0 ] || exit 20; "
                + "read -r up rest < /proc/uptime && [ \"${up%%.*}\" -lt " + expirySeconds + " ] || exit 31; ";
        return guard + switch (option) {
            case USB_DEBUGGING -> "exec " + put(USB, enabled);
            case USB_INPUT -> "exec /system/bin/setprop " + INPUT_PROPERTY + (enabled ? " 1" : " 0");
            case USB_INSTALL -> "result=$(/system/bin/content call --user 0 --uri content://" + INSTALL_AUTHORITY
                    + " --method " + INSTALL_METHOD + " --arg write --extra enabled:b:" + enabled
                    + " --extra expiry:l:" + expirySeconds + " 2>&1) || exit 32; "
                    + "case \"$result\" in \"Result: Bundle[{" + INSTALL_STATUS + "=" + INSTALL_CONFIRMED
                    + "}]\") exit 0;; *) exit 32;; esac";
        };
    }

    private static String put(String key, boolean enabled) {
        return "/system/bin/settings put global " + key + (enabled ? " 1" : " 0");
    }

}
