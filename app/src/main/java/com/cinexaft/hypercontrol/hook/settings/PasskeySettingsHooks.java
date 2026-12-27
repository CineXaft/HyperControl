package com.cinexaft.hypercontrol.hook.settings;

import android.annotation.SuppressLint;
import android.content.pm.ApplicationInfo;
import android.util.Log;
import android.view.View;
import android.widget.CompoundButton;

import com.cinexaft.hypercontrol.base.Entry;
import com.cinexaft.hypercontrol.base.HookScope;
import com.cinexaft.hypercontrol.base.HookScope.Chain;
import com.cinexaft.hypercontrol.base.HookScope.Hooker;

import java.lang.reflect.Executable;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.HashSet;
import java.util.Set;

import sun.misc.Unsafe;

/** Settings-process Passkey hooks using direct reflection without DEX scanning. */
@SuppressLint({"PrivateApi", "BlockedPrivateApi", "SoonBlockedPrivateApi"})
public final class PasskeySettingsHooks {
    private static final String TAG = "HyperControl.Passkey";
    private static final String CRED_PKG = "com.android.settings.applications.credentials";
    private static final String COMBI_PREF = CRED_PKG + ".CredentialManagerPreferenceController$CombiPreference";
    private static final Set<Executable> HOOKED = new HashSet<>();
    private static boolean started;
    private static volatile Unsafe unsafe;
    private static volatile long offsetFieldOffset = -1L;

    private PasskeySettingsHooks() {}

    public static synchronized void install(ClassLoader loader, ApplicationInfo info) {
        if (started) return;
        started = true;
        HookScope.background("HC-PasskeySettings", TAG, "Settings passkey", () -> setup(loader));
    }

    private static void setup(ClassLoader loader) {
        Field international = findInternationalFlag(loader);
        Hooker withRegion = chain -> withInternationalFlag(international, chain);
        if (international != null) {
            hookNamed(loader, CRED_PKG + ".DefaultCombinedPicker", "setDefaultKey", withRegion, String.class);
            hookNamed(loader, CRED_PKG + ".DefaultCombinedPreferenceController", "getCombinedProviderInfos",
                    withRegion, android.credentials.CredentialManager.class, int.class);
        }
        try {
            Class<?> prefClass = loader.loadClass(COMBI_PREF);
            Class<?> listenerIface = loader.loadClass(COMBI_PREF + "$OnCombiPreferenceClickListener");
            if (international != null) {
                Method setListener = prefClass.getDeclaredMethod("setPreferenceListener", listenerIface);
                // Always observe listener registration so hot-enabling PASSKEY still guards existing rows.
                linkRaw(setListener, chain -> {
                    Object listener = chain.getArg(0);
                    if (listener != null) hookNamed(listener.getClass(), "onLeftSideClicked", withRegion);
                    return chain.proceed();
                });
            }
            installSwitchFix(loader, prefClass, listenerIface);
        } catch (Throwable error) {
            Log.w(TAG, "Settings passkey setup failed", error);
        }
    }

    private static void installSwitchFix(ClassLoader loader, Class<?> prefClass, Class<?> listenerIface)
            throws Exception {
        Method bind = prefClass.getDeclaredMethod("onBindViewHolder",
                loader.loadClass("androidx.preference.PreferenceViewHolder"));
        if (bind.getReturnType() != void.class) return;

        Method onCheckChanged = listenerIface.getMethod("onCheckChanged", prefClass, boolean.class);
        Field switchField = findField(prefClass, "mSwitch");
        Field checkedField = findField(prefClass, "mChecked");
        Field clickField = findField(prefClass, "mOnClickListener");
        Field itemViewField = findField(bind.getParameterTypes()[0], "itemView");
        int switchId = findField(loader.loadClass("com.android.settingslib.R$id"), "switchWidget").getInt(null);
        Method updateDesc = prefClass.getDeclaredMethod("maybeUpdateContentDescription");
        updateDesc.setAccessible(true);

        hook(bind, chain -> {
            Object res = chain.proceed();
            Object row = chain.getThisObject();
            try {
                if (switchField.get(row) == null
                        && itemViewField.get(chain.getArg(0)) instanceof View root
                        && root.findViewById(switchId) instanceof CompoundButton toggle) {
                    toggle.setChecked(checkedField.getBoolean(row));
                    switchField.set(row, toggle);
                    toggle.setOnClickListener(ignored -> {
                        try {
                            boolean orig = checkedField.getBoolean(row);
                            Object listener = clickField.get(row);
                            if (!Entry.State.enb(Entry.State.PASSKEY) || !listenerIface.isInstance(listener)) {
                                toggle.setChecked(orig);
                                return;
                            }
                            if (!Boolean.TRUE.equals(onCheckChanged.invoke(listener, row, toggle.isChecked()))) {
                                checkedField.setBoolean(row, orig);
                                toggle.setChecked(orig);
                            }
                            updateDesc.invoke(row);
                        } catch (Exception e) {
                            try {
                                toggle.setChecked(checkedField.getBoolean(row));
                                updateDesc.invoke(row);
                            } catch (Exception resErr) {
                                if (resErr != e) e.addSuppressed(resErr);
                            }
                            Log.w(TAG, "Credential switch callback failed", e);
                        }
                    });
                    updateDesc.invoke(row);
                }
            } catch (Exception e) {
                Log.w(TAG, "Credential switch binding failed", e);
            }
            return res;
        });
    }

