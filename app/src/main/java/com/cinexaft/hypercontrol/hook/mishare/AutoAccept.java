package com.cinexaft.hypercontrol.hook.mishare;

import android.app.Notification;
import android.app.PendingIntent;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

import com.cinexaft.hypercontrol.base.Entry.Hooks;
import com.cinexaft.hypercontrol.base.Entry.State;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.matchers.MethodMatcher;

import java.lang.reflect.Method;
import java.util.LinkedHashMap;

import static com.cinexaft.hypercontrol.hook.mishare.MiShareHooks.*;

final class AutoAccept {
    private static final String RECEIVE = "com.miui.mishare.action.RECEIVE_TASK";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    // Both notification styles can be built for one job. Only the main thread touches this map.
    private static final LinkedHashMap<String, Long> accepted = new LinkedHashMap<>();

    static void install(ClassLoader loader, DexKitBridge bridge) throws NoSuchMethodException {
        int count = 0;
        for (Method factory : methods(loader, bridge, new MethodMatcher()
                .paramTypes(Context.class, int.class, String.class).addEqString(RECEIVE))) {
            // The island builds a PendingIntent directly, the regular notification wraps it.
            Class<?> type = factory.getReturnType();
            if (type != PendingIntent.class && type != Notification.Action.class) continue;
            if (Hooks.install(factory, chain -> {
                Object result = chain.proceed();
                if (State.enb(AUTO_ACCEPT) && chain.getArg(2) instanceof String id && !id.isBlank()) {
                    PendingIntent button = result instanceof Notification.Action a
                            ? a.actionIntent : (PendingIntent) result;
                    if (button != null && button.getCreatorUid() == Process.myUid()) {
                        // Let MiShare finish building the notification before dispatching its button.
                        MAIN.post(() -> accept(id, button));
                    }
                }
                return result;
            }, TAG)) {
                count++;
                Log.i(TAG, "Receive button hook: " + factory);
            }
        }
        if (count == 0) throw new NoSuchMethodException("MiShare receive notification action");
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
