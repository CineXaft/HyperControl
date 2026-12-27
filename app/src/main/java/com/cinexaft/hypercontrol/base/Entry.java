package com.cinexaft.hypercontrol.base;

import android.content.Context;
import android.text.TextUtils;

import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface.*;

/** Xposed callbacks run in the target process, not in the module's provider. */
public final class Entry extends XposedModule {
    static Entry mod;

    @Override public void onModuleLoaded(ModuleLoadedParam param) {
        mod = this;
        AppHooks.module(param.getProcessName());
    }

    @Override public void onPackageLoaded(PackageLoadedParam param) {
        mod = this;
        AppHooks.loaded(param);
    }

    @Override public void onPackageReady(PackageReadyParam param) {
        mod = this;
        AppHooks.ready(param);
    }

    @Override public void onSystemServerStarting(SystemServerStartingParam param) {
        mod = this;
        AppHooks.server(param.getClassLoader());
    }

    /** Stable slot numbers are shared with existing settings and host callbacks. */
    public static final class State {
        public static final String P = "hypercontrol_";
        public static final int CC_BLUR = 45, PALETTE = 46, CLEANER = 47, POWER_WHITELIST = 48;
        public static final int FREEFORM_DOTS = 49, FREEFORM_LINE = 50, HEADSET_AUTO = 51,
                DEVICE_EFFECT = 52, RUNNING_RECENTS = 53;
        // Slots 56..58 mirror existing system_framework_* keys into LiveSettings for zero-IPC hook reads.
        public static final int PASSKEY = 56, FLAG_SECURE = 57, SAFE_VOLUME = 58;
        public static final int FREEFORM_UNLIMITED = 59;
        // The top three bits notify text changes. Keep the original mobile type at bit 63.
        public static final int SIM1_TXT = 61, SIM2_TXT = 62, TXT = 63;
        private State() {}

        public static String key(int slot) {
            return switch (slot) {
                case 0 -> "hide_media_island";
                case 3 -> "power_dont_kill";
                case 4 -> "power_disable_cloud";
                case 5 -> "html_disable_cloud";
                case 6 -> "downloads_remove_xl";
                case 7 -> "hide_mobile_activity";
                case 8 -> "hide_wifi_activity";
                case 9 -> "hide_wifi_standard";
                case 10 -> "hide_mobile_type_on_wifi";
                case 12 -> "swap_mobile_wifi";
                case 13 -> "xms_auth_unlock";
                case 18 -> "wechat_auto_select_original";
                case 20 -> "wechat_disable_typing_status";
                case 21 -> "wechat_hide_sns_ads";
                case 23 -> "security_sidebar_no_recommend";
                case 24 -> "disable_freeform_fullscreen_drag";
                case 25 -> "settings_disable_simplified_colormode";
                case 26 -> "securitycenter_clipboard_toast";
                case 28 -> "control_center_rounded_square";
                case 29 -> "mishare_keep_everyone_visible";
                case 30 -> "mishare_open_with_mt";
                case 31 -> "island_pull_down_stretch";
                case 32 -> "media_super_island_unlock_whitelist";
                case 33 -> "persistent_lockscreen_notifications";
                case 34 -> "mishare_auto_accept";
                case 35 -> "hide_non_data_sim_signal";
                case 36 -> "separate_mobile_type";
                case 37 -> "lowercase_5ga";
                case 38 -> "control_center_battery_percent";
                case 39 -> "control_center_carrier_rows";
                case 40 -> "mishare_apk_with_mt";
                case 41 -> "mishare_unlock_turbo";
                case 42 -> "shade_show_hidden_icons";
                case 43 -> "shade_disable_tail";
                case 44 -> "control_center_shade_motion";
                case CC_BLUR -> "control_center_blur_percent";
                case PALETTE -> "camera_picture_style_edit";
                case CLEANER -> "system_framework_disable_cleaner";
                case POWER_WHITELIST -> "power_prevent_whitelist_restore";
                case FREEFORM_DOTS -> "freeform_hide_menu_dots";
                case FREEFORM_LINE -> "freeform_hide_gesture_line";
                case HEADSET_AUTO -> "headset_auto_effect";
                case DEVICE_EFFECT -> "remember_device_effect";
                case RUNNING_RECENTS -> "system_framework_running_recents";
                case PASSKEY -> "system_framework_passkey";
                case FLAG_SECURE -> "system_framework_flag_secure";
                case SAFE_VOLUME -> "system_framework_safe_volume";
                case FREEFORM_UNLIMITED -> "system_framework_unlimited_freeform";
                case SIM1_TXT -> "control_center_sim1_text";
                case SIM2_TXT -> "control_center_sim2_text";
                case TXT -> "mobile_type_text";
                default -> throw new IllegalArgumentException("No setting for slot " + slot);
            };
        }

