package com.cinexaft.hypercontrol.hook.systemui

import android.util.Log
import com.cinexaft.hypercontrol.base.Entry.State
import io.github.libxposed.api.XposedInterface.ExceptionMode
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean

object LockscreenNotificationHook {
    private const val TAG = "HyperControl.Lockscreen"
    private const val PERSISTENT_NOTIFICATIONS = 33
    private const val NOTIFICATIONS = "$STATUS_BAR.notification"
    private const val COLLECTION = "$NOTIFICATIONS.collection"
    private const val COORDINATOR = "$COLLECTION.coordinator.KeyguardCoordinator"

    @JvmStatic
    fun install(loader: ClassLoader) {
        val entry = loader.loadClass("$COLLECTION.NotificationEntry")
        val expanded = loader.loadClass("$NOTIFICATIONS.ExpandedNotification")
        val notification = entry.pluginField("mSbn", expanded)
        val seen = expanded.pluginField("mHasShownAfterUnlock", java.lang.Boolean.TYPE)
        val canShow = expanded.pluginMethod("canShowOnKeyguard", java.lang.Boolean.TYPE)
        val hide = loader.loadClass("$NOTIFICATIONS.policy.NotificationFilterController")
            .pluginMethod("forceHideOnKeyguard", java.lang.Boolean.TYPE, entry, static = true)

        val coordinator = loader.loadClass(COORDINATOR)
        val attach = coordinator.pluginMethod("attach", Void.TYPE, loader.loadClass("$COLLECTION.NotifPipeline"))
        val filter = coordinator.pluginField("notifFilter", loader.loadClass("$COORDINATOR\$notifFilter\$1"))
        val invalidate = loader.loadClass("$COLLECTION.listbuilder.pluggable.Pluggable")
            .pluginMethod("invalidateList", Void.TYPE, String::class.java)
        check(invalidate.declaringClass.isAssignableFrom(filter.type))

        val warned = AtomicBoolean()
        val filters = object {
            val active = WeakHashMap<Any, Unit>()
            fun refresh() {
                for (current in active.keys.toList()) {
                    try {
                        invalidate.invoke(current, "HyperControl lockscreen notifications changed")
                    } catch (failure: Throwable) {
                        Log.w(TAG, "Could not invalidate keyguard filter", failure)
                    }
                }
            }
        }
        PluginHookBatch(ExceptionMode.PROTECTIVE).install {
            link(attach) { chain ->
                val result = chain.proceed()
                // The pipeline owns its finalize filter. Attach completes before registration.
                filter.get(chain.thisObject)?.let { filters.active[it] = Unit }
                result
            }
            link(hide) { chain ->
                val hidden = chain.proceed()
                if (hidden != true || !State.enb(PERSISTENT_NOTIFICATIONS)) return@link hidden

                // OS4 returns early for seen entries, before canShowOnKeyguard. Both visibility
                // providers still enforce their own user, secret and silent notification rules.
                try {
                    val sbn = notification.get(chain.getArg(0))
                    if (sbn != null && seen.getBoolean(sbn) && canShow.invoke(sbn) == true) false else hidden
                } catch (failure: Throwable) {
                    if (warned.compareAndSet(false, true)) Log.w(TAG, "Keeping native keyguard policy", failure)
                    hidden
                }
            }
        }
        filters.observeSetting(PERSISTENT_NOTIFICATIONS) { it.refresh() }
    }
}
