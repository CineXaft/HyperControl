package com.cinexaft.hypercontrol.hook.security;

import android.content.ContentResolver;
import android.content.pm.ApplicationInfo;
import android.provider.Settings;
import android.util.Log;

import com.cinexaft.hypercontrol.base.Entry;
import com.cinexaft.hypercontrol.base.HookScope;

import java.lang.reflect.Method;
import java.util.Set;

/** SecurityCenter Passkey hooks blocking Secure settings overwrites directly at framework entry. */
public final class PasskeySecurityHooks {
    private static final String TAG = "HyperControl.Passkey";
    private static final Set<String> PROTECTED_KEYS = Set.of(
            "autofill_service",
            "credential_service",
            "credential_service_primary",
            "is_credential_configured"
    );
    private static boolean installed;

    private PasskeySecurityHooks() {}

    public static synchronized void install(ClassLoader loader, ApplicationInfo info) {
        if (installed) return;
        installed = true;
        HookScope.Hooker guard = HookScope.gated(Entry.State.PASSKEY, chain ->
                chain.getArg(1) instanceof String key && PROTECTED_KEYS.contains(key)
                        ? Boolean.TRUE
                        : chain.proceed());
        hookSecurePut(guard, ContentResolver.class, String.class, String.class);
        hookSecurePut(guard, ContentResolver.class, String.class, String.class, int.class);
    }

    private static void hookSecurePut(HookScope.Hooker guard, Class<?>... params) {
        String name = params.length == 3 ? "putString" : "putStringForUser";
        try {
            Method method = Settings.Secure.class.getDeclaredMethod(name, params);
            HookScope.linkH(method, guard, HookScope.MODE_PROTECTIVE);
            Log.i(TAG, method.toGenericString());
        } catch (Throwable error) {
            Log.w(TAG, "SecurityCenter passkey hook skipped: " + name, error);
        }
    }
}
