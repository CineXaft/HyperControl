package com.cinexaft.hypercontrol.hook.mishare;

import android.content.Context;
import android.content.res.Resources;
import android.util.Log;

import com.cinexaft.hypercontrol.base.Entry;
import com.cinexaft.hypercontrol.base.Entry.Hooks;
import com.cinexaft.hypercontrol.base.Entry.State;
import com.cinexaft.hypercontrol.base.Entry.Targets;
import com.cinexaft.hypercontrol.base.PageBridge;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.matchers.MethodMatcher;

import java.lang.reflect.Method;
import java.util.List;

import static com.cinexaft.hypercontrol.R.string.hc_mishare_everyone;
import static com.cinexaft.hypercontrol.R.string.hc_mishare_everyone_summary;

import static com.cinexaft.hypercontrol.hook.mishare.MiShareHooks.*;

final class KeepVisible {
    static void install(Context context, ClassLoader loader, DexKitBridge bridge) {
        List<Method> found = methods(loader, bridge, new MethodMatcher()
                .addEqString("stopAdvertAll timeout. try stop ")
                .returnType(void.class).paramCount(0));
        if (found.isEmpty()) {
            Log.w(TAG, "Everyone timeout hook not found");
            return;
        }
        if (Hooks.install(found.get(0), Entry.Bindings.override(KEEP_VISIBLE, null), TAG)) {
            Log.i(TAG, "Everyone timeout hook: " + found.get(0));
            installEveryoneStrings(context);
        }
    }

    private static void installEveryoneStrings(Context context) {
        Method getString = Hooks.sig(context.getClassLoader(), Resources.class.getName(),
                "getString", new Class<?>[]{int.class}, String.class);
        Hooks.install(getString, chain -> {
            if (!State.enb(KEEP_VISIBLE)) return chain.proceed();
            Resources res = (Resources) chain.getThisObject();
            int id = (int) chain.getArg(0);
            String entry;
            try {
                if (!Targets.MISHARE.equals(res.getResourcePackageName(id))) return chain.proceed();
                entry = res.getResourceEntryName(id);
            } catch (RuntimeException ignored) {
                return chain.proceed();
            }
            int replacement;
            if ("switch_mode_all".equals(entry)) replacement = hc_mishare_everyone;
            else if ("toast_or_desc_advert_all_open".equals(entry)) replacement = hc_mishare_everyone_summary;
            else return chain.proceed();
            String localized = PageBridge.Strings.get(context, replacement);
            return localized.isEmpty() ? chain.proceed() : localized;
        }, TAG);
    }
}
