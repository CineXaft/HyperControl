package com.cinexaft.hypercontrol.hook.settings;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.res.Resources;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Log;

import com.cinexaft.hypercontrol.base.DexHostLoader;
import com.cinexaft.hypercontrol.base.Entry.Targets;
import com.cinexaft.hypercontrol.base.HookScope;
import com.cinexaft.hypercontrol.base.HookScope.Chain;
import com.cinexaft.hypercontrol.base.HookScope.HookHandle;
import com.cinexaft.hypercontrol.base.ModuleStrings;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

/** Settings entry injection with cached Header fields and lazy UI DEX loading on first click. */
public final class SettingsHooks {
    private static final String ENTRY_KEY = "hypercontrol_entry";
    private static final String ENTRY_TAG = "HyperControl.Entry";

    public static final String SCREEN = ModuleStrings.SETTINGS_PAGE;

    private static boolean isScreen(Object name) {
        return SCREEN.equals(name) || "com.cinexaft.hypercontrol.base.NativeScreen".equals(name);
    }

    private static volatile Method showPage;
    private static volatile ClassLoader settingsLoader;
    private static volatile Class<?> screenClass;
    private static volatile HeaderFields headerFields;
    private static volatile int cachedDeviceHeaderId = -1;
    private static volatile int cachedIconRes = -1;
    private static volatile String cachedLabel;
    private static volatile ApplicationInfo cachedModuleInfo;

    private static final class HeaderFields {
        final Constructor<?> ctor;
        final Field key, id, fragment, groupId, iconRes, title, breadCrumbTitle, fragmentArguments, extras;

        HeaderFields(Class<?> type) throws ReflectiveOperationException {
            ctor = type.getDeclaredConstructor();
            ctor.setAccessible(true);
            key = field(type, "key");
            id = field(type, "id");
            fragment = field(type, "fragment");
            groupId = field(type, "groupId");
            iconRes = field(type, "iconRes");
            title = field(type, "title");
            breadCrumbTitle = field(type, "breadCrumbTitle");
            fragmentArguments = field(type, "fragmentArguments");
            extras = field(type, "extras");
        }

        private static Field field(Class<?> type, String name) throws NoSuchFieldException {
            for (Class<?> cur = type; cur != null; cur = cur.getSuperclass()) {
                try {
                    Field f = cur.getDeclaredField(name);
                    f.setAccessible(true);
                    return f;
                } catch (NoSuchFieldException ignored) {}
            }
            throw new NoSuchFieldException(type.getName() + "#" + name);
        }
    }

    private SettingsHooks() {}

    public static void install(ClassLoader loader) {
        HookScope.hook(loader, Targets.SETTINGS + ".display.ScreenEffectFragment",
                "isSupportSimplifiedColormode", boolean.class, HookScope.override(25, false));
    }

    public static void installEntry(ClassLoader loader) throws ReflectiveOperationException {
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
            fragmentFactoryHook = HookScope.hook(loadFragment, chain ->
                    isScreen(chain.getArg(1)) ? loadScreenClass(null) : chain.proceed());
            switchHook = HookScope.hook(switchFragment, chain -> {
                if (!isScreen(chain.getArg(0))) return chain.proceed();
                loadScreenClass(null);
                showPage.invoke(null, chain.getThisObject(), chain.getArg(1), chain.getArg(4));
                return null;
            });
            HookScope.hook(updateHeaders, SettingsHooks::afterUpdateHeaders);
        } catch (Throwable error) {
            unhook(switchHook, error);
            unhook(fragmentFactoryHook, error);
            throw error;
        }

        HookScope.run(ENTRY_TAG, "wireless page", () -> WirelessPageHook.install(loader));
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
        if (headers.isEmpty()) return;
        Resources resources = context.getResources();
        int deviceHeaderId = cachedDeviceHeaderId;
        if (deviceHeaderId == -1) {
            deviceHeaderId = resources.getIdentifier("my_device", "id", Targets.SETTINGS);
            cachedDeviceHeaderId = deviceHeaderId;
        }
        HeaderFields fields = headerFields;
        if (fields == null) {
            fields = new HeaderFields(headers.get(0).getClass());
            headerFields = fields;
        }
        int deviceHeaderIndex = -1;