    private static Field findInternationalFlag(ClassLoader loader) {
        try {
            Field field = findField(loader.loadClass("miui.os.Build"), "IS_INTERNATIONAL_BUILD");
            if (field.getType() == boolean.class && Modifier.isStatic(field.getModifiers())) return field;
            Log.w(TAG, "Unexpected MIUI region flag: " + field);
        } catch (ReflectiveOperationException e) {
            Log.w(TAG, "MIUI region flag unavailable", e);
        }
        return null;
    }

    private static void hookNamed(ClassLoader loader, String owner, String name, Hooker hooker, Class<?>... args) {
        try {
            hookNamed(loader.loadClass(owner), name, hooker, args);
        } catch (ReflectiveOperationException | LinkageError e) {
            Log.w(TAG, "Hook target unavailable: " + owner + "#" + name, e);
        }
    }

    private static void hookNamed(Class<?> owner, String name, Hooker hooker, Class<?>... args) {
        try {
            hook(owner.getDeclaredMethod(name, args), hooker);
        } catch (ReflectiveOperationException | LinkageError e) {
            Log.w(TAG, "Hook target unavailable: " + owner.getName() + "#" + name, e);
        }
    }

    private static void hook(Executable target, Hooker hooker) {
        linkRaw(target, HookScope.gated(Entry.State.PASSKEY, hooker));
    }

    private static synchronized void linkRaw(Executable target, Hooker hooker) {
        if (HOOKED.contains(target) || Modifier.isAbstract(target.getModifiers())) return;
        try {
            target.setAccessible(true);
            try { HookScope.deoptimize(target); } catch (Throwable ignored) {}
            HookScope.linkH(target, hooker, HookScope.MODE_PROTECTIVE);
            HOOKED.add(target);
            Log.i(TAG, target.toGenericString());
        } catch (Throwable e) {
            Log.w(TAG, "Hook setup failed: " + target, e);
        }
    }

    private static synchronized Object withInternationalFlag(Field field, Chain chain) throws Throwable {
        boolean orig;
        try {
            orig = field.getBoolean(null);
            if (!orig) writeStaticBoolean(field, true);
        } catch (Exception e) {
            Log.w(TAG, "MIUI region flag unchanged", e);
            return chain.proceed();
        }
        try {
            return chain.proceed();
        } finally {
            if (!orig) {
                try { writeStaticBoolean(field, false); }
                catch (Exception e) { Log.w(TAG, "Cannot restore MIUI region flag", e); }
            }
        }
    }

    private static Field findField(Class<?> type, String name) throws NoSuchFieldException {
        for (Class<?> cur = type; cur != null; cur = cur.getSuperclass()) {
            try {
                Field field = cur.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            } catch (NoSuchFieldException ignored) {}
        }
        throw new NoSuchFieldException(type.getName() + "#" + name);
    }

    private static void writeStaticBoolean(Field field, boolean value) throws IllegalAccessException {
        try {
            field.setBoolean(null, value);
        } catch (IllegalAccessException denied) {
            if (offsetFieldOffset < 0) {
                try {
                    Unsafe u = (Unsafe) findField(Unsafe.class, "theUnsafe").get(null);
                    Field offset = findField(Field.class, "offset");
                    if (offset.getType() == int.class && !Modifier.isStatic(offset.getModifiers())) {
                        unsafe = u;
                        offsetFieldOffset = u.objectFieldOffset(offset);
                    }
                } catch (Exception | LinkageError ignored) {}
            }
            if (unsafe == null || offsetFieldOffset < 0) throw denied;
            unsafe.putBoolean(field.getDeclaringClass(), unsafe.getInt(field, offsetFieldOffset), value);
        }
    }
}
