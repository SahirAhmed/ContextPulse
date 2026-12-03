package com.contextpulse.phase0.system

import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.contextpulse.phase0.model.ContextItem
import com.contextpulse.phase0.model.ContextTimeframeMode
import com.contextpulse.phase0.model.TriggerSource
import com.contextpulse.phase0.repository.ActivationLogRepository
import com.contextpulse.phase0.repository.RoomProfileRepository
import com.contextpulse.phase0.ui.StickyNoteOverlayActivity
import com.contextpulse.phase0.widget.ContextPulseWidgetProvider

object ProfileActivationHelper {

    private const val PREFS_ORIGIN = "contextpulse_activation_origin_v1"
    private const val KEY_ORIGIN_ROOM_ID = "origin_room_id"
    private const val KEY_ORIGIN_SOURCE = "origin_source"

    fun getLastActivationSource(context: Context, roomId: String): TriggerSource? {
        val prefs = context.getSharedPreferences(PREFS_ORIGIN, Context.MODE_PRIVATE)
        val savedRoom = prefs.getString(KEY_ORIGIN_ROOM_ID, null) ?: return null
        if (savedRoom != roomId) return null
        val src = prefs.getString(KEY_ORIGIN_SOURCE, null) ?: return null
        return TriggerSource.fromString(src)
    }

    private fun setActivationOrigin(context: Context, roomId: String?, source: TriggerSource?) {
        val prefs = context.getSharedPreferences(PREFS_ORIGIN, Context.MODE_PRIVATE)
        if (roomId.isNullOrBlank() || source == null) {
            prefs.edit().clear().apply()
        } else {
            prefs.edit()
                .putString(KEY_ORIGIN_ROOM_ID, roomId)
                .putString(KEY_ORIGIN_SOURCE, source.name)
                .apply()
        }
    }

    fun activateProfile(
        context: Context,
        roomId: String,
        triggerSource: TriggerSource = TriggerSource.MANUAL,
        reason: String = "Manual switch"
    ): Boolean {
        val roomRepo = RoomProfileRepository.getInstance(context)
        val activationLogRepo = ActivationLogRepository.getInstance(context)
        val contextEngine = ContextEngine.getInstance(context)

        val outgoingRoom = roomRepo.activeRoom.value
        val targetRoom = roomRepo.rooms.value.find { it.id == roomId } ?: return false
        val previousRoomName = outgoingRoom?.name

        // 0 -> 1 invariant: capture real OS baseline BEFORE applying any context settings;
        // on 1 -> 2 switches DeviceBaselineStore preserves the pre-context baseline untouched.
        if (outgoingRoom == null) {
            DeviceBaselineStore.captureIfAbsent(context, roomId)
        } else if (outgoingRoom.id != roomId) {
            // Leaving outgoing context on 1 -> 2 switch: run context-level On-Exit automations
            val incomingMode = targetRoom.profile.resolveActiveMode()
            val allowExitApp = !(incomingMode.autoLaunchAppEnabled && incomingMode.autoLaunchPackage.isNotBlank())
            executeExitActions(
                context = context,
                outgoingRoom = outgoingRoom,
                runExitAutoLaunch = allowExitApp
            )
        }

        // 1. Update Context Engine & Room Repo & Origin tracking
        setActivationOrigin(context, roomId, triggerSource)
        contextEngine.activateRoom(roomId)
        roomRepo.setActiveRoom(roomId)

        // 2. Execute Intelligent Delta-Based Context Transition
        val activeMode = targetRoom.profile.resolveActiveMode()
        val diffResult = TransitionDiffEngine.executeIntelligentTransition(
            context = context,
            outgoingContext = outgoingRoom,
            incomingContext = targetRoom,
            incomingMode = activeMode,
            triggerReason = reason
        )

        // 3. Log activation with rich transition diff summary
        val richReason = if (diffResult.summary.isNotBlank()) "$reason (${diffResult.summary})" else reason
        activationLogRepo.logActivation(
            toProfileName = targetRoom.name,
            fromProfileName = previousRoomName,
            reason = richReason,
            triggerSource = triggerSource
        )

        // 4. Send device notification
        try {
            ContextPulseNotificationManager.getInstance(context).notifyContextChanged(
                fromContextName = previousRoomName,
                toContextName = targetRoom.name,
                reason = reason
            )
        } catch (_: Throwable) {}

        // 5. Update all widgets
        try {
            ContextPulseWidgetProvider.updateAllWidgets(context)
        } catch (_: Throwable) {}

        // 6. Persist active configuration snapshot (never overwrites if preview is active)
        ActiveConfigSnapshotManager.captureCurrentActive(context)

        // 7. Schedule exact or low-drift AlarmManager wakeup for next mode boundary
        ModeScheduleManager.scheduleNextBoundaryAlarm(context)

        return true
    }

