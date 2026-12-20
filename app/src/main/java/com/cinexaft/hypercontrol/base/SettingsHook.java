package com.cinexaft.hypercontrol.base;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.res.Resources;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Log;

import com.cinexaft.hypercontrol.base.Entry.Targets;
import com.cinexaft.hypercontrol.hook.systemframework.core.R;

import java.lang.reflect.Method;
import java.util.List;

import io.github.libxposed.api.XposedInterface.Chain;
import io.github.libxposed.api.XposedInterface.ExceptionMode;
import io.github.libxposed.api.XposedInterface.HookHandle;
import io.github.libxposed.api.XposedInterface.Hooker;

public final class SettingsHook {
    private static final String MODULE_PACKAGE = "com.cinexaft.hypercontrol";
    private static final String ENTRY_KEY = "hypercontrol_entry";
    private static final String ENTRY_TAG = "HyperControl.Entry";
    private static final String TAG = "HyperControl";

    static final String SCREEN = "com.cinexaft.hypercontrol.base.NativeScreen";

    private static volatile Method showPage;
    private static volatile ClassLoader settingsLoader;
    private static volatile Class<?> screenClass;

    private SettingsHook() {}

    public static void install(ClassLoader loader) throws ReflectiveOperationException {
        Method updateHeaders = loader.loadClass("com.android.settings.MiuiSettings")
                .getDeclaredMethod("updateHeaderList", List.class);
        Method switchFragment = loader.loadClass("com.android.settings.SettingsActivity")
                .getDeclaredMethod("switchToFragment", String.class, Bundle.class,
                        boolean.class, int.class, CharSequence.class);
        Method loadFragment = loader.loadClass("androidx.fragment.app.FragmentFactory")
                .getDeclaredMethod("loadFragmentClass", ClassLoader.class, String.class);

        settingsLoader = loader;
        HookHandle fragmentFactoryHook = null;
        HookHandle switchHook = null;
        try {
            fragmentFactoryHook = Reflect.hook(loadFragment, chain ->
                    SCREEN.equals(chain.getArg(1)) ? loadScreenClass() : chain.proceed());
            switchHook = Reflect.hook(switchFragment, chain -> {
                if (!SCREEN.equals(chain.getArg(0))) return chain.proceed();
                loadScreenClass();
                showPage.invoke(null, chain.getThisObject(), chain.getArg(1), chain.getArg(4));
                return null;
            });
            Reflect.hook(updateHeaders, SettingsHook::afterUpdateHeaders);
        } catch (Throwable error) {
            unhook(switchHook, error);
            unhook(fragmentFactoryHook, error);
            throw error;
        }

        WirelessPageHook.install(loader);
    }

    private static void unhook(HookHandle handle, Throwable cause) {
        if (handle == null) return;
        try {
            handle.unhook();
        } catch (Throwable unhookError) {
            if (unhookError != cause) cause.addSuppressed(unhookError);
        }
    }

    private static void addEntry(Context context, List<?> headers) throws Throwable {
        Resources resources = context.getResources();
        int deviceHeaderId = resources.getIdentifier("my_device", "id", Targets.SETTINGS);
        Object deviceHeader = null;
        int deviceHeaderIndex = -1;

        for (int index = 0; index < headers.size(); index++) {
            Object header = headers.get(index);
            if (TextUtils.equals(ENTRY_KEY, (CharSequence) R.get(header, "key"))) return;

            boolean matchesResource = deviceHeaderId != 0
                    && R.getF(header.getClass(), "id").getLong(header) == deviceHeaderId;
            boolean matchesFragment = "com.android.settings.device.MiuiMyDeviceSettings"
                    .equals(R.get(header, "fragment"));
            if (deviceHeader == null && (matchesResource || matchesFragment)) {
                deviceHeader = header;
                deviceHeaderIndex = index;
            }
        }

        if (deviceHeader == null) {
            Log.w(ENTRY_TAG, "My device header not found; skip insertion");
            return;
        }
        insertEntry(context, headers, deviceHeaderIndex, deviceHeader, resources);
    }

