package com.cinexaft.hypercontrol.hook.wechat;

import android.app.Activity;
import android.content.Intent;

import com.cinexaft.hypercontrol.base.Entry;
import com.cinexaft.hypercontrol.base.HookScope;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/** Forces original-image selection on WeChat gallery preview entries. */
public final class WechatOriginalImage {
    private static final String TAG = "HyperControl.WeChat";
    private static final int AUTO_SELECT_ORIGINAL = 18;
    private static final String GALLERY = Entry.Targets.WECHAT + ".plugin.gallery.ui";
    private static final String KEY_SEND_RAW_IMAGE = "key_send_raw_image";
    private static final String SEND_RAW_IMAGE_EXTRA = "send_raw_img";
    private static final String[] PREVIEW_CLASSES = {
            GALLERY + ".AlbumPreviewUI",
            GALLERY + ".ImagePreviewUI"
    };

    private WechatOriginalImage() {}

    public static void install(ClassLoader classLoader) {
        HookScope.Hooker previewHook = HookScope.gated(AUTO_SELECT_ORIGINAL, chain -> {
            if (chain.getThisObject() instanceof Activity activity) {
                Intent intent = activity.getIntent();
                if (intent != null) {
                    intent.putExtra(KEY_SEND_RAW_IMAGE, true);
                    intent.putExtra(SEND_RAW_IMAGE_EXTRA, true);
                }
            }
            return chain.proceed();
        });
        for (String name : PREVIEW_CLASSES) {
            Method method = HookScope.sig(classLoader, name, "initView", new Class<?>[0], void.class);
            if (method != null && Activity.class.isAssignableFrom(method.getDeclaringClass())
                    && !Modifier.isStatic(method.getModifiers())) {
                HookScope.install(method, previewHook, TAG);
            }
        }
    }
}