    /**
     * Unified deactivation path returning the device to its exact pre-context baseline settings
     * captured before any context was activated (works for 1->0 and 1->2->0), running On-Exit actions,
     * clearing overlays/restrictions, recording the exit reason in Activity History, and refreshing widgets.
     */
    fun deactivateToBaseline(
        context: Context,
        triggerSource: TriggerSource = TriggerSource.MANUAL,
        reason: String = "Context deactivated and returned to baseline settings"
    ): Boolean {
        val roomRepo = RoomProfileRepository.getInstance(context)
        val activationLogRepo = ActivationLogRepository.getInstance(context)
        val contextEngine = ContextEngine.getInstance(context)

        val outgoingRoom = roomRepo.activeRoom.value ?: run {
            DeviceBaselineStore.restoreAndClear(context)
            SystemControllers.applyEyeComfort(context, false)
            AppDrawerOverlayManager.clear(context)
            AppUsageBudgetManager.setActiveContextBudgets(context, null, null, emptyList())
            AppRestrictionMonitor.setRestrictedPackages(emptySet(), null)
            AppRestrictionMonitor.stopContinuousMonitoring()
            FloatingTimerOverlayManager.clearBudgetOverlay(context)
            setActivationOrigin(context, null, null)
            return false
        }

        // 1. Deactivate room state first
        setActivationOrigin(context, null, null)
        contextEngine.deactivateRoom()
        roomRepo.setActiveRoom(null)

        // 2. Clear restrictions & floating overlays cleanly BEFORE running On-Exit actions
        AppUsageBudgetManager.setActiveContextBudgets(context, null, null, emptyList())
        AppRestrictionMonitor.setRestrictedPackages(emptySet(), null)
        AppRestrictionMonitor.stopContinuousMonitoring()
        FloatingTimerOverlayManager.clearBudgetOverlay(context)
        AppDrawerOverlayManager.clear(context)

        // 3. Restore true pre-context device baseline
        DeviceBaselineStore.restoreAndClear(context)
        SystemControllers.applyEyeComfort(context, false)
        ModeScheduleManager.cancelBoundaryAlarm(context)

        // 4. Execute context-level On-Exit automations after baseline restoration
        val exitDelta = executeExitActions(
            context = context,
            outgoingRoom = outgoingRoom,
            runExitAutoLaunch = true
        )

        // 5. Capture baseline active config snapshot & log deactivation with clear reasoning
        ActiveConfigSnapshotManager.captureCurrentActive(context)
        val fullReason = if (exitDelta.isNotEmpty()) {
            "$reason (Baseline restored • ${exitDelta.joinToString(" • ")})"
        } else {
            "$reason (Baseline settings restored)"
        }
        activationLogRepo.logActivation(
            toProfileName = "Baseline (Default)",
            fromProfileName = outgoingRoom.name,
            reason = fullReason,
            triggerSource = triggerSource
        )

        // 6. Notify & refresh all home widgets
        try {
            ContextPulseNotificationManager.getInstance(context).notifyContextChanged(
                fromContextName = outgoingRoom.name,
                toContextName = "Baseline (Default)",
                reason = reason
            )
        } catch (_: Throwable) {}

        try {
            ContextPulseWidgetProvider.updateAllWidgets(context)
        } catch (_: Throwable) {}

        return true
    }

    /**
     * Toggles an active context off (back to baseline) when the same trigger/widget/button
     * is invoked again, or switches/activates the target context when inactive or different.
     */
    fun toggleOrActivateFromTrigger(
        context: Context,
        roomId: String,
        triggerSource: TriggerSource,
        triggerName: String,
        reasonOverride: String? = null
    ): Boolean {
        val roomRepo = RoomProfileRepository.getInstance(context)
        val activeId = roomRepo.activeRoomId.value
        val targetRoom = roomRepo.rooms.value.find { it.id == roomId } ?: return false

        return if (activeId == roomId) {
            val exitReason = reasonOverride ?: when (triggerSource) {
                TriggerSource.QR_CODE -> "QR code re-scanned ($triggerName): deactivated '${targetRoom.name}'"
                TriggerSource.NFC_TAG -> "NFC tag re-tapped ($triggerName): deactivated '${targetRoom.name}'"
                TriggerSource.BLE_BEACON -> "Left BLE beacon range ($triggerName): deactivated '${targetRoom.name}'"
                TriggerSource.MANUAL -> "Tapped '${targetRoom.name}' again ($triggerName): deactivated context"
                TriggerSource.SYSTEM_RESTORE -> "System restore deactivated '${targetRoom.name}'"
            }
            deactivateToBaseline(
                context = context,
                triggerSource = triggerSource,
                reason = exitReason
            )
            val toastText = when (triggerSource) {
                TriggerSource.QR_CODE -> "QR re-scanned: '${targetRoom.name}' deactivated"
                TriggerSource.NFC_TAG -> "NFC re-tapped: '${targetRoom.name}' deactivated"
                else -> "Deactivated '${targetRoom.name}' • Baseline restored"
            }
            Toast.makeText(context, toastText, Toast.LENGTH_SHORT).show()
            true
        } else {
            val enterReason = reasonOverride ?: when (triggerSource) {
                TriggerSource.QR_CODE -> "Activated via QR code scan ($triggerName)"
                TriggerSource.NFC_TAG -> "Activated via NFC tag tap ($triggerName)"
                TriggerSource.BLE_BEACON -> "Activated via BLE beacon ($triggerName)"
                TriggerSource.MANUAL -> "Activated manually ($triggerName)"
                TriggerSource.SYSTEM_RESTORE -> "Restored '${targetRoom.name}'"
            }
            activateProfile(
                context = context,
                roomId = roomId,
                triggerSource = triggerSource,
                reason = enterReason
            )
            Toast.makeText(context, "Activated '${targetRoom.name}'", Toast.LENGTH_SHORT).show()
            true
        }
    }

