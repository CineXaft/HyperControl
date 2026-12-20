package com.cinexaft.hypercontrol.hook.mishare;

import android.content.Context;
import android.util.Log;

import com.cinexaft.hypercontrol.base.Entry;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

public final class MiShareHooks {
    public static final int KEEP_VISIBLE = 29, OPEN_WITH_MT = 30, AUTO_ACCEPT = 34,
            APK_WITH_MT = 40, UNLOCK_TURBO = 41;
    static final String TAG = "HyperControl.MiShare";
    private static boolean installed;

    private MiShareHooks() {}

    public static synchronized void install(Context context) {
        if (installed) return;
        Entry.loadDK();
        ClassLoader loader = context.getClassLoader();
        try (DexKitBridge bridge = DexKitBridge.create(loader, false)) {
            installed = true;
            try {
                KeepVisible.install(context, loader, bridge);
            } catch (Throwable error) {
                Log.w(TAG, "Everyone hook unavailable", error);
            }
            try {
                TurboMode.install(loader, bridge);
            } catch (Throwable error) {
                Log.w(TAG, "Turbo support hook unavailable", error);
            }
            try {
                OpenWithMt.install(loader, bridge);
            } catch (Throwable error) {
                Log.w(TAG, "Received-file hook unavailable", error);
            }
            try {
                AutoAccept.install(loader, bridge);
            } catch (Throwable error) {
                Log.w(TAG, "Auto-accept hook unavailable", error);
            }
        }
    }

    static List<MethodData> findMethods(DexKitBridge bridge, MethodMatcher matcher) {
        return bridge.findMethod(new FindMethod()
                .excludePackages("android", "androidx", "java", "javax", "kotlin", "kotlinx", "dalvik", "libcore")
                .matcher(matcher));
    }

    static List<Method> methods(ClassLoader loader, DexKitBridge bridge, MethodMatcher matcher) {
        List<Method> result = new ArrayList<>();
        for (MethodData data : findMethods(bridge, matcher)) {
            try {
                Method method = data.getMethodInstance(loader);
                if (!result.contains(method)) result.add(method);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
                // Optional classes referenced by a candidate may be absent on another version.
            }
        }
        return result;
    }

    static Field field(Class<?> owner, String name) throws NoSuchFieldException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}
