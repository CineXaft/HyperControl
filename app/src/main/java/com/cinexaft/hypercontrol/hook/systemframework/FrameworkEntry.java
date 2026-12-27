package com.cinexaft.hypercontrol.hook.systemframework;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.cinexaft.hypercontrol.base.Entry;
import com.cinexaft.hypercontrol.base.HookScope;
import com.cinexaft.hypercontrol.base.LiveSettings;
import com.cinexaft.hypercontrol.hook.systemframework.core.Config;
import com.cinexaft.hypercontrol.hook.systemframework.core.Engine;
import com.cinexaft.hypercontrol.hook.systemframework.core.R;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Unified system_server bootstrap: hooks SystemServer and AMS once for all framework features. */
public final class FrameworkEntry {
    private static final String TAG = "HyperControl.Framework";
    private static volatile boolean settingsBound;
    private static volatile boolean coreReady;

    private FrameworkEntry() {}

    public static void install(ClassLoader loader) {
        HookScope.run("HyperControl.Passkey", "system hooks", () -> PasskeyHooks.server(loader));
        HookScope.run("HyperControl.Core", "core", () -> Engine.install(loader));
        HookScope.run("HyperControl.Cleaner", "background cleaner", () -> DisableCleaner.install(loader));
        HookScope.run(HookScope.TAG, "FlagSecure", () -> FlagSecure.install(loader));
        HookScope.run(HookScope.TAG, "clear recents after boot", () -> ClearRecentsOnBootHook.install(loader));
        HookScope.run(HookScope.TAG, "unlimited freeform", () -> FreeformLimitHook.install(loader));
        HookScope.run(TAG, "framework lifecycle", () -> installLifecycle(loader));
    }

    private static void installLifecycle(ClassLoader loader) {
        try {
            Class<?> ams = loader.loadClass("com.android.server.am.ActivityManagerService");
            Field contextField = ams.getDeclaredField("mContext");
            contextField.setAccessible(true);
            for (Method ready : ams.getDeclaredMethods()) {
                if (!ready.getName().equals("systemReady") || ready.getReturnType() != void.class) continue;
                ready.setAccessible(true);
                HookScope.hook(ready, chain -> {
                    // Bind before systemReady so early Cleaner/pressure checks see saved preference.
                    bindEarly((Context) contextField.get(chain.getThisObject()));
                    Object result = chain.proceed();
                    bindAll((Context) contextField.get(chain.getThisObject()));
                    return result;
                });
            }
        } catch (Throwable error) {
            Log.w(TAG, "AMS.systemReady hook unavailable; deferring to SystemServer", error);
        }
        try {
            Method startOther = loader.loadClass("com.android.server.SystemServer")
                    .getDeclaredMethod("startOtherServices",
                            loader.loadClass("com.android.server.utils.TimingsTraceAndSlog"));
            startOther.setAccessible(true);
            HookScope.hook(startOther, chain -> {
                Object result = chain.proceed();
                try {
                    Context ctx = (Context) R.get(chain.getThisObject(), "mSystemContext");
                    if (ctx != null) scheduleCoreInit(ctx);
                } catch (Throwable error) {
                    Log.w(TAG, "SystemServer context unavailable", error);
                }
                return result;
            });
        } catch (Throwable error) {
            Log.w(TAG, "SystemServer.startOtherServices hook unavailable", error);
        }
    }

    private static void bindEarly(Context ctx) {
        if (ctx == null || settingsBound) return;
        try {
            LiveSettings.bind(ctx, Entry.Targets.FRAMEWORK);
            settingsBound = true;
        } catch (Throwable ignored) {
            // SettingsProvider may not be published yet; bindAll retries after systemReady.
        }
    }

    private static void bindAll(Context ctx) {
        if (ctx == null) return;
        HookScope.run(TAG, "framework settings", () -> {
            LiveSettings.bind(ctx, Entry.Targets.FRAMEWORK);
            settingsBound = true;
        });
        scheduleCoreInit(ctx);
    }

    private static void scheduleCoreInit(Context ctx) {
        if (coreReady) return;
        Handler handler = new Handler(Looper.getMainLooper());
        handler.post(new Runnable() {
            int attempts;
            @Override public void run() {
                if (coreReady) return;
                try {
                    LiveSettings.bind(ctx, Entry.Targets.FRAMEWORK);
                    settingsBound = true;
                    Config.init(ctx, handler);
                    SafeVolume.install();
                    coreReady = true;
                } catch (Throwable error) {
                    if (++attempts < 20) handler.postDelayed(this, 1500L);
                    else Log.w(TAG, "Framework config init timed out", error);
                }
            }
        });
    }
}