    private fun executeExitActions(
        context: Context,
        outgoingRoom: ContextItem,
        runExitAutoLaunch: Boolean
    ): List<String> {
        if (SnoozeManager.getInstance(context).isSnoozeActive()) {
            return emptyList()
        }
        val profile = outgoingRoom.profile
        val summary = mutableListOf<String>()

        // 1. Exit Auto-Open App
        if (runExitAutoLaunch && profile.exitAutoLaunchAppEnabled && profile.exitAutoLaunchPackage.isNotBlank()) {
            launchTargetApp(context, profile.exitAutoLaunchPackage)
            val appLabel = profile.exitAutoLaunchAppName.ifBlank { profile.exitAutoLaunchPackage }
            summary.add("Exit opened $appLabel")
        }

        // 2. Exit Auto-Send SMS
        if (profile.exitAutoSmsEnabled &&
            profile.exitAutoSmsRecipients.isNotEmpty() &&
            profile.exitAutoSmsMessage.isNotBlank()
        ) {
            val sent = SmsAutomationHelper.sendAutomatedSms(
                context = context,
                recipients = profile.exitAutoSmsRecipients,
                messageBody = profile.exitAutoSmsMessage,
                dedupeKey = "exit_${outgoingRoom.id}",
                isExitAction = true
            )
            if (sent) {
                summary.add("Exit SMS sent (${profile.exitAutoSmsRecipients.size})")
            }
        }

        // 3. Exit Phone Settings
        if (profile.exitPhoneSettingsEnabled && profile.exitPhoneSettings.hasAnyConfigured()) {
            val exitPhoneResults = SystemControllers.applyPhoneSettings(
                context = context,
                config = profile.exitPhoneSettings,
                allowInteractivePanels = true
            )
            if (exitPhoneResults.isNotEmpty()) {
                summary.add("Exit Phone Settings (${exitPhoneResults.joinToString(", ")})")
            }
        }

        // 4. Exit Sticky Note Overlay
        if (profile.exitStickyNoteEnabled &&
            (profile.exitStickyNoteText.isNotBlank() || profile.exitStickyNoteChecklist.isNotEmpty())
        ) {
            StickyNoteOverlayActivity.show(
                context = context,
                contextName = outgoingRoom.name,
                modeName = "On Exit",
                noteText = profile.exitStickyNoteText,
                checklist = profile.exitStickyNoteChecklist
            )
            summary.add("Exit Sticky Note shown")
        }

        return summary
    }

