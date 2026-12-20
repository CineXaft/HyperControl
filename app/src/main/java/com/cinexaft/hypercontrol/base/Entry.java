package com.cinexaft.hypercontrol.base;

import android.app.Application;
import android.content.Context;
import android.text.TextUtils;
import android.util.Log;

import com.cinexaft.hypercontrol.base.SettingsHook.Reflect;
import com.cinexaft.hypercontrol.hook.downloads.DownloadHooks;
import com.cinexaft.hypercontrol.hook.html.HtmlHooks;
import com.cinexaft.hypercontrol.hook.mishare.MiShareHooks;
import com.cinexaft.hypercontrol.hook.power.PowerHooks;
import com.cinexaft.hypercontrol.hook.security.SecurityHooks;
import com.cinexaft.hypercontrol.hook.securitycenter.SecurityCenterHooks;
import com.cinexaft.hypercontrol.hook.settings.SettingsHooks;
import com.cinexaft.hypercontrol.hook.systemframework.FlagSecure;
import com.cinexaft.hypercontrol.hook.systemframework.PasskeyHooks;
import com.cinexaft.hypercontrol.hook.systemframework.core.Engine;
import com.cinexaft.hypercontrol.hook.systemui.SystemUiHooks;
import com.cinexaft.hypercontrol.hook.wechat.WechatHooks;
import com.cinexaft.hypercontrol.hook.xms.XmsAuth;

import java.io.File;
import java.lang.reflect.Method;
import java.util.List;
import java.util.function.LongConsumer;

import io.github.libxposed.api.XposedInterface.Chain;
import io.github.libxposed.api.XposedInterface.ExceptionMode;
import io.github.libxposed.api.XposedInterface.Hooker;
import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface.*;

import static com.cinexaft.hypercontrol.base.Entry.Targets.*;

/** Xposed callbacks run in the target process, not in the module's provider. */
public final class Entry extends XposedModule {
    public static Entry mod;
    private static boolean settingsInstalled;
    private static boolean dexKitLoaded;

    public static synchronized void loadDK() {
        if (dexKitLoaded) return;
        String directory = mod.getModuleApplicationInfo().nativeLibraryDir;
        if (TextUtils.isEmpty(directory)) throw new IllegalStateException("Missing native library directory");
        File library = new File(directory, System.mapLibraryName("dexkit"));
        if (!library.isFile()) throw new IllegalStateException("Missing DexKit library: " + library);
        System.load(library.getAbsolutePath());
        dexKitLoaded = true;
    }

    @Override public void onModuleLoaded(ModuleLoadedParam param) {
        mod = this;
        String process = param.getProcessName();
        if (WECHAT.equals(process)) WechatHooks.onModuleLoaded(process);
    }

    @Override public synchronized void onPackageLoaded(PackageLoadedParam param) {
        mod = this;
        String name = param.getPackageName();
        if (!Targets.isAppPage(name) || WECHAT.equals(name)) return;
        ClassLoader loader = param.getDefaultClassLoader();
        if (SETTINGS.equals(name) && !settingsInstalled) {
            try {
                SettingsHook.install(loader);
                settingsInstalled = true;
            } catch (Throwable error) {
                Log.e(Hooks.TAG, "Settings entry unavailable", error);
            }
        }
        AppHooks.install(name, loader);
    }

    @Override public void onPackageReady(PackageReadyParam param) {
        mod = this;
        String name = param.getPackageName();
        try {
            switch (name) {
                case WECHAT -> WechatHooks.onPackageReady(param);
                case SETTINGS, SECURITY, "com.xiaomi.scanner" ->
                        PasskeyHooks.packages(this, name, param.getClassLoader(), param.getApplicationInfo());
            }
        } catch (Throwable error) {
            Log.e(Hooks.TAG, "Package initialization failed: " + name, error);
        }
    }

    @Override public void onSystemServerStarting(SystemServerStartingParam param) {
        mod = this;
        ClassLoader loader = param.getClassLoader();
        try {
            PasskeyHooks.server(this, loader);
        } catch (Throwable error) {
            Log.e("HyperControl.Passkey", "System hooks unavailable", error);
        }
        try {
            Engine.install(loader);
        } catch (Throwable error) {
            Log.e("HyperControl.Core", "Core installation aborted", error);
        }
        try {
            FlagSecure.install(loader);
        } catch (Throwable error) {
            Log.e(Hooks.TAG, "FlagSecure installation failed", error);
        }
    }

    public static final class AppHooks {
        private static boolean attachInstalled;
        private static boolean featuresAttempted;

        private AppHooks() {}

