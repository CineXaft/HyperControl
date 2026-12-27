package com.cinexaft.hypercontrol.hook.settings;

import com.cinexaft.hypercontrol.base.Entry;
import com.cinexaft.hypercontrol.base.HookScope;
import com.cinexaft.hypercontrol.base.HookScope.Chain;

import android.app.Activity;
import android.os.Bundle;
import android.os.UserManager;
import android.util.Log;

import java.lang.reflect.Method;
import java.util.List;

public final class WirelessPageHook {
    private static final String TAG = "HyperControl.Debug";
    private static final String DEVELOPMENT_PACKAGE = "com.android.settings.development.";
    private static final List<String> WIRELESS = List.of(
            Entry.DebugPages.WIRELESS, Entry.DebugPages.ADB_WIRELESS);

    private WirelessPageHook() {}

    static void install(ClassLoader loader) throws ReflectiveOperationException {
        Class<?> fragmentClass = loader.loadClass("androidx.fragment.app.Fragment");
        Class<?> fragmentManagerClass = loader.loadClass("androidx.fragment.app.FragmentManager");
        Class<?> settingsActivityClass = loader.loadClass("com.android.settings.SettingsActivity");
        Method getArguments = fragmentClass.getMethod("getArguments");
        Method getActivity = fragmentClass.getMethod("getActivity");
        Method onFragmentResumed = loader
                .loadClass(DEVELOPMENT_PACKAGE + "DeveloperOptionsActivityLifecycle$1")
                .getDeclaredMethod("onFragmentResumed", fragmentManagerClass, fragmentClass);
        if (onFragmentResumed.getReturnType() != void.class) {
            throw new NoSuchMethodException("onFragmentResumed return type");
        }
        if (!HookScope.install(onFragmentResumed, chain -> {
            if (shouldSuppressResume(chain, getArguments, getActivity, settingsActivityClass)) return null;
            return chain.proceed();
        }, TAG)) {
            Log.w(TAG, "Native debug page compatibility hook unavailable");
            return;
        }
        installWirelessDetailsHooks(loader, getArguments);
    }

    private static boolean shouldSuppressResume(Chain chain, Method getArguments,
                                               Method getActivity, Class<?> settingsActivityClass) {
        Object fragment = chain.getArg(1);
        if (chain.getArg(0) == null || fragment == null) return false;
        String name = fragment.getClass().getName();
        boolean usb = Entry.DebugPages.USB_DESTINATION.equals(name);
        if (!usb && !WIRELESS.contains(name) && !(DEVELOPMENT_PACKAGE + "AdbDeviceDetailsFragment").equals(name)) {
            return false;
        }
        String argumentKey = usb ? Entry.DebugPages.USB_ARGUMENT : Entry.DebugPages.ARGUMENT;

        try {
            Bundle arguments = (Bundle) getArguments.invoke(fragment);
            Object host = getActivity.invoke(fragment);
            if (arguments == null || !arguments.getBoolean(argumentKey, false)
                    || !(host instanceof Activity activity)
                    || !settingsActivityClass.isInstance(host)
                    || !Entry.Targets.SETTINGS.equals(activity.getPackageName())) {
                return false;
            }

            UserManager userManager = activity.getSystemService(UserManager.class);
            return userManager != null && userManager.isSystemUser() && userManager.isAdminUser()
                    && !userManager.hasUserRestriction(UserManager.DISALLOW_DEBUGGING_FEATURES);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            Log.w(TAG, "Cannot verify native debug page policy; retain native behavior", error);
            return false;
        }
    }

    private static void installWirelessDetailsHooks(ClassLoader loader, Method getArguments) {
        HookScope.run(TAG, "paired-device preference", () -> {
            Class<?> paired = loader.loadClass(DEVELOPMENT_PACKAGE + "AdbPairedDevicePreference");
            Method getExtras = paired.getMethod("getExtras");
            for (String name : WIRELESS) {
                HookScope.run(TAG, "wireless details " + name, () -> {
                    try {
                        Method launch = loader.loadClass(name).getDeclaredMethod("launchPairedDeviceDetailsFragment", paired);
                        hookDetails(launch, getArguments, getExtras);
                    } catch (ClassNotFoundException absent) {
                        Log.i(TAG, "Skipping absent wireless page: " + name);
                    }
                });
            }
        });
    }

    private static void hookDetails(Method launch, Method getArguments, Method getExtras) {
        HookScope.install(launch, chain -> {
            Bundle temporaryArguments = null;
            try {
                Object fragment = chain.getThisObject();
                Bundle arguments = (Bundle) getArguments.invoke(fragment);
                if (WIRELESS.contains(fragment.getClass().getName())
                        && arguments != null && arguments.getBoolean(Entry.DebugPages.ARGUMENT, false)) {
                    Bundle extras = (Bundle) getExtras.invoke(chain.getArg(0));
                    if (extras != null && !extras.containsKey(Entry.DebugPages.ARGUMENT)) {
                        temporaryArguments = extras;
                        extras.putBoolean(Entry.DebugPages.ARGUMENT, true);
                    }
                }
            } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
                Log.w(TAG, "Cannot propagate wireless details arguments", error);
            }

            try {
                return chain.proceed();
            } finally {
                if (temporaryArguments != null) temporaryArguments.remove(Entry.DebugPages.ARGUMENT);
            }
        }, TAG);
    }
}
