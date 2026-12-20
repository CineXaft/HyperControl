package com.cinexaft.hypercontrol.hook.wechat;

import android.app.ActivityThread;
import android.content.Context;
import android.util.Log;

import com.cinexaft.hypercontrol.base.Entry;
import com.cinexaft.hypercontrol.base.Entry.State;
import com.cinexaft.hypercontrol.base.Entry.Targets;

import org.luckypray.dexkit.DexKitBridge;

import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam;

public final class WechatHooks {
    private static final String TAG = "HyperControl.WeChat";

    private static volatile boolean isWeChatProcess;
    private static boolean packageInitialized;

    private WechatHooks() {}

    public static void onModuleLoaded(String processName) {
        isWeChatProcess = Targets.WECHAT.equals(processName);
    }

    public static synchronized void onPackageReady(PackageReadyParam parameter) {
        if (!isWeChatProcess || packageInitialized
                || !Targets.WECHAT.equals(parameter.getPackageName())
                || !parameter.isFirstPackage()) {
            return;
        }
        try {
            State.bind(createWeChatContext(), Targets.WECHAT);
            packageInitialized = true;
            ClassLoader loader = parameter.getClassLoader();
            try {
                WechatOriginalImage.install(loader);
            } catch (Throwable error) {
                Log.e(TAG, "Original-image setup failed", error);
            }

            installTypingAndAds(loader);
        } catch (Throwable error) {
            Log.e(TAG, "WeChat hooks initialization failed", error);
        }
    }

    private static Context createWeChatContext() throws Exception {
        ActivityThread activityThread = ActivityThread.currentActivityThread();
        Context packageContext = activityThread.getSystemContext()
                .createPackageContext(Targets.WECHAT, 0);
        Class<?> contextImplClass = Class.forName("android.app.ContextImpl");
        var packageInfoField = contextImplClass.getDeclaredField("mPackageInfo");
        packageInfoField.setAccessible(true);
        var createContextMethod = contextImplClass.getDeclaredMethod(
                "createAppContext", ActivityThread.class, packageInfoField.getType());
        createContextMethod.setAccessible(true);
        Context context = (Context) createContextMethod.invoke(
                null, activityThread, packageInfoField.get(packageContext));
        String attributionPackage = context.getAttributionSource().getPackageName();
        if (!Targets.WECHAT.equals(attributionPackage)) {
            throw new IllegalStateException("Unexpected settings attribution: " + attributionPackage);
        }
        return context;
    }

    private static void installTypingAndAds(ClassLoader loader) {
        // The feed binder must track views from startup, even when ad hiding is off.
        try {
            Entry.loadDK();
            try (DexKitBridge bridge = DexKitBridge.create(loader, false)) {
                try {
                    WechatTyping.install(bridge, loader);
                } catch (Throwable error) {
                    Log.e(TAG, "Typing setup failed", error);
                }
                try {
                    WechatAds.install(bridge, loader);
                } catch (Throwable error) {
                    Log.e(TAG, "Ad-filter setup failed", error);
                }
            }
        } catch (Throwable error) {
            Log.e(TAG, "WeChat DexKit hooks initialization failed", error);
        }
    }
}