        public static synchronized void install(String name, ClassLoader loader) {
            if (!Targets.isAppPage(name) || WECHAT.equals(name)) return;
            if (!attachInstalled) {
                try {
                    Method attach = Application.class.getDeclaredMethod("attach", Context.class);
                    Reflect.hook(attach, chain -> afterAttach(name, chain));
                    attachInstalled = true;
                } catch (Throwable error) {
                    Log.e(Hooks.TAG, "Cannot observe application attach: " + name, error);
                }
            }
            if (featuresAttempted) return;
            featuresAttempted = true;
            try {
                switch (name) {
                    case SETTINGS -> SettingsHooks.install(loader);
                    case SECURITY -> SecurityCenterHooks.install(loader);
                    case SYSTEM_UI -> SystemUiHooks.install(loader);
                    case POWER -> PowerHooks.install(loader);
                    case HTML -> HtmlHooks.install(loader);
                    case DOWNLOADS -> DownloadHooks.install(loader);
                }
            } catch (Throwable error) {
                Log.e(Hooks.TAG, "App features unavailable: " + name, error);
            }
        }

        private static Object afterAttach(String name, Chain chain) throws Throwable {
            Object result = chain.proceed();
            if (!(chain.getArg(0) instanceof Context context) || !name.equals(context.getPackageName())) {
                return result;
            }
            try {
                State.bind(context, name);
                if (MISHARE.equals(name)) {
                    MiShareHooks.install(context);
                } else if (XMS.equals(name) || SECURITY.equals(name)) {
                    // Some hosts replace the default loader during attach.
                    ClassLoader loader = chain.getThisObject() instanceof Application app
                            ? app.getClassLoader() : context.getClassLoader();
                    if (XMS.equals(name)) {
                        XmsAuth.install(loader);
                    } else {
                        try {
                            SecurityHooks.install(loader);
                        } catch (Throwable error) {
                            Log.e(Hooks.TAG, "Sidebar unavailable", error);
                        }
                        SecurityCenterHooks.clipH(context, loader);
                    }
                }
            } catch (Throwable error) {
                Log.e(Hooks.TAG, "Post-attach setup failed: " + name, error);
            }
            return result;
        }
    }

    public static final class Bindings {
        private Bindings() {}

        public static void hook(ClassLoader loader, String owner, String name, Class<?> result,
                                Hooker hook, Class<?>... parameters) {
            hook(loader, owner, name, result, ExceptionMode.PROTECTIVE, hook, parameters);
        }

        public static void hook(ClassLoader loader, String owner, String name, Class<?> result,
                                ExceptionMode mode, Hooker hook, Class<?>... parameters) {
            Method method = Hooks.sig(loader, owner, name, parameters, result);
            if (method != null) Reflect.linkH(method, hook, mode);
            else Log.w(Hooks.TAG, "Signature changed, skipped: " + owner + "#" + name);
        }

        public static Hooker override(int slot, Object value) {
            return chain -> State.enb(slot) ? value : chain.proceed();
        }
    }

    public static final class Hooks {
        public static final String TAG = "HyperControl";
        private Hooks() {}

        public static Method byN(Class<?> owner, String name, int parameterCount) {
            if (owner == null) return null;
            for (Method method : owner.getDeclaredMethods()) {
                if (method.getParameterCount() == parameterCount && name.equals(method.getName())) {
                    method.setAccessible(true);
                    return method;
                }
            }
            return null;
        }

        public static Method sig(ClassLoader loader, String owner, String name,
                                 Class<?>[] parameters, Class<?> result) {
            try {
                Method method = loader.loadClass(owner).getDeclaredMethod(name, parameters);
                if (method.getReturnType() != result) return null;
                method.setAccessible(true);
                return method;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
                return null;
            }
        }

        public static boolean install(Method method, Hooker hook) {
            return install(method, hook, TAG);
        }

        public static boolean install(Method method, Hooker hook, String tag) {
            if (method == null) return false;
            try {
                if (mod != null) mod.deoptimize(method);
                Reflect.hook(method, hook);
            } catch (Throwable error) {
                Reflect.log(error);
                return false;
            }
            if (Log.isLoggable(tag, Log.DEBUG)) Log.d(tag, method.toString());
            return true;
        }
    }

    /** Stable slot numbers are shared with existing settings and host callbacks. */
    public static final class State {
        public static final String P = "hypercontrol_";
        public static final int CC_BLUR = 45;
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
                case 27 -> "securitycenter_more_battery_info";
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
                case SIM1_TXT -> "control_center_sim1_text";
                case SIM2_TXT -> "control_center_sim2_text";
                case TXT -> "mobile_type_text";
                default -> throw new IllegalArgumentException("No setting for slot " + slot);
            };
        }

        public static String cfg(String name) { return P.concat(name); }
        public static void bind(Context context, String name) { LiveSettings.bind(context, name); }
        public static void watch(LongConsumer callback) { LiveSettings.watch(callback); }
        public static void on(int slot, Runnable callback) { LiveSettings.on(slot, callback); }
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
        static final List<String> APPS = List.of(FRAMEWORK, SETTINGS, SYSTEM_UI, POWER,
                HTML, DOWNLOADS, SECURITY, XMS, WECHAT, MISHARE);
        private Targets() {}
        static boolean isAppPage(String name) { return canRun(name) && !FRAMEWORK.equals(name); }
        static boolean canRun(String name) {
            if (SYSTEM_UI.equals(name)) return android.os.Build.VERSION.INCREMENTAL.startsWith("OS4.");
            return name != null && APPS.contains(name);
        }
    }
}
