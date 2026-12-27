package com.cinexaft.hypercontrol.base;

import android.content.ContentResolver;
import android.content.Context;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Log;

import java.lang.ref.WeakReference;
import java.util.Collection;
import java.util.concurrent.CopyOnWriteArrayList;

/** Keeps setting reads off the hook paths. Only immutable snapshots are published to callers. */
public final class LiveSettings {
    static final class Snapshot {
        final long flags;
        private final String[] texts;

        final int blurPercent;

        Snapshot(long flags, String[] texts, int blurPercent) {
            this.flags = flags;
            this.texts = texts;
            this.blurPercent = blurPercent;
        }

        String text(int slot) { return texts[slot - Entry.State.SIM1_TXT]; }
    }

    private static final class Listener {
        final long mask;
        final WeakReference<Object> owner;
        final Runnable callback;

        Listener(Object owner, long mask, Runnable callback) {
            this.owner = owner == null ? null : new WeakReference<>(owner);
            this.mask = mask;
            this.callback = callback;
        }

        boolean isDead() {
            return owner != null && owner.get() == null;
        }
    }

    static volatile Snapshot current = new Snapshot(0L, new String[Entry.State.TXT - Entry.State.SIM1_TXT + 1], 100);
    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();
    private static final Object LOCK = new Object();
    private static final Runnable NOTIFY_LISTENERS = LiveSettings::notifyListeners;
    private static Handler main;
    private static Binding active;
    private static long pendingChanges;

    private LiveSettings() {}

    public static void bind(Context context, String packageName) {
        synchronized (LOCK) {
            Binding binding = active;
            if (binding != null && binding.registered && binding.packageName.equals(packageName)) {
                binding.refresh(binding.allKeys);
                return;
            }
            Registry app = Registry.find(packageName);
            if (app == null || app.slots.length == 0) return;
            if (main == null) main = new Handler(Looper.getMainLooper());
            // A failed registration must not pin the resolver used by the first context.
            Binding next = new Binding(packageName, context.getContentResolver(), main, app.slots);
            if (binding != null && binding.registered) binding.unregister();
            active = next;
            next.register();
            next.refresh(next.allKeys);
        }
    }

    static void on(int slot, Runnable callback) {
        on(null, slot, callback);
    }

    static void on(Object owner, int slot, Runnable callback) {
        for (Listener listener : LISTENERS) {
            if (listener.isDead()) LISTENERS.remove(listener);
        }
        LISTENERS.add(new Listener(owner, 1L << slot, callback));
    }

    private static void notifyListeners() {
        long changes;
        synchronized (LOCK) {
            changes = pendingChanges;
            pendingChanges = 0;
        }
        if (changes == 0L) return;
        for (Listener listener : LISTENERS) {
            if (listener.isDead()) {
                LISTENERS.remove(listener);
                continue;
            }
            if ((changes & listener.mask) == 0L) continue;
            try {
                listener.callback.run();
            } catch (Throwable error) {
                Log.w(HookScope.TAG, "Settings listener failed", error);
            }
        }
    }

    /** Index masks refer to this binding's keys; published masks use stable feature slot IDs. */
    private static final class Binding extends ContentObserver {
        final String packageName;
        final ContentResolver resolver;
        final int[] slots;
        final String[] keys;
        final long allKeys;
        boolean registered;

        Binding(String packageName, ContentResolver resolver, Handler handler, int[] slots) {
            super(handler);
            this.packageName = packageName;
            this.resolver = resolver;
            this.slots = slots;
            keys = new String[slots.length];
            allKeys = slots.length >= 64 ? -1L : (1L << slots.length) - 1L;
            for (int index = 0; index < slots.length; index++) {
                keys[index] = Entry.State.cfg(Entry.State.key(slots[index]));
            }
        }

        void register() {
            try {
                for (String key : keys) {
                    resolver.registerContentObserver(Settings.Global.getUriFor(key), false, this);
                }
                registered = true;
            } catch (RuntimeException error) {
                unregister();
                Log.w(HookScope.TAG, "Settings observer unavailable: " + packageName, error);
            }
        }

        void unregister() {
            registered = false;
            try {
                resolver.unregisterContentObserver(this);
            } catch (RuntimeException error) {
                Log.w(HookScope.TAG, "Cannot unregister observer: " + packageName, error);
            }
        }

        @Override public void onChange(boolean selfChange) {
            synchronized (LOCK) { refresh(allKeys); }
        }

        @Override public void onChange(boolean selfChange, Uri uri) {
            synchronized (LOCK) { refresh(changedIndex(uri)); }
        }

        @Override public void onChange(boolean selfChange, Collection<Uri> uris, int flags) {
            long changedKeys = 0L;
            for (Uri uri : uris) {
                changedKeys |= changedIndex(uri);
                if (changedKeys == allKeys) break;
            }
            synchronized (LOCK) { refresh(changedKeys); }
        }

        private long changedIndex(Uri uri) {
            String key = uri == null ? null : uri.getLastPathSegment();
            if (key == null || !key.startsWith(Entry.State.P)) return allKeys;
            for (int index = 0; index < keys.length; index++) {
                if (keys[index].equals(key)) return 1L << index;
            }
            return 0L;
        }

        void refresh(long unread) {
            if (active != this || unread == 0L) return;
            Snapshot before = current;
            long flags = before.flags;
            String[] texts = before.texts;
            int blurPercent = before.blurPercent;
            long changes = 0;
            for (; unread != 0L; unread &= unread - 1L) {
                int index = Long.numberOfTrailingZeros(unread);
                try {
                    int slot = slots[index];
                    if (slot == Entry.State.CC_BLUR) {
                        int value = Settings.Global.getInt(resolver, keys[index], 100);
                        blurPercent = value >= 0 && value <= 100 ? value : 100;
                        if (blurPercent != before.blurPercent) changes |= 1L << slot;
                    } else if (slot >= Entry.State.SIM1_TXT) {
                        String value = Settings.Global.getString(resolver, keys[index]);
                        if (TextUtils.equals(value, before.text(slot))) continue;
                        if (texts == before.texts) texts = texts.clone();
                        texts[slot - Entry.State.SIM1_TXT] = value;
                        changes |= 1L << slot;
                    } else {
                        long mask = 1L << slot;
                        if (Settings.Global.getInt(resolver, keys[index], 0) == 1) flags |= mask;
                        else flags &= ~mask;
                    }
                } catch (RuntimeException error) {
                    Log.w(HookScope.TAG, "Setting read failed: " + keys[index], error);
                }
            }
            changes |= before.flags ^ flags;
            if (changes == 0) return;
            current = new Snapshot(flags, texts, blurPercent);
            boolean schedule = pendingChanges == 0;
            pendingChanges |= changes;
            if (schedule && !main.post(NOTIFY_LISTENERS)) pendingChanges = 0;
        }
    }
}
