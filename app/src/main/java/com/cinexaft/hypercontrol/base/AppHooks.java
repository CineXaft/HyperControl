package com.cinexaft.hypercontrol.base;

import android.app.Application;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import java.lang.reflect.Method;

import com.cinexaft.hypercontrol.base.HookScope.Chain;
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam;
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam;

import static com.cinexaft.hypercontrol.base.HookScope.run;

/** Micro-kernel process router: filters sub-processes early and loads only the active host DEX. */
final class AppHooks {
    private static Registry host;
    private static int hostRoles;
    private static String activeProcess;
    private static boolean observingAttach;
    private static boolean settingsInstalled;

    private AppHooks() {}

    private static void dispatch(String partition, String className, String methodName,
                                 Class<?>[] paramTypes, Object... args) throws Throwable {
        Class<?> target = DexHostLoader.loadClass(partition, className);
        Method method = target.getMethod(methodName, paramTypes);
        method.invoke(null, args);
    }

    static void module(String process) {
        activeProcess = process;
        if (Entry.Targets.WECHAT.equals(process)) {
            run(Entry.Targets.WECHAT, "WeChat process gate", () -> dispatch(
                    "wechat", "com.cinexaft.hypercontrol.hook.wechat.WechatHooks", "onModuleLoaded",
                    new Class<?>[] { String.class }, process));
        }
    }

    static void server(ClassLoader loader) {
        run(HookScope.TAG, "system_server", () -> dispatch(
                "framework", "com.cinexaft.hypercontrol.hook.systemframework.FrameworkEntry", "install",
                new Class<?>[] { ClassLoader.class }, loader));
    }

    static synchronized void loaded(PackageLoadedParam param) {
        String pkg = param.getPackageName();
        String proc = activeProcess != null ? activeProcess : ProcessGate.currentProcess(pkg);
        int roles = ProcessGate.roles(pkg, proc);
        if (roles == ProcessGate.NONE) return;

        Registry app = Registry.find(pkg);
        if (app == null || app == Registry.FRAMEWORK || app == Registry.WECHAT) return;
        ClassLoader loader = param.getDefaultClassLoader();
        if (app == Registry.SETTINGS && !settingsInstalled) {
            settingsInstalled = run(app.pkg, "Settings entry", () -> dispatch(
                    "settings", "com.cinexaft.hypercontrol.hook.settings.SettingsHooks", "installEntry",
                    new Class<?>[] { ClassLoader.class }, loader));
        }
        if (!observingAttach) {
            observingAttach = run(app.pkg, "Application.attach", () -> HookScope.hook(
                    Application.class.getDeclaredMethod("attach", Context.class), AppHooks::afterAttach));
        }
        if (host != null) return;
        host = app;
        hostRoles = roles;
        run(app.pkg, "package loaded", () -> {
            switch (app) {
                case SETTINGS -> dispatch("settings", "com.cinexaft.hypercontrol.hook.settings.SettingsHooks",
                        "install", new Class<?>[] { ClassLoader.class }, loader);
                case SYSTEM_UI -> dispatch("systemui", "com.cinexaft.hypercontrol.hook.systemui.SystemUiHooks",
                        "install", new Class<?>[] { ClassLoader.class }, loader);
                case POWER -> dispatch("power", "com.cinexaft.hypercontrol.hook.power.PowerHooks",
                        "install", new Class<?>[] { ClassLoader.class }, loader);
                case HTML -> dispatch("html", "com.cinexaft.hypercontrol.hook.html.HtmlHooks",
                        "install", new Class<?>[] { ClassLoader.class }, loader);
                case DOWNLOADS -> dispatch("downloads", "com.cinexaft.hypercontrol.hook.downloads.DownloadHooks",
                        "install", new Class<?>[] { ClassLoader.class }, loader);
            }
        });
    }

