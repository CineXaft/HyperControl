package com.cinexaft.hypercontrol.hook.securitycenter;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.widget.Toast;

import com.cinexaft.hypercontrol.base.DexCache;
import com.cinexaft.hypercontrol.base.DexScanner;
import com.cinexaft.hypercontrol.base.Entry.State;
import com.cinexaft.hypercontrol.base.HookScope;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class SecurityCenterHooks {
    private static final String TAG = "HyperControl.SecurityCenter";
    private static final String CACHE_KEY = "clipboard.v2";
    private static final int CLIPBOARD_NOTICE = 26;
    private static final int READ_CLIPBOARD = 1;
    private static final String TOAST_ANCHOR = "showToastInternal  for ";
    private static final String READ_NOTICE_RESOURCE = "overlay_read_clip_toast";

    private SecurityCenterHooks() {}

    public static void install(Context context, ClassLoader loader) {
        Context application = context.getApplicationContext();
        if (application == null) application = context;
        ApplicationInfo info = application.getApplicationInfo();
        if (info == null || info.sourceDir == null) return;

        DexCache.Result cached;
        try (DexCache cache = new DexCache(info, loader, true)) {
            cached = cache.peek(CACHE_KEY);
        }
        if (cached != null) {
            if (cached.classes.size() == 1) {
                installClipboardNotice(cached.classes.get(0));
            }
            return;
        }
        HookScope.background("HC-DexScan", TAG, "Clipboard notice", () -> {
            Class<?> owner;
            try (DexCache cache = new DexCache(info, loader, true)) {
                owner = cache.owner(CACHE_KEY, true, scanner -> {
                    List<DexScanner.MethodSpec> hits = scanner.findMethods(
                            new DexScanner.MethodQuery().requireStrings(TOAST_ANCHOR)
                    );
                    Set<String> descriptors = new HashSet<>();
                    for (DexScanner.MethodSpec hit : hits) {
                        descriptors.add(hit.classDescriptor);
                    }
                    if (descriptors.size() != 1) return DexCache.Result.EMPTY;
                    String ownerDesc = descriptors.iterator().next();
                    Class<?> ownerClass = loader.loadClass(DexScanner.descriptorToClassName(ownerDesc));
                    return new DexCache.Result(Collections.singletonList(ownerClass), Collections.emptyList(), Collections.emptyList());
                });
            }
            if (owner != null) installClipboardNotice(owner);
        });
    }

    private static void installClipboardNotice(Class<?> owner) {
        Method targetMethod = null;
        int methodHits = 0;
        for (Method candidate : owner.getDeclaredMethods()) {
            Class<?>[] params = candidate.getParameterTypes();
            if (candidate.getReturnType() == View.class
                    && params.length == 2
                    && params[0] == String.class
                    && params[1] == int.class) {
                targetMethod = candidate;
                methodHits++;
            }
        }
        Field contextField = null;
        int fieldHits = 0;
        for (Field candidate : owner.getDeclaredFields()) {
            if (candidate.getType() == Context.class) {
                contextField = candidate;
                fieldHits++;
            }
        }
        if (methodHits != 1 || fieldHits != 1) {
            Log.w(TAG, "Clipboard overlay shape changed: " + owner.getName());
            return;
        }
        contextField.setAccessible(true);
        ClipboardNotice notice = new ClipboardNotice(contextField);
        HookScope.install(targetMethod, chain -> {
            Object arg1 = chain.getArg(1);
            Object arg0 = chain.getArg(0);
            boolean replaced = State.enb(CLIPBOARD_NOTICE)
                    && Integer.valueOf(READ_CLIPBOARD).equals(arg1)
                    && notice.enqueue(chain.getThisObject(), arg0 instanceof String source ? source : null);
            return replaced ? null : chain.proceed();
        });
    }

    private static final class ClipboardNotice {
        private final Field contextField;
        private final Handler main = new Handler(Looper.getMainLooper());
        private volatile int messageId = -1;

        ClipboardNotice(Field contextField) {
            this.contextField = contextField;
        }

        boolean enqueue(Object owner, String source) {
            if (source == null || source.isBlank()) return false;
            try {
                Object rawContext = contextField.get(owner);
                if (!(rawContext instanceof Context context)) return false;
                String text = message(context, source);
                return main.post(() -> {
                    try {
                        Toast.makeText(context, text, Toast.LENGTH_SHORT).show();
                    } catch (Throwable error) {
                        Log.w(TAG, "Cannot display clipboard notice", error);
                    }
                });
            } catch (Throwable error) {
                Log.w(TAG, "Using native clipboard notice", error);
                return false;
            }
        }

        private String message(Context context, String source) {
            String label = source;
            try {
                PackageManager manager = context.getPackageManager();
                label = manager.getApplicationInfo(source, 0).loadLabel(manager).toString();
            } catch (Throwable ignored) {
            }
            // Only the resource ID is stable across locale changes and package updates.
            int id = messageId;
            if (id == -1) {
                id = context.getResources().getIdentifier(READ_NOTICE_RESOURCE, "string", context.getPackageName());
                messageId = id;
            }
            if (id == 0) return label;
            try {
                return context.getString(id, label);
            } catch (Throwable ignored) {
                return label;
            }
        }
    }
}
