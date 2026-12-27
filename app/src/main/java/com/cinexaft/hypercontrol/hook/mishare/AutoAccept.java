package com.cinexaft.hypercontrol.hook.mishare;

import android.app.Notification;
import android.app.PendingIntent;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

import com.cinexaft.hypercontrol.base.DexCache;
import com.cinexaft.hypercontrol.base.DexScanner;
import com.cinexaft.hypercontrol.base.HookScope;
import com.cinexaft.hypercontrol.base.Entry.State;

import java.lang.reflect.Method;
import java.util.LinkedHashMap;

import static com.cinexaft.hypercontrol.hook.mishare.MiShareHooks.*;

final class AutoAccept {
    static final String CACHE_KEY = "mishare.receive.v3";
    private static final String RECEIVE = "com.miui.mishare.action.RECEIVE_TASK";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    // Both notification styles can be built for one job. Only the main thread touches this map.
    private static final LinkedHashMap<String, Long> accepted = new LinkedHashMap<>();

    static void install(DexCache dex) {
        var factories = dex.methods(CACHE_KEY, new DexScanner.MethodQuery().excludeSystemPackages()
                .paramTypes("Landroid/content/Context;", "I", "Ljava/lang/String;").requireStrings(RECEIVE));
        boolean installed = false;
        for (Method factory : factories) {
            // The island builds a PendingIntent directly, the regular notification wraps it.
            Class<?> type = factory.getReturnType();
            if (type != PendingIntent.class && type != Notification.Action.class) continue;
            installed |= hook(CACHE_KEY, factory, HookScope.gated(AUTO_ACCEPT, chain -> {
                Object result = chain.proceed();
                if (chain.getArg(2) instanceof String id && !id.isBlank()) {
                    PendingIntent button = result instanceof Notification.Action a
                            ? a.actionIntent : (PendingIntent) result;
                    if (button != null && button.getCreatorUid() == Process.myUid()) {
                        // Let MiShare finish building the notification before dispatching its button.
                        MAIN.post(() -> accept(id, button));
                    }
                }
                return result;
            }));
        }
        if (!installed) Log.w(TAG, "Receive button hook not found");
    }

    private static void accept(String id, PendingIntent button) {
        if (!State.enb(AUTO_ACCEPT)) return;
        long now = SystemClock.elapsedRealtime();
        Long last = accepted.get(id);
        if (last != null && now - last < 120_000) return;
        try {
            button.send();
            accepted.put(id, now);
            if (accepted.size() > 64) accepted.remove(accepted.keySet().iterator().next());
            Log.i(TAG, "Dispatched native receive action");
        } catch (PendingIntent.CanceledException | RuntimeException error) {
            Log.w(TAG, "Receive action failed", error);
        }
    }
}
