package com.cinexaft.hypercontrol.hook.wechat;

import android.util.Log;
import android.view.View;

import com.cinexaft.hypercontrol.base.DexCache;
import com.cinexaft.hypercontrol.base.DexScanner;
import com.cinexaft.hypercontrol.base.Entry.State;
import com.cinexaft.hypercontrol.base.Entry.Targets;
import com.cinexaft.hypercontrol.base.HookScope;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

public final class WechatAds {
    private static final String TAG = "HyperControl.WeChat";
    private static final String CACHE_KEY = "wechat.ads.v2";
    static final int HIDE_FEED_ADS = 21;
    private static final String SNS_INFO = Targets.WECHAT + ".plugin.sns.storage.SnsInfo";
    private static final String SNS_UI_PACKAGE = Targets.WECHAT + ".plugin.sns.ui";
    private static final int TAG_AD_VISIBILITY = 0x48430003;
    private static final Map<View, Integer> TRACKED = Collections.synchronizedMap(new WeakHashMap<>());

    private WechatAds() {}

    public static synchronized void install(DexCache cache) throws Exception {
        ClassLoader loader = cache.loader;
        Class<?> infoClass = loader.loadClass(SNS_INFO);
        Method isAd = infoClass.getMethod("isAd");
        Method binder = cache.method(CACHE_KEY, true, scanner -> {
            Method method = findBinder(scanner, cache, infoClass);
            if (method == null) return DexCache.Result.EMPTY;
            return new DexCache.Result(Collections.emptyList(), Collections.singletonList(method), Collections.emptyList());
        });
        if (binder == null) {
            Log.w(TAG, "No supported feed-ad binder found; skipping");
            return;
        }
        int infoIndex = indexOfParam(binder.getParameterTypes(), infoClass);
        HookScope.hook(binder, chain -> {
            Object result = chain.proceed();
            if (result instanceof View view) {
                restore(view);
                Object info = chain.getArg(infoIndex);
                if (info != null && Boolean.TRUE.equals(isAd.invoke(info))) {
                    Integer original = view.getVisibility();
                    view.setTag(TAG_AD_VISIBILITY, original);
                    TRACKED.put(view, original);
                    if (State.enb(HIDE_FEED_ADS)) view.setVisibility(View.GONE);
                }
            }
            return result;
        });
        State.on(HIDE_FEED_ADS, () -> {
            boolean hide = State.enb(HIDE_FEED_ADS);
            List<Map.Entry<View, Integer>> snapshot;
            synchronized (TRACKED) {
                snapshot = new ArrayList<>(TRACKED.entrySet());
            }
            for (Map.Entry<View, Integer> entry : snapshot) {
                View view = entry.getKey();
                Integer original = entry.getValue();
                if (view == null || original == null) continue;
                if (hide) {
                    view.setVisibility(View.GONE);
                } else if (view.getVisibility() == View.GONE) {
                    view.setVisibility(original);
                }
            }
        });
        Log.i(TAG, "Feed-ad hook installed: " + binder);
    }

    private static int indexOfParam(Class<?>[] params, Class<?> target) {
        for (int idx = 0; idx < params.length; idx++) {
            if (params[idx] == target) return idx;
        }
        return -1;
    }

    private static Method findBinder(DexScanner scanner, DexCache cache, Class<?> infoClass) {
        List<DexScanner.MethodSpec> candidates = scanner.findMethods(
                new DexScanner.MethodQuery()
                        .packagePrefix(SNS_UI_PACKAGE)
                        .returnType("Landroid/view/View;")
        );
        Set<Method> distinct = new HashSet<>();
        for (DexScanner.MethodSpec candidate : candidates) {
            Method method = cache.optionalMethod(candidate);
            if (method == null) continue;
            Class<?>[] params = method.getParameterTypes();
            boolean hasInfo = false;
            boolean hasInt = false;
            boolean hasView = false;
            for (Class<?> param : params) {
                if (param == infoClass) hasInfo = true;
                if (param == int.class) hasInt = true;
                if (View.class.isAssignableFrom(param)) hasView = true;
            }
            if (hasInfo && hasInt && hasView) distinct.add(method);
        }
        return distinct.size() == 1 ? distinct.iterator().next() : null;
    }

    private static void restore(View view) {
        Object tagged = view.getTag(TAG_AD_VISIBILITY);
        if (tagged == null) return;
        view.setTag(TAG_AD_VISIBILITY, null);
        Integer original = TRACKED.remove(view);
        if (original == null && tagged instanceof Integer) original = (Integer) tagged;
        if (original != null && view.getVisibility() == View.GONE) {
            view.setVisibility(original);
        }
    }
}
