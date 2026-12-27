package com.cinexaft.hypercontrol.hook.systemframework;

import android.annotation.SuppressLint;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.util.Log;

import com.cinexaft.hypercontrol.base.Entry;
import com.cinexaft.hypercontrol.base.HookScope;
import com.cinexaft.hypercontrol.base.HookScope.Hooker;
import com.cinexaft.hypercontrol.hook.systemframework.core.R;

import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.HashSet;
import java.util.Set;

/** system_server Passkey hooks using LiveSettings bitmask (zero Binder IPC on hot path). */
@SuppressLint({"PrivateApi", "BlockedPrivateApi", "SoonBlockedPrivateApi"})
public final class PasskeyHooks {
    private static final String TAG = "HyperControl.Passkey";
    private static final ComponentName GOOGLE_CHOOSER = new ComponentName(
            "com.google.android.gms",
            "com.google.android.gms.identitycredentials.ui.CredentialChooserActivity");
    private static final Set<Executable> HOOKED = new HashSet<>();

    private PasskeyHooks() {}

    public static synchronized void server(ClassLoader loader) {
        installHybridSession(loader);
        installChooserOverride(loader);
    }

    private static void installHybridSession(ClassLoader loader) {
        for (String name : new String[]{
                "com.android.server.credentials.ProviderGetSession",
                "com.android.server.credentials.ProviderCreateSession"}) {
            try {
                for (Method m : loader.loadClass(name).getDeclaredMethods()) {
                    if ("createNewSession".equals(m.getName())) deoptimize(m);
                }
            } catch (Throwable e) {
                Log.w(TAG, "Credential caller deoptimization skipped: " + name, e);
            }
        }
        try {
            Class<?> session = loader.loadClass("com.android.server.credentials.RequestSession");
            Field hybrid = R.getF(session, "mHybridService");
            if (hybrid.getType() != String.class || Modifier.isStatic(hybrid.getModifiers())) return;
            Class<?> lifetime = loader.loadClass("com.android.server.credentials.RequestSession$SessionLifetime");
            for (Constructor<?> ctor : session.getDeclaredConstructors()) {
                Class<?>[] args = ctor.getParameterTypes();
                if (args.length >= 10 && args[0] == Context.class && args[1] == lifetime) {
                    hook(ctor, chain -> {
                        Object res = chain.proceed();
                        try {
                            hybrid.set(chain.getThisObject(),
                                    "com.google.android.gms/.auth.api.credentials.credman.service.RemoteService");
                        } catch (Exception e) {
                            Log.w(TAG, "Hybrid credential provider unchanged", e);
                        }
                        return res;
                    });
                }
            }
        } catch (Throwable e) {
            Log.w(TAG, "RequestSession variant unavailable", e);
        }
    }

    private static void installChooserOverride(ClassLoader loader) {
        try {
            String resultName = "android.credentials.selection.IntentCreationResult";
            Class<?> factory = loader.loadClass("android.credentials.selection.IntentFactory");
            Class<?> builder = loader.loadClass(resultName + "$Builder");
            Field successField = loader.loadClass(resultName + "$OemUiUsageStatus").getField("SUCCESS");
            Method setPackage = builder.getMethod("setOemUiPackageName", String.class);
            Method setStatus = builder.getMethod("setOemUiUsageStatus", successField.getType());
            Object successValue = successField.get(null);
            Hooker hooker = chain -> {
                if (chain.getArg(0) instanceof Context ctx && builder.isInstance(chain.getArg(1))) {
                    try {
                        if (isGoogleChooserAvailable(ctx.getPackageManager())) {
                            Object b = chain.getArg(1);
                            setStatus.invoke(b, successValue);
                            setPackage.invoke(b, GOOGLE_CHOOSER.getPackageName());
                            return GOOGLE_CHOOSER;
                        }
                    } catch (Exception e) {
                        Log.w(TAG, "Google credential chooser unavailable", e);
                    }
                }
                return chain.proceed();
            };
            for (Method m : factory.getDeclaredMethods()) {
                Class<?>[] ps = m.getParameterTypes();
                if ("getOemOverrideComponentName".equals(m.getName())
                        && m.getReturnType() == ComponentName.class
                        && (ps.length == 2 || (ps.length == 3 && ps[2] == int.class))
                        && ps[0] == Context.class && ps[1] == builder) {
                    hook(m, hooker);
                }
            }
        } catch (ReflectiveOperationException | LinkageError e) {
            Log.w(TAG, "Credential chooser variant unavailable", e);
        }
    }

    private static boolean isGoogleChooserAvailable(PackageManager mgr) throws PackageManager.NameNotFoundException {
        var info = mgr.getActivityInfo(GOOGLE_CHOOSER,
                PackageManager.ComponentInfoFlags.of(PackageManager.MATCH_SYSTEM_ONLY));
        int state = mgr.getComponentEnabledSetting(GOOGLE_CHOOSER);
        return info.exported && (state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                || (state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && info.enabled));
    }

    private static void hook(Executable target, Hooker hooker) {
        if (HOOKED.contains(target) || Modifier.isAbstract(target.getModifiers())) return;
        try {
            target.setAccessible(true);
            deoptimize(target);
            HookScope.linkH(target,
                    HookScope.gated(Entry.State.PASSKEY, hooker),
                    HookScope.MODE_PROTECTIVE);
            HOOKED.add(target);
            Log.i(TAG, target.toGenericString());
        } catch (Throwable e) {
            Log.w(TAG, "Hook setup failed: " + target, e);
        }
    }

    private static void deoptimize(Executable target) {
        try { HookScope.deoptimize(target); }
        catch (Throwable e) { Log.w(TAG, "Deoptimization skipped: " + target, e); }
    }
}
