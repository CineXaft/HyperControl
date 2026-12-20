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

import java.util.Collection;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.function.LongConsumer;

/** Keeps setting reads off the hook paths. Only immutable snapshots are published to callers. */
final class LiveSettings {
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

    static volatile Snapshot current = new Snapshot(0L, new String[Entry.State.TXT - Entry.State.SIM1_TXT + 1], 100);
    private static final CopyOnWriteArraySet<LongConsumer> LISTENERS = new CopyOnWriteArraySet<>();
    private static final Object LOCK = new Object();
    private static final Runnable NOTIFY_LISTENERS = LiveSettings::notifyListeners;
    private static Handler main;
    private static Binding active;
    private static long pendingChanges;

    private LiveSettings() {}

    static void bind(Context context, String packageName) {
        synchronized (LOCK) {
            Binding binding = active;
            if (binding != null && binding.registered && binding.packageName.equals(packageName)) {
                binding.refresh(binding.allKeys);
                return;
            }
            int[] slots = slotsFor(packageName);
            if (slots == null) return;
            if (main == null) main = new Handler(Looper.getMainLooper());
            // A failed registration must not pin the resolver used by the first context.
            Binding next = new Binding(packageName, context.getContentResolver(), main, slots);
            if (binding != null && binding.registered) binding.unregister();
            active = next;
            next.register();
            next.refresh(next.allKeys);
        }
    }

    static void watch(LongConsumer callback) {
        LISTENERS.add(callback);
    }

    static void on(int slot, Runnable callback) {
        long mask = 1L << slot;
        watch(changes -> { if ((changes & mask) != 0) callback.run(); });
    }

    private static int[] slotsFor(String name) {
        return switch (name) {
            case Entry.Targets.SETTINGS -> new int[]{25};
            case Entry.Targets.SYSTEM_UI -> new int[]{0, 7, 8, 9, 10, 12, 24, 28, 31, 32, 33, 35, 36, 37, 38, 39,
                    42, 43, 44, Entry.State.CC_BLUR,
                    Entry.State.SIM1_TXT, Entry.State.SIM2_TXT, Entry.State.TXT};
            case Entry.Targets.POWER -> new int[]{3, 4};
            case Entry.Targets.HTML -> new int[]{5};
            case Entry.Targets.DOWNLOADS -> new int[]{6};
            case Entry.Targets.SECURITY -> new int[]{23, 26, 27};
            case Entry.Targets.XMS -> new int[]{13};
            case Entry.Targets.WECHAT -> new int[]{18, 20, 21};
            case Entry.Targets.MISHARE -> new int[]{29, 30, 34, 40, 41};
            default -> null;
        };
    }

    private static void notifyListeners() {
        long changes;
        synchronized (LOCK) {
            changes = pendingChanges;
            pendingChanges = 0;
        }
        for (LongConsumer listener : LISTENERS) {
            try {
                listener.accept(changes);
            } catch (Throwable error) {
                Log.w(Entry.Hooks.TAG, "Settings listener failed", error);
            }
        }
    }

    /** Index masks refer to this binding's keys; published masks use stable feature slot IDs. */
    private static final class Binding extends ContentObserver {
        final String packageName;
        final ContentResolver resolver;
        final int[] slots;
        final String[] keys;
        final int allKeys;
        boolean registered;

        Binding(String packageName, ContentResolver resolver, Handler handler, int[] slots) {
            super(handler);
            this.packageName = packageName;
            this.resolver = resolver;
            this.slots = slots;
            keys = new String[slots.length];
            allKeys = (1 << slots.length) - 1;
            for (int index = 0; index < slots.length; index++) {
                keys[index] = Entry.State.cfg(Entry.State.key(slots[index]));
            }
        }

        void register() {
            if (registered) return;
            try {
                for (String key : keys) {
                    resolver.registerContentObserver(Settings.Global.getUriFor(key), false, this);
                }
                registered = true;
            } catch (RuntimeException error) {
                unregister();
                Log.w(Entry.Hooks.TAG, "Settings observer unavailable: " + packageName, error);
            }
        }

        void unregister() {
            registered = false;
            try {
                resolver.unregisterContentObserver(this);
            } catch (RuntimeException error) {
                Log.w(Entry.Hooks.TAG, "Cannot unregister observer: " + packageName, error);
            }
        }

        @Override public void onChange(boolean selfChange) {
            synchronized (LOCK) { refresh(allKeys); }
        }

        @Override public void onChange(boolean selfChange, Uri uri) {
            synchronized (LOCK) { refresh(changedIndex(uri)); }
        }

        @Override public void onChange(boolean selfChange, Collection<Uri> uris, int flags) {
            int changedKeys = 0;
            for (Uri uri : uris) {
                changedKeys |= changedIndex(uri);
                if (changedKeys == allKeys) break;
            }
            synchronized (LOCK) { refresh(changedKeys); }
        }

        private int changedIndex(Uri uri) {
            String key = uri == null ? null : uri.getLastPathSegment();
            if (key == null || !key.startsWith(Entry.State.P)) return allKeys;
            for (int index = 0; index < keys.length; index++) {
                if (keys[index].equals(key)) return 1 << index;
            }
            return 0;
        }

        void refresh(int unread) {
            if (active != this || unread == 0) return;
            Snapshot before = current;
            long flags = before.flags;
            String[] texts = before.texts;
            int blurPercent = before.blurPercent;
            long changes = 0;
            for (; unread != 0; unread &= unread - 1) {
                int index = Integer.numberOfTrailingZeros(unread);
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
                    Log.w(Entry.Hooks.TAG, "Setting read failed: " + keys[index], error);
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