    /**
     * Reapplies continuous automations for the currently active context (e.g., on scheduled mode
     * boundary transitions, after preview ends, or after snooze ends). Does NOT re-fire one-shot
     * entry/exit actions like Auto-Open App, Sticky Note, or Auto-SMS.
     */
    fun reapplyCurrentActive(context: Context) {
        val roomRepo = RoomProfileRepository.getInstance(context)
        val activeRoom = roomRepo.activeRoom.value
        val snoozeManager = SnoozeManager.getInstance(context)

        if (snoozeManager.isSnoozeActive()) {
            // Temporarily suspended
            DeviceBaselineStore.restoreBrightnessToBaseline(context)
            DeviceBaselineStore.restoreDndToBaseline(context)
            DeviceBaselineStore.restoreOrientationToBaseline(context)
            DeviceBaselineStore.restoreRingerToBaseline(context)
            SystemControllers.applyEyeComfort(context, false)
            AppUsageBudgetManager.setActiveContextBudgets(context, null, null, emptyList())
            AppRestrictionMonitor.setRestrictedPackages(emptySet(), null)
            AppRestrictionMonitor.stopContinuousMonitoring()
            FloatingTimerOverlayManager.clearBudgetOverlay(context)
            AppDrawerOverlayManager.clear(context)
            return
        }

        if (activeRoom != null) {
            val activeMode = activeRoom.profile.resolveActiveMode()

            if (activeMode.brightnessEnabled) {
                SystemControllers.applyBrightness(context, activeMode.brightnessLevel)
            } else {
                DeviceBaselineStore.restoreBrightnessToBaseline(context)
            }

            if (activeMode.dndEnabled) {
                SystemControllers.applyDndMode(context, activeMode.dndMode)
            } else {
                DeviceBaselineStore.restoreDndToBaseline(context)
            }

            if (activeMode.eyeComfortEnabled) {
                SystemControllers.applyEyeComfort(context, true, activeMode.eyeComfortLevel)
            } else {
                SystemControllers.applyEyeComfort(context, false)
            }

            if (activeMode.phoneSettingsEnabled && activeMode.phoneSettings.hasAnyConfigured()) {
                val cfg = activeMode.phoneSettings
                if (cfg.orientationLocked == com.contextpulse.phase0.model.ToggleSettingAction.UNCHANGED) {
                    DeviceBaselineStore.restoreOrientationToBaseline(context)
                }
                if (cfg.ringerVolume == com.contextpulse.phase0.model.RingerVolumeAction.UNCHANGED) {
                    DeviceBaselineStore.restoreRingerToBaseline(context)
                }
                SystemControllers.applyPhoneSettings(context, cfg, allowInteractivePanels = false)
            } else {
                DeviceBaselineStore.restoreOrientationToBaseline(context)
                DeviceBaselineStore.restoreRingerToBaseline(context)
            }

            val hasRestricted = activeMode.appRestrictionsEnabled &&
                (activeMode.restrictedApps.isNotEmpty() || activeMode.appBudgets.isNotEmpty())

            if (hasRestricted) {
                AppUsageBudgetManager.setActiveContextBudgets(
                    context = context,
                    contextId = activeRoom.id,
                    contextName = activeRoom.name,
                    budgets = activeMode.appBudgets,
                    modeId = activeMode.id
                )
                AppRestrictionMonitor.setRestrictedPackages(
                    packages = activeMode.restrictedApps.toSet(),
                    roomName = activeRoom.name,
                    modeId = activeMode.id
                )
                AppRestrictionMonitor.startContinuousMonitoring(context, 200L)
            } else {
                AppUsageBudgetManager.setActiveContextBudgets(context, null, null, emptyList())
                AppRestrictionMonitor.setRestrictedPackages(emptySet(), null)
                AppRestrictionMonitor.stopContinuousMonitoring()
                FloatingTimerOverlayManager.clearBudgetOverlay(context)
            }

            // Sync App Drawer floating overlay with active mode
            AppDrawerOverlayManager.syncForMode(context, activeRoom.name, activeMode)

            ModeScheduleManager.scheduleNextBoundaryAlarm(context)
        } else {
            DeviceBaselineStore.restoreBrightnessToBaseline(context)
            DeviceBaselineStore.restoreDndToBaseline(context)
            DeviceBaselineStore.restoreOrientationToBaseline(context)
            DeviceBaselineStore.restoreRingerToBaseline(context)
            SystemControllers.applyEyeComfort(context, false)
            AppUsageBudgetManager.setActiveContextBudgets(context, null, null, emptyList())
            AppRestrictionMonitor.setRestrictedPackages(emptySet(), null)
            AppRestrictionMonitor.stopContinuousMonitoring()
            FloatingTimerOverlayManager.clearBudgetOverlay(context)
            AppDrawerOverlayManager.clear(context)
            ModeScheduleManager.cancelBoundaryAlarm(context)
        }
    }

    fun launchTargetApp(context: Context, packageName: String) {
        if (packageName.isBlank()) return
        try {
            val pm = context.packageManager
            val launchIntent = pm.getLaunchIntentForPackage(packageName)
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                context.startActivity(launchIntent)
            } else {
                val intent = Intent(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_LAUNCHER)
                    setPackage(packageName)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                }
                context.startActivity(intent)
            }
        } catch (_: Exception) {
        }
    }

    /**
     * Applies automations of a specific mode directly for real-time live preview.
     */
    fun previewModeAutomations(
        context: Context,
        contextName: String,
        mode: ContextTimeframeMode
    ) {
        ActiveConfigSnapshotManager.startPreview(context, contextName, mode)
    }

    /**
     * Restores device state after a mode preview session ends.
     */
    fun restoreAfterPreview(context: Context, restoreRoomId: String? = null) {
        ActiveConfigSnapshotManager.endPreview(context)
    }
}