    private static void insertEntry(Context context, List<?> headers, int deviceHeaderIndex,
                                    Object deviceHeader, Resources resources) throws Throwable {
        int iconResource = resources.getIdentifier("dynamic_item_icon", "drawable", Targets.SETTINGS);
        if (iconResource == 0) {
            var iconField = settingsLoader.loadClass("com.android.settings.R$drawable")
                    .getDeclaredField("dynamic_item_icon");
            iconField.setAccessible(true);
            iconResource = iconField.getInt(null);
            if (iconResource == 0) {
                Log.w(ENTRY_TAG, "dynamic_item_icon not found; skip insertion");
                return;
            }
        }

        var packageManager = context.getPackageManager();
        ApplicationInfo moduleInfo = packageManager.getApplicationInfo(MODULE_PACKAGE, 0);
        loadScreenClass(moduleInfo);

        Class<?> headerType = deviceHeader.getClass();
        Object entry = headerType.getDeclaredConstructor().newInstance();
        R.getF(headerType, "groupId").setInt(entry,
                R.getF(headerType, "groupId").getInt(deviceHeader));
        R.getF(headerType, "iconRes").setInt(entry, iconResource);

        String label = packageManager.getApplicationLabel(moduleInfo).toString();
        R.set(entry, "key", ENTRY_KEY);
        R.set(entry, "title", label);
        R.set(entry, "breadCrumbTitle", label);
        R.set(entry, "fragment", SCREEN);

        Bundle arguments = new Bundle();
        arguments.putString("title", label);
        R.set(entry, "fragmentArguments", arguments);
        R.set(entry, "extras", new Bundle());
        R.getF(headerType, "id").setLong(entry, 1213809409L);

        @SuppressWarnings("unchecked")
        List<Object> mutableHeaders = (List<Object>) headers;
        mutableHeaders.add(deviceHeaderIndex + 1, entry);
    }

    private static Class<?> loadScreenClass() throws Throwable {
        return loadScreenClass(null);
    }

    private static synchronized Class<?> loadScreenClass(ApplicationInfo moduleInfo) throws Throwable {
        if (screenClass != null) return screenClass;

        ClassLoader hostLoader = settingsLoader;
        if (moduleInfo == null) {
            Context application = android.app.ActivityThread.currentApplication();
            moduleInfo = application.getPackageManager().getApplicationInfo(MODULE_PACKAGE, 0);
        }

        ClassLoader moduleLoader = new dalvik.system.PathClassLoader(moduleInfo.sourceDir, hostLoader);
        Class<?> bridge = moduleLoader.loadClass("com.cinexaft.hypercontrol.base.PageBridge");
        Method bridgeMethod = bridge.getMethod("show", android.app.Activity.class,
                Bundle.class, CharSequence.class);
        Class<?> resolvedScreen = moduleLoader.loadClass(SCREEN);

        showPage = bridgeMethod;
        screenClass = resolvedScreen;
        return resolvedScreen;
    }

    private static Object afterUpdateHeaders(Chain chain) throws Throwable {
        Object result = chain.proceed();
        try {
            if (chain.getThisObject() instanceof Context context
                    && chain.getArg(0) instanceof List<?> headers) {
                addEntry(context, headers);
            }
        } catch (Throwable error) {
            Reflect.log(error);
        }
        return result;
    }

    public static final class Reflect {
        private Reflect() {}

        public static HookHandle linkH(java.lang.reflect.Executable target, Hooker hook,
                                       ExceptionMode exceptionMode) {
            return Entry.mod.hook(target).setExceptionMode(exceptionMode).intercept(hook);
        }

        public static HookHandle hook(Method method, Hooker hook) {
            return linkH(method, hook, ExceptionMode.PROTECTIVE);
        }

        public static void log(Throwable error) {
            Log.e(TAG, "Hook error", error);
        }
    }
}