    static void ready(PackageReadyParam param) {
        String name = param.getPackageName();
        String proc = activeProcess != null ? activeProcess : ProcessGate.currentProcess(name);
        int roles = ProcessGate.roles(name, proc);
        if (roles == ProcessGate.NONE) return;
        run(name, "package ready", () -> {
            switch (name) {
                case Entry.Targets.WECHAT -> {
                    if (param.isFirstPackage()) {
                        dispatch("wechat", "com.cinexaft.hypercontrol.hook.wechat.WechatHooks", "onPackageReady",
                                new Class<?>[] { ClassLoader.class, ApplicationInfo.class },
                                param.getClassLoader(), param.getApplicationInfo());
                    }
                }
                case Entry.Targets.CAMERA -> {
                    if (param.isFirstPackage()) {
                        dispatch("camera", "com.cinexaft.hypercontrol.hook.camera.CameraHooks", "install",
                                new Class<?>[] { ClassLoader.class, ApplicationInfo.class },
                                param.getClassLoader(), param.getApplicationInfo());
                    }
                }
                case Entry.Targets.SETTINGS -> dispatch(
                        "settings", "com.cinexaft.hypercontrol.hook.settings.PasskeySettingsHooks", "install",
                        new Class<?>[] { ClassLoader.class, ApplicationInfo.class },
                        param.getClassLoader(), param.getApplicationInfo());
                case Entry.Targets.SECURITY -> {
                    if ((roles & ProcessGate.SC_PASSKEY) != 0) {
                        dispatch("security", "com.cinexaft.hypercontrol.hook.security.PasskeySecurityHooks", "install",
                                new Class<?>[] { ClassLoader.class, ApplicationInfo.class },
                                param.getClassLoader(), param.getApplicationInfo());
                    }
                }
                case Entry.Targets.SCANNER -> dispatch(
                        "scanner", "com.cinexaft.hypercontrol.hook.systemframework.PasskeyScannerHooks", "install",
                        new Class<?>[] { ClassLoader.class }, param.getClassLoader());
            }
        });
    }

    private static Object afterAttach(Chain chain) throws Throwable {
        Object result = chain.proceed();
        if (!(chain.getArg(0) instanceof Context context)) return result;
        Registry app = Registry.find(context.getPackageName());
        int roles;
        synchronized (AppHooks.class) {
            if (app == null || app != host) return result;
            roles = hostRoles;
        }
        if (!run(app.pkg, "settings", () -> Entry.State.bind(context, app.pkg))) return result;
        run(app.pkg, "application attached", () -> {
            switch (app) {
                case MISHARE -> dispatch("mishare", "com.cinexaft.hypercontrol.hook.mishare.MiShareHooks",
                        "install", new Class<?>[] { Context.class }, context);
                case SYSTEM_UI -> dispatch("systemui", "com.cinexaft.hypercontrol.hook.systemui.HeadsetEffectSwitch",
                        "install", new Class<?>[] { Context.class }, context);
                case XMS -> {
                    ClassLoader loader = chain.getThisObject() instanceof Application application
                            ? application.getClassLoader() : context.getClassLoader();
                    dispatch("xms", "com.cinexaft.hypercontrol.hook.xms.XmsAuth",
                            "install", new Class<?>[] { Context.class, ClassLoader.class }, context, loader);
                }
                case SECURITY -> {
                    ClassLoader loader = chain.getThisObject() instanceof Application application
                            ? application.getClassLoader() : context.getClassLoader();
                    if ((roles & ProcessGate.SC_SIDEBAR) != 0) {
                        run(app.pkg, "sidebar", () -> dispatch(
                                "security", "com.cinexaft.hypercontrol.hook.security.SecurityHooks", "install",
                                new Class<?>[] { Context.class, ClassLoader.class }, context, loader));
                    }
                    if ((roles & ProcessGate.SC_CLIPBOARD) != 0) {
                        run(app.pkg, "clipboard", () -> dispatch(
                                "security", "com.cinexaft.hypercontrol.hook.securitycenter.SecurityCenterHooks", "install",
                                new Class<?>[] { Context.class, ClassLoader.class }, context, loader));
                    }
                }
            }
        });
        return result;
    }
}
