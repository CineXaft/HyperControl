package com.cinexaft.hypercontrol.hook.wechat;

import android.app.ActivityThread;
import android.content.Context;
import android.content.pm.ApplicationInfo;

import com.cinexaft.hypercontrol.base.DexCache;
import com.cinexaft.hypercontrol.base.Entry.State;
import com.cinexaft.hypercontrol.base.Entry.Targets;
import com.cinexaft.hypercontrol.base.HookScope;

public final class WechatHooks {
    private static final String TAG = "HyperControl.WeChat";

    private static volatile boolean isWeChatProcess;
    private static boolean packageInitialized;

    private WechatHooks() {}

    public static void onModuleLoaded(String processName) {
        isWeChatProcess = Targets.WECHAT.equals(processName);
    }

    public static synchronized void onPackageReady(ClassLoader loader, ApplicationInfo info) {
        if (!isWeChatProcess || packageInitialized) {
            return;
        }
        HookScope.run(TAG, "WeChat hooks initialization", () -> {
            State.bind(createWeChatContext(), Targets.WECHAT);
            packageInitialized = true;
            HookScope.run(TAG, "Original-image setup", () -> WechatOriginalImage.install(loader));

            // The feed binder must track views from startup, even when ad hiding is off.
            try (DexCache cache = new DexCache(info, loader, false)) {
                HookScope.run(TAG, "Typing setup", () -> WechatTyping.install(cache));
                HookScope.run(TAG, "Ad-filter setup", () -> WechatAds.install(cache));
            }
        });
    }

    private static Context createWeChatContext() throws Exception {
        ActivityThread activityThread = ActivityThread.currentActivityThread();
        // Avoid emitting a direct invoke-virtual against package-private android.app.ContextImpl.
        Context systemContext = (Context) ActivityThread.class.getMethod("getSystemContext").invoke(activityThread);
        Context packageContext = systemContext.createPackageContext(Targets.WECHAT, 0);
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
}
