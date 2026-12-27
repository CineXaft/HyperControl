package com.cinexaft.hypercontrol.hook.systemframework;

import android.util.ArraySet;
import android.util.Log;
import com.cinexaft.hypercontrol.base.Entry;
import com.cinexaft.hypercontrol.base.HookScope;
import com.cinexaft.hypercontrol.base.HookScope.Chain;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

/** Removes persisted recent tasks on restore, once per user on a real device boot. */
public final class ClearRecentsOnBootHook {
    private static final String TAG = "HyperControl.Recents";
    private static final Set<Integer> CONSUMED_USERS = new HashSet<>();

    private static Field userTaskFiles;
    private static Method removeObsoleteFiles;
    private static volatile Boolean coldBoot;

    private ClearRecentsOnBootHook() {}

    public static void install(ClassLoader loader) throws ReflectiveOperationException {
        Class<?> persister = loader.loadClass("com.android.server.wm.TaskPersister");
        Class<?> files = loader.loadClass("com.android.server.wm.TaskPersister$RecentTaskFiles");
        Method restore = persister.getDeclaredMethod("restoreTasksForUserLocked", int.class, files,
                loader.loadClass("android.util.IntArray"));
        restore.setAccessible(true);

        userTaskFiles = files.getDeclaredField("mUserTaskFiles");
        userTaskFiles.setAccessible(true);
        removeObsoleteFiles = persister.getDeclaredMethod("removeObsoleteFiles", ArraySet.class, File[].class);
        removeObsoleteFiles.setAccessible(true);

        HookScope.hook(restore, ClearRecentsOnBootHook::onRestore);
        Log.i(TAG, "Installed persisted-recents cleanup at " + restore);
    }

    private static Object onRestore(Chain chain) throws Throwable {
        int userId = ((Number) chain.getArg(0)).intValue();
        if (!isBootCleanupEnabled()) return chain.proceed();
        synchronized (CONSUMED_USERS) {
            if (!CONSUMED_USERS.add(userId)) return chain.proceed();
        }
        try {
            Object recentFiles = chain.getArg(1);
            if (recentFiles != null && userTaskFiles.get(recentFiles) instanceof File[] files) {
                removeObsoleteFiles.invoke(null, new ArraySet<>(), files);
            }
            Log.i(TAG, "Skipped persisted recents restore after device boot for user " + userId);
            return new ArrayList<>();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            Log.w(TAG, "Could not clear persisted recents for user " + userId, failure);
            return chain.proceed();
        }
    }

    private static boolean isBootCleanupEnabled() {
        if (!Entry.State.enb(Entry.State.RUNNING_RECENTS)) return false;
        Boolean cached = coldBoot;
        if (cached != null) return cached;
        try {
            Class<?> properties = Class.forName("android.os.SystemProperties");
            Method getInt = properties.getDeclaredMethod("getInt", String.class, int.class);
            boolean result = ((Number) getInt.invoke(null, "sys.system_server.start_count", -1)).intValue() == 1;
            coldBoot = result;
            return result;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            Log.w(TAG, "Cannot confirm cold system_server start; skipping recents cleanup", failure);
            coldBoot = Boolean.FALSE;
            return false;
        }
    }
}
