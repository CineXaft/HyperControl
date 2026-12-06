package com.cinexaft.hypercontrol.hook.systemframework;

import android.content.Context;
import android.provider.Settings;
import android.util.Log;
import com.cinexaft.hypercontrol.base.Entry;
import com.cinexaft.hypercontrol.base.Entry.State;
import com.cinexaft.hypercontrol.base.SettingsHook.Reflect;
import com.cinexaft.hypercontrol.hook.systemframework.core.R;
import io.github.libxposed.api.XposedInterface;
import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.HashSet;
import java.util.Set;

/** Changes threshold reads, never the initialized thresholds or the user's stream volume. */
public final class SafeVolume implements XposedInterface.Hooker {
    public static final String KEY = State.setting("system_framework_safe_volume");
    private static final String TAG = "HyperControl.Volume";
    private static final Set<Method> attached = new HashSet<>();
    private static volatile boolean bound;
    private static volatile boolean enabled;
    private static int hits;
    private static boolean installed;
    private final boolean initialization;

    private SafeVolume(boolean initialization) {
        this.initialization = initialization;
    }

    private static void bind(Object helper) {
        if (bound) return;
        try {
            Context context = (Context) R.get(helper, "mContext");
            if (context == null) throw new IllegalStateException("SoundDoseHelper.mContext is null");
            refresh(context);
        } catch (Throwable error) {
            Log.e(TAG, "CONFIG unavailable; keeping original thresholds", error);
        }
    }

    /** Called by the existing framework Config observer, including its initial boot read. */
    public static synchronized void refresh(Context context) {
        try {
            boolean updated = Settings.Global.getInt(context.getContentResolver(), KEY, 0) == 1;
            boolean changed = !bound || enabled != updated;
            enabled = updated;
            bound = true;
            if (changed) Log.i(TAG, "CONFIG enabled=" + updated
                    + "; subsequent threshold reads updated; native thresholds and user volume unchanged");
        } catch (Throwable error) {
            // Audio safety must not remain bypassed when the preference cannot be read.
            enabled = false;
            bound = false;
            Log.e(TAG, "CONFIG failed; using original thresholds", error);
        }
    }

    private static void deopt(Executable target) {
        try {
            if (!Entry.module.deoptimize(target)) {
                Log.w(TAG, "WARN deoptimization returned false: " + target);
            }
        } catch (Throwable error) {
            Log.w(TAG, "Caller deoptimization failed: " + target, error);
        }
    }

    private static synchronized void hit() {
        int count = ++hits;
        if (((count - 1) & count) == 0) {
            Log.i(TAG, "HIT safeMediaVolumeIndex(int) -> 0x7fffffff #" + count);
        }
    }

    private static void hook(Method method, boolean initialization) {
        if (attached.contains(method)) return;
        method.setAccessible(true);
        Reflect.hook(method, new SafeVolume(initialization));
        attached.add(method);
        Log.i(TAG, "HOOK " + method);
    }

    public static synchronized void install(ClassLoader loader) {
        if (installed) return;
        try {
            Class<?> helper = loader.loadClass("com.android.server.audio.SoundDoseHelper");
            Method threshold = helper.getDeclaredMethod("safeMediaVolumeIndex", int.class);
            Method initialize = helper.getDeclaredMethod("initSafeVolumes");
            if (threshold.getReturnType() != int.class || Modifier.isStatic(threshold.getModifiers())
                    || initialize.getReturnType() != void.class || Modifier.isStatic(initialize.getModifiers())) {
                throw new NoSuchMethodException("safe-volume hook signatures changed");
            }
            hook(initialize, true);
            hook(threshold, false);
            installed = true;
            // Keep initSafeVolumes/updateSafeMediaVolumeIndex entirely native: disabling immediately
            // exposes the current real thresholds, including any later regional/device recalculation.
            for (Constructor<?> constructor : helper.getDeclaredConstructors()) deopt(constructor);
            for (Method method : helper.getDeclaredMethods()) {
                if (!Modifier.isAbstract(method.getModifiers()) && !Modifier.isNative(method.getModifiers())) {
                    deopt(method);
                }
            }
            deoptAudioCallers(loader);
        } catch (Throwable error) {
            Log.e(TAG, "INSTALL failed; no startup-only cached-threshold fallback", error);
        }
    }

    private static void deoptAudioCallers(ClassLoader loader) {
        try {
            for (Method method : loader.loadClass("com.android.server.audio.AudioService").getDeclaredMethods()) {
                switch (method.getName()) {
                    case "setStreamVolume", "onSetStreamVolume", "adjustStreamVolume",
                            "adjustSuggestedStreamVolume", "onConfigureSafeMedia" -> deopt(method);
                    default -> { }
                }
            }
        } catch (Throwable error) {
            Log.w(TAG, "AudioService caller deoptimization unavailable", error);
        }
    }

    @Override
    public Object intercept(XposedInterface.Chain chain) throws Throwable {
        bind(chain.getThisObject());
        Object original = chain.proceed();
        if (!initialization && enabled && original instanceof Integer threshold && threshold >= 0) {
            hit();
            return Integer.MAX_VALUE;
        }
        return original;
    }
}