        public static String cfg(String name) { return P.concat(name); }
        public static void bind(Context context, String name) { LiveSettings.bind(context, name); }
        public static void on(int slot, Runnable callback) { LiveSettings.on(slot, callback); }
        public static void on(Object owner, int slot, Runnable callback) { LiveSettings.on(owner, slot, callback); }
        public static boolean enb(int slot) {
            return slot >= 0 && slot < SIM1_TXT && (LiveSettings.current.flags & (1L << slot)) != 0;
        }
        public static int controlCenterBlur() { return LiveSettings.current.blurPercent; }
        public static String simLabel(int slot) {
            String text = switch (slot) {
                case 0 -> LiveSettings.current.text(SIM1_TXT);
                case 1 -> LiveSettings.current.text(SIM2_TXT);
                default -> null;
            };
            return text == null || text.isBlank() ? "SIM" + (slot + 1) : text;
        }
        public static String mobTxt() {
            String text = LiveSettings.current.text(TXT);
            return TextUtils.isEmpty(text) ? null : text;
        }
    }

    public static final class Keys {
        private static final String[] NAMES = {
                "downgrade", "bypass_digest", "bypass_exact_sig_match", "bypass_shared_user",
                "bypass_verification", "use_previous_signatures", "disable_verification_agent",
                "bypass_block", "allow_hidden_apis_for_system_apps", "bypass_resource_arsc_restrictions"
        };
        private Keys() {}
        public static String key(int index) { return "system_framework_n_".concat(name(index)); }
        public static String name(int index) { return NAMES[index]; }
    }

    /** Shared between the Settings page and its host hook; no host classes here. */
    public static final class DebugPages {
        public static final String ARGUMENT = "com.cinexaft.hypercontrol.WIRELESS_PAGE";
        public static final String USB_ARGUMENT = "com.cinexaft.hypercontrol.USB_DEFAULT_PAGE";
        public static final String USB_DESTINATION = "com.android.settings.connecteddevice.usb.UsbDefaultFragment";
        public static final String WIRELESS = "com.android.settings.development.WirelessDebuggingFragment";
        public static final String ADB_WIRELESS = "com.android.settings.development.AdbWirelessDebuggingFragment";
        private DebugPages() {}
    }

    public static final class Targets {
        public static final String FRAMEWORK = "android";
        public static final String SETTINGS = "com.android.settings";
        public static final String SYSTEM_UI = "com.android.systemui";
        public static final String POWER = "com.miui.powerkeeper";
        public static final String HTML = "com.android.htmlviewer";
        public static final String DOWNLOADS = "com.android.providers.downloads";
        public static final String SECURITY = "com.miui.securitycenter";
        public static final String XMS = "com.xiaomi.xmsf";
        public static final String WECHAT = "com.tencent.mm";
        public static final String MISHARE = "com.miui.mishare.connectivity";
        public static final String CAMERA = "com.android.camera";
        public static final String SCANNER = "com.xiaomi.scanner";

        private Targets() {}
        public static boolean canRun(String name) { return Registry.PAGES.contains(name); }
    }
}
