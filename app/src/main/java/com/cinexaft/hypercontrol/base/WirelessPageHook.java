package com.cinexaft.hypercontrol.base;

import android.app.Activity;
import android.os.Bundle;
import android.os.UserManager;
import android.util.Log;
import java.lang.reflect.Method;

/** Exempts only selected module-launched native pages from MIUI's developer-master exit. */
public final class WirelessPageHook {
    // Routing metadata, not an authorization token. Policy is independently checked below.
    public static final String ARGUMENT = "com.cinexaft.hypercontrol.WIRELESS_PAGE";
    public static final String USB_ARGUMENT = "com.cinexaft.hypercontrol.USB_DEFAULT_PAGE";
    public static final String USB_DESTINATION = "com.android.settings.connecteddevice.usb.UsbDefaultFragment";
    private static final String TAG = "HyperControl.Debug";
    private static final String DEVELOPMENT = "com.android.settings.development.";

    private WirelessPageHook() { }

    static void install(ClassLoader loader) {
        try {
            Class<?> fragment = loader.loadClass("androidx.fragment.app.Fragment");
            Class<?> manager = loader.loadClass("androidx.fragment.app.FragmentManager");
            Class<?> settings = loader.loadClass("com.android.settings.SettingsActivity");
            Method arguments = fragment.getMethod("getArguments");
            Method activity = fragment.getMethod("getActivity");
            Method resumed = loader.loadClass(DEVELOPMENT + "DeveloperOptionsActivityLifecycle$1")
                    .getDeclaredMethod("onFragmentResumed", manager, fragment);
            if (resumed.getReturnType() != void.class) throw new NoSuchMethodException("onFragmentResumed return type");
            // This ROM callback only checks the developer master and pops/finishes the page.
            // Never hook Activity.finish() or replace the global developer-enabled predicate.
            if (!Entry.Hooks.install(resumed, chain -> {
                Object page = chain.getArg(1);
                boolean exempt = false;
                try {
                    if (chain.getArg(0) != null && page != null && isAllowedPage(page.getClass().getName())) {
                        Bundle args = (Bundle) arguments.invoke(page);
                        Object host = activity.invoke(page);
                        String marker = USB_DESTINATION.equals(page.getClass().getName()) ? USB_ARGUMENT : ARGUMENT;
                        if (args != null && args.getBoolean(marker, false)
                                && settings.isInstance(host) && host instanceof Activity context
                                && Entry.Targets.SETTINGS.equals(context.getPackageName())) {
                            UserManager users = context.getSystemService(UserManager.class);
                            exempt = users != null && users.isSystemUser() && users.isAdminUser()
                                    && !users.hasUserRestriction(UserManager.DISALLOW_DEBUGGING_FEATURES);
                        }
                    }
                } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
                    Log.w(TAG, "Cannot verify native debug page policy; retain native behavior", error);
                }
                // All unrelated pages, missing arguments, and denied/unknown policies retain the callback.
                return exempt ? null : chain.proceed();
            }, TAG)) {
                Log.w(TAG, "Native debug page compatibility hook unavailable");
                return;
            }
            installDetailsPropagation(loader, arguments);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            // Optional compatibility must not break the module's main Settings entry.
            Log.w(TAG, "Native developer lifecycle callback unavailable", error);
        }
    }

    private static void installDetailsPropagation(ClassLoader loader, Method arguments) {
        for (String name : new String[]{"WirelessDebuggingFragment", "AdbWirelessDebuggingFragment"}) {
            try {
                Class<?> preference = loader.loadClass(DEVELOPMENT + "AdbPairedDevicePreference");
                Method extras = preference.getMethod("getExtras");
                Method launch = loader.loadClass(DEVELOPMENT + name)
                        .getDeclaredMethod("launchPairedDeviceDetailsFragment", preference);
                Entry.Hooks.install(launch, chain -> {
                    Bundle inherited = null;
                    try {
                        Object page = chain.getThisObject();
                        Bundle args = (Bundle) arguments.invoke(page);
                        if (isWirelessPage(page.getClass().getName()) && args != null && args.getBoolean(ARGUMENT, false)) {
                            Bundle target = (Bundle) extras.invoke(chain.getArg(0));
                            if (target != null && !target.containsKey(ARGUMENT)) {
                                inherited = target;
                                target.putBoolean(ARGUMENT, true);
                            }
                        }
                    } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
                        Log.w(TAG, "Cannot propagate wireless details arguments", error);
                    }
                    try {
                        // Keep native device extras, result listener and authorization untouched.
                        return chain.proceed();
                    } finally {
                        // startActivity transmits the Bundle synchronously; don't mark the reused preference.
                        if (inherited != null) inherited.remove(ARGUMENT);
                    }
                }, TAG);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
                Log.d(TAG, "Wireless details route unavailable: " + name);
            }
        }
    }

    private static boolean isAllowedPage(String name) {
        return isWirelessPage(name) || (DEVELOPMENT + "AdbDeviceDetailsFragment").equals(name)
                || USB_DESTINATION.equals(name);
    }

    private static boolean isWirelessPage(String name) {
        return (DEVELOPMENT + "WirelessDebuggingFragment").equals(name)
                || (DEVELOPMENT + "AdbWirelessDebuggingFragment").equals(name);
    }
}