        for (int index = 0; index < headers.size(); index++) {
            Object header = headers.get(index);
            if (TextUtils.equals(ENTRY_KEY, (CharSequence) fields.key.get(header))) return;

            if (deviceHeaderIndex >= 0) continue;
            if ((deviceHeaderId != 0 && fields.id.getLong(header) == deviceHeaderId)
                    || "com.android.settings.device.MiuiMyDeviceSettings".equals(fields.fragment.get(header))) {
                deviceHeaderIndex = index;
            }
        }

        if (deviceHeaderIndex < 0) {
            Log.w(ENTRY_TAG, "My device header not found; skip insertion");
            return;
        }
        insertEntry(context, headers, deviceHeaderIndex, resources, fields);
    }

    private static void insertEntry(Context context, List<?> headers, int deviceHeaderIndex,
                                    Resources resources, HeaderFields fields) throws Throwable {
        Object deviceHeader = headers.get(deviceHeaderIndex);
        int iconResource = cachedIconRes;
        if (iconResource == -1) {
            iconResource = resources.getIdentifier("dynamic_item_icon", "drawable", Targets.SETTINGS);
            if (iconResource == 0) {
                Field iconField = settingsLoader.loadClass("com.android.settings.R$drawable")
                        .getDeclaredField("dynamic_item_icon");
                iconField.setAccessible(true);
                iconResource = iconField.getInt(null);
            }
            cachedIconRes = iconResource;
        }
        if (iconResource == 0) {
            Log.w(ENTRY_TAG, "dynamic_item_icon not found; skip insertion");
            return;
        }

        String label = cachedLabel;
        if (label == null) {
            var packageManager = context.getPackageManager();
            ApplicationInfo moduleInfo = packageManager.getApplicationInfo(ModuleStrings.MODULE, 0);
            cachedModuleInfo = moduleInfo;
            label = packageManager.getApplicationLabel(moduleInfo).toString();
            cachedLabel = label;
        }

        // Never load ui.dex during header insertion; load lazily only when user opens HyperControl.
        Object entry = fields.ctor.newInstance();
        fields.groupId.setInt(entry, fields.groupId.getInt(deviceHeader));
        fields.iconRes.setInt(entry, iconResource);
        fields.key.set(entry, ENTRY_KEY);
        fields.title.set(entry, label);
        fields.breadCrumbTitle.set(entry, label);
        fields.fragment.set(entry, SCREEN);

        Bundle arguments = new Bundle();
        arguments.putString("title", label);
        fields.fragmentArguments.set(entry, arguments);
        fields.extras.set(entry, new Bundle());
        fields.id.setLong(entry, 1213809409L);

        @SuppressWarnings("unchecked")
        List<Object> mutableHeaders = (List<Object>) headers;
        mutableHeaders.add(deviceHeaderIndex + 1, entry);
    }

    private static synchronized Class<?> loadScreenClass(ApplicationInfo moduleInfo) throws Throwable {
        if (screenClass != null) return screenClass;

        if (moduleInfo == null) moduleInfo = cachedModuleInfo;
        if (moduleInfo == null) {
            Context application = android.app.ActivityThread.currentApplication();
            moduleInfo = application.getPackageManager().getApplicationInfo(ModuleStrings.MODULE, 0);
            cachedModuleInfo = moduleInfo;
        }

        ClassLoader moduleLoader = DexHostLoader.loadUi(moduleInfo, settingsLoader);
        Class<?> bridge = moduleLoader.loadClass(ModuleStrings.MODULE + ".ui.PageBridge");
        showPage = bridge.getMethod("show", android.app.Activity.class, Bundle.class, CharSequence.class);
        Class<?> resolvedScreen = moduleLoader.loadClass(SCREEN);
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
            HookScope.log(error);
        }
        return result;
    }
}
