package com.contextpulse.phase0.system

import android.content.Context
import android.provider.Settings
import com.contextpulse.phase0.model.ContextTimeframeMode
import com.contextpulse.phase0.model.QuickAppShortcut
import com.contextpulse.phase0.repository.RoomProfileRepository

/**
 * Coordinates showing/hiding the [AppDrawerOverlayService] floating pill based on the currently
 * active context mode (or preview mode), overlay permission, and snooze state.
 */
object AppDrawerOverlayManager {

    fun syncForMode(context: Context, contextName: String, mode: ContextTimeframeMode?) {
        val snoozed = SnoozeManager.getInstance(context).isSnoozeActive()
        if (snoozed || mode == null || !mode.appDrawerEnabled || mode.appDrawerApps.isEmpty()) {
            clear(context)
            return
        }
        if (!Settings.canDrawOverlays(context)) {
            clear(context)
            return
        }
        AppDrawerOverlayService.startOrUpdate(
            context = context,
            title = contextName,
            apps = mode.appDrawerApps.take(4)
        )
    }

    fun syncPreview(context: Context, contextName: String, apps: List<QuickAppShortcut>) {
        if (apps.isEmpty() || !Settings.canDrawOverlays(context)) {
            clear(context)
            return
        }
        AppDrawerOverlayService.startOrUpdate(
            context = context,
            title = "$contextName (Preview)",
            apps = apps.take(4)
        )
    }

    fun syncActiveContext(context: Context) {
        if (ActiveConfigSnapshotManager.isPreviewActive(context)) {
            return
        }
        val activeRoom = RoomProfileRepository.getInstance(context).activeRoom.value
        val activeMode = activeRoom?.profile?.resolveActiveMode()
        syncForMode(context, activeRoom?.name ?: "App Drawer", activeMode)
    }

    fun clear(context: Context) {
        AppDrawerOverlayService.stop(context)
    }
}
