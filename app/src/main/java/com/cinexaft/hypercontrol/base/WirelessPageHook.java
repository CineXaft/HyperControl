package com.cinexaft.hypercontrol.base;

import android.app.Activity;
import android.content.Context;
import android.os.Bundle;
import android.os.UserManager;
import android.util.Log;

import java.lang.reflect.Method;

import io.github.libxposed.api.XposedInterface.Chain;

public final class WirelessPageHook {
    public static final String ARGUMENT = "com.cinexaft.hypercontrol.WIRELESS_PAGE";
    public static final String USB_ARGUMENT = "com.cinexaft.hypercontrol.USB_DEFAULT_PAGE";
    public static final String USB_DESTINATION =
            "com.android.settings.connecteddevice.usb.UsbDefaultFragment";

    private static final String TAG = "HyperControl.Debug";
    private static final String DEVELOPMENT_PACKAGE = "com.android.settings.development.";

    private WirelessPageHook() {}

    static void install(ClassLoader loader) {
        try {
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

            boolean lifecycleHooked = Entry.Hooks.install(onFragmentResumed, chain -> {
                if (shouldSuppressResume(chain, getArguments, getActivity, settingsActivityClass)) {
                    return null;
                }
                return chain.proceed();
            }, TAG);
            if (!lifecycleHooked) {
                Log.w(TAG, "Native debug page compatibility hook unavailable");
                return;
            }

            installWirelessDetailsHooks(loader, getArguments);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            Log.w(TAG, "Native developer lifecycle callback unavailable", error);
        }
    }

    private static boolean shouldSuppressResume(Chain chain, Method getArguments,
                                               Method getActivity, Class<?> settingsActivityClass) {
        Object fragment = chain.getArg(1);
        if (chain.getArg(0) == null || fragment == null || !isProtectedDebugPage(
                fragment.getClass().getName())) {
            return false;
        }

        try {
            Bundle arguments = (Bundle) getArguments.invoke(fragment);
            Object host = getActivity.invoke(fragment);
            String argumentKey = USB_DESTINATION.equals(fragment.getClass().getName())
                    ? USB_ARGUMENT : ARGUMENT;
            if (arguments == null || !arguments.getBoolean(argumentKey, false)
                    || !(host instanceof Activity activity)
                    || !settingsActivityClass.isInstance(host)
                    || !Entry.Targets.SETTINGS.equals(activity.getPackageName())) {
                return false;
            }

            Context context = activity;
            UserManager userManager = context.getSystemService(UserManager.class);
            return userManager != null && userManager.isSystemUser() && userManager.isAdminUser()
                    && !userManager.hasUserRestriction(UserManager.DISALLOW_DEBUGGING_FEATURES);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            Log.w(TAG, "Cannot verify native debug page policy; retain native behavior", error);
            return false;
        }
    }

    private static void installWirelessDetailsHooks(ClassLoader loader, Method getArguments) {
        String[] fragmentNames = {"WirelessDebuggingFragment", "AdbWirelessDebuggingFragment"};
        for (String fragmentName : fragmentNames) {
            installWirelessDetailsHook(loader, getArguments, fragmentName);
        }
    }

    private static void installWirelessDetailsHook(ClassLoader loader, Method getArguments,
                                                   String fragmentName) {
        try {
            Class<?> pairedDevicePreference = loader
                    .loadClass(DEVELOPMENT_PACKAGE + "AdbPairedDevicePreference");
            Method getExtras = pairedDevicePreference.getMethod("getExtras");
            Method launchDetails = loader.loadClass(DEVELOPMENT_PACKAGE + fragmentName)
                    .getDeclaredMethod("launchPairedDeviceDetailsFragment", pairedDevicePreference);

            Entry.Hooks.install(launchDetails, chain -> {
                Bundle temporaryArguments = null;
                try {
                    Object fragment = chain.getThisObject();
                    Bundle arguments = (Bundle) getArguments.invoke(fragment);
                    if (isWirelessFragment(fragment.getClass().getName())
                            && arguments != null && arguments.getBoolean(ARGUMENT, false)) {
                        Bundle extras = (Bundle) getExtras.invoke(chain.getArg(0));
                        if (extras != null && !extras.containsKey(ARGUMENT)) {
                            temporaryArguments = extras;
                            extras.putBoolean(ARGUMENT, true);
                        }
                    }
                } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
                    Log.w(TAG, "Cannot propagate wireless details arguments", error);
                }

                try {
                    return chain.proceed();
                } finally {
                    if (temporaryArguments != null) temporaryArguments.remove(ARGUMENT);
                }
            }, TAG);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            Log.d(TAG, "Wireless details route unavailable: " + fragmentName);
        }
    }

    private static boolean isProtectedDebugPage(String className) {
        return isWirelessFragment(className)
                || (DEVELOPMENT_PACKAGE + "AdbDeviceDetailsFragment").equals(className)
                || USB_DESTINATION.equals(className);
    }

    private static boolean isWirelessFragment(String className) {
        return (DEVELOPMENT_PACKAGE + "WirelessDebuggingFragment").equals(className)
                || (DEVELOPMENT_PACKAGE + "AdbWirelessDebuggingFragment").equals(className);
    }
}
