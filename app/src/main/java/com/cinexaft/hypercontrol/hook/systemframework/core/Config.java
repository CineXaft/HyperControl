package com.cinexaft.hypercontrol.hook.systemframework.core;
import android.content.Context;
import android.os.Handler;
import android.provider.Settings;
import com.cinexaft.hypercontrol.base.Entry.*;

/** Observes only the 10 Core Patch N Global keys instead of the entire Settings.Global tree. */
public final class Config extends android.database.ContentObserver {
    private static final int FC = 10;
    public static volatile Context context;
    private static Config observer;
    private static volatile long fl;
    private static volatile boolean ready;

    private Config(Handler h) { super(h); }

    static boolean enb(int fx) { return ready && (fl & (1L << fx)) != 0; }
    static boolean isReady() { return ready; }
    static long mask() { return fl; }

    public static synchronized void init(Context sc, Handler h) {
        context = sc;
        if (observer == null) {
            Config c = new Config(h);
            var cr = sc.getContentResolver();
            for (int fx = 0; fx < FC; fx++) {
                cr.registerContentObserver(Settings.Global.getUriFor(State.cfg(Keys.key(fx))), false, c);
            }
            observer = c;
        }
        upd();
    }

    private static void upd() {
        Context sc = context;
        if (sc == null) return;
        var cr = sc.getContentResolver();
        long u = 0L;
        for (int fx = 0; fx < FC; fx++) {
            if (Settings.Global.getInt(cr, State.cfg(Keys.key(fx)), 0) == 1) u |= 1L << fx;
        }
        if (ready && fl == u) return;
        fl = u;
        ready = true;
        Engine.syncEnabled(u);
        if ((u & ((1L << 1) | (1L << 3))) != 0L || Shared.isModified()) {
            Shared.policy();
        }
        if (u == 0L) {
            Audit.note("CONFIG ready; all features OFF (0 active core hooks)");
        } else {
            Audit.note("CONFIG updated; active mask=0x" + Long.toHexString(u));
            for (int fx = 0; fx < FC; fx++) {
                if (enb(fx)) Audit.note("CONFIG " + Keys.name(fx) + "=true");
            }
        }
    }

    @Override
    public void onChange(boolean selfChange, android.net.Uri ur) {
        try { upd(); }
        catch (Throwable e) { Audit.error("CONFIG refresh failed (last valid snapshot retained)", e); }
    }
}
