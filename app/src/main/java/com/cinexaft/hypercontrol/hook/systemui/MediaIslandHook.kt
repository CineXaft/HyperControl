package com.cinexaft.hypercontrol.hook.systemui

import android.os.Handler
import android.util.Log
import com.cinexaft.hypercontrol.base.Entry.State
import com.cinexaft.hypercontrol.base.Entry.Targets
import io.github.libxposed.api.XposedInterface.ExceptionMode
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean

internal object MediaIslandHook {
    private const val TAG = "HyperControl.MediaIsland"
    private const val HIDE_MEDIA_ISLAND = 0
    private const val ISLAND = "$STATUS_BAR.notification.mediaisland.MiuiIslandMediaControllerImpl"
    private const val SOURCE = "$STATUS_BAR.notification.mediacontrol.MiuiMediaNotificationControllerImpl"

    fun install(loader: ClassLoader) {
        val media = loader.loadClass("${Targets.SYSTEM_UI}.media.controls.shared.model.MediaData")
        val source = loader.loadClass(SOURCE)
        val publish = source.pluginMethod("access\$setTopMediaData", Void.TYPE, source, media, static = true)
        val listeners = source.pluginField("topMediaListeners", Set::class.java)
        val selected = source.pluginField("topMediaData", media)
        val island = loader.loadClass(ISLAND)
        val listener = loader.loadClass("$ISLAND\$mediaDataChangeListener\$1")
        val owner = listener.pluginField("this\$0", island)
        val rendered = island.pluginField("topMediaData", media)
        val handler = island.pluginField("uiHandler", Handler::class.java)
        val changed = listener.pluginMethod("onMediaDataChanged", Void.TYPE, media)
        val warned = AtomicBoolean()

        // OS4 publishes the selected session before notifying the island. Keep only weak
        // publishers so a removed session can never be restored from a module cache.
        val publishers = object {
            val active = WeakHashMap<Any, Unit>()

            fun refresh(eventTarget: Any? = null) {
                val snapshot = synchronized(active) { active.keys.toList() }
                for (publisher in snapshot) {
                    try {
                        val registered = listeners.get(publisher) as Set<*>
                        for (target in registered.toList()) {
                            if (!listener.isInstance(target) || eventTarget != null && eventTarget !== target) continue
                            val current = rendered.get(owner.get(target))
                            val hidden = State.enb(HIDE_MEDIA_ISLAND)
                            val desired = if (hidden) null else selected.get(publisher)
                            // Native events can update an existing MediaData instance in place.
                            if (current !== desired || eventTarget != null && !hidden) changed.invoke(target, desired)
                        }
                    } catch (failure: Throwable) {
                        if (warned.compareAndSet(false, true)) Log.w(TAG, "Cannot refresh media island", failure)
                    }
                }
            }
        }
        PluginHookBatch(ExceptionMode.PROTECTIVE).install {
            link(publish) { chain ->
                val publisher = chain.getArg(0)
                if (publisher != null) synchronized(publishers.active) { publishers.active[publisher] = Unit }
                chain.proceed()
            }
            link(changed) { chain ->
                val target = chain.thisObject ?: return@link chain.proceed()
                val controller = owner.get(target)
                val ui = handler.get(controller) as Handler
                // Match runOrPost without reading view state off main or queuing stale media.
                if (!ui.looper.isCurrentThread) {
                    if (ui.post { publishers.refresh(target) }) return@link null
                    return@link chain.proceed()
                }
                if (!State.enb(HIDE_MEDIA_ISLAND) || chain.getArg(0) == null) return@link chain.proceed()
                if (rendered.get(controller) == null) null else chain.proceed(arrayOfNulls<Any>(1))
            }
        }
        publishers.observeSetting(HIDE_MEDIA_ISLAND) { it.refresh() }
    }
}
