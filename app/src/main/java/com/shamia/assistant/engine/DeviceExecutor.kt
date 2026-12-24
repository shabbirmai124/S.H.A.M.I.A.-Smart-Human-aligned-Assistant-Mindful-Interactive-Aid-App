package com.shamia.assistant.engine

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import com.shamia.assistant.model.DeviceActionType
import com.shamia.assistant.model.DeviceControlState
import com.shamia.assistant.model.PendingAction

object DeviceExecutor {

    private const val TAG = "ShamiaDeviceExecutor"

    /**
     * Reads real Android Do Not Disturb status so the HUD tile reflects actual OS state.
     */
    fun readSystemDndEnabled(context: Context): Boolean? {
        return runCatching {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (!nm.isNotificationPolicyAccessGranted) return@runCatching null
            nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
        }.getOrNull()
    }

    /**
     * Finds the camera ID that actually owns a physical flash LED (preferring rear camera).
     */
    private fun findFlashCameraId(cm: CameraManager): String? {
        var fallbackFlashId: String? = null
        for (id in cm.cameraIdList) {
            val chars = runCatching { cm.getCameraCharacteristics(id) }.getOrNull() ?: continue
            val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            if (!hasFlash) continue
            val facing = chars.get(CameraCharacteristics.LENS_FACING)
            if (facing == CameraCharacteristics.LENS_FACING_BACK) {
                return id
            }
            if (fallbackFlashId == null) {
                fallbackFlashId = id
            }
        }
        return fallbackFlashId
    }

    /**
     * Pure executor-layer permission gate. Rejects DENY always and ASK unless explicitly confirmed.
     */
    fun checkPermissionVault(
        capability: com.shamia.assistant.model.PermissionCapability,
        policies: Map<com.shamia.assistant.model.PermissionCapability, com.shamia.assistant.model.PermissionPolicy>,
        userConfirmed: Boolean
    ): String? {
        val policy = policies[capability] ?: com.shamia.assistant.model.PermissionPolicy.ASK
        return when (policy) {
            com.shamia.assistant.model.PermissionPolicy.DENY ->
                "Blocked by Permission Vault: ${capability.label} policy is DENY."
            com.shamia.assistant.model.PermissionPolicy.ASK ->
                if (userConfirmed) null
                else "Blocked by Permission Vault: ${capability.label} requires user confirmation (ASK)."
            com.shamia.assistant.model.PermissionPolicy.ALWAYS -> null
        }
    }

    fun execute(
        context: Context,
        action: PendingAction,
        currentControls: DeviceControlState,
        policies: Map<com.shamia.assistant.model.PermissionCapability, com.shamia.assistant.model.PermissionPolicy> = emptyMap(),
        userConfirmed: Boolean = false,
        onControlsUpdated: (DeviceControlState) -> Unit,
        onBrightnessRequested: (Int) -> Unit = {},
        onScreenTorchRequested: (Boolean) -> Unit = {}
    ): String {
        checkPermissionVault(action.capability, policies, userConfirmed)?.let { rejection ->
            Log.w(TAG, rejection)
            return rejection
        }

        return when (action.type) {
            DeviceActionType.DIAL_CONTACT -> {
                val digits = IntentEngine.validatePhoneNumber(action.targetValue)
                    ?: return "No valid phone number provided — please enter digits before dialing."
                val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$digits")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val launched = runCatching { context.startActivity(intent); true }.getOrDefault(false)
                if (launched) "Opened Android Phone Dialer for $digits."
                else "No phone dialer app is available on this device for $digits."
            }

            DeviceActionType.OPEN_APP -> {
                val url = action.targetValue
                if (url.startsWith("https://", ignoreCase = true)) {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    val launched = runCatching { context.startActivity(intent); true }.getOrDefault(false)
                    val appName = action.title.removePrefix("Open ").trim()
                    if (launched) "Launched $appName."
                    else "Could not open $appName — no matching app or browser is installed."
                } else {
                    "Unsupported launch scheme blocked."
                }
            }

            DeviceActionType.TOGGLE_WIFI -> {
                val next = action.toggleState
                onControlsUpdated(currentControls.copy(wifi = next))
                val panelIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    Intent(Settings.Panel.ACTION_WIFI)
                } else {
                    Intent(Settings.ACTION_WIFI_SETTINGS)
                }.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                val opened = runCatching { context.startActivity(panelIntent); true }.getOrDefault(false)
                if (opened) "Wi-Fi ${if (next) "enabled" else "disabled"} in HUD and Android Wi-Fi panel opened."
                else "Wi-Fi ${if (next) "enabled" else "disabled"} in HUD (Wi-Fi settings panel unavailable on this device)."
            }

            DeviceActionType.TOGGLE_BLUETOOTH -> {
                val next = action.toggleState
                onControlsUpdated(currentControls.copy(bluetooth = next))
                val btIntent = Intent(Settings.ACTION_BLUETOOTH_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val opened = runCatching { context.startActivity(btIntent); true }.getOrDefault(false)
                if (opened) "Bluetooth ${if (next) "enabled" else "disabled"} in HUD and Bluetooth settings opened."
                else "Bluetooth ${if (next) "enabled" else "disabled"} in HUD (Bluetooth settings unavailable on this device)."
            }

            DeviceActionType.TOGGLE_DND -> {
                val next = action.toggleState
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                if (!nm.isNotificationPolicyAccessGranted) {
                    val settingsIntent = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    val opened = runCatching { context.startActivity(settingsIntent); true }.getOrDefault(false)
                    if (opened) {
                        "Grant 'Do Not Disturb' access to S.H.A.M.I.A. in the Settings screen that just opened, then tap DND again."
                    } else {
                        "Do Not Disturb access is required, and Settings could not be opened on this device."
                    }
                } else {
                    val applied = runCatching {
                        nm.setInterruptionFilter(
                            if (next) NotificationManager.INTERRUPTION_FILTER_PRIORITY
                            else NotificationManager.INTERRUPTION_FILTER_ALL
                        )
                        true
                    }.onFailure {
                        Log.e(TAG, "Failed to update Android DND interruption filter", it)
                    }.getOrDefault(false)

                    if (applied) {
                        onControlsUpdated(currentControls.copy(dnd = next))
                        "Android Do Not Disturb turned ${if (next) "ON" else "OFF"}."
                    } else {
                        "Could not change Do Not Disturb mode on this Android device."
                    }
                }
            }

            DeviceActionType.TOGGLE_FLASHLIGHT -> {
                val next = action.toggleState
                val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
                val flashId = runCatching { findFlashCameraId(cm) }.getOrNull()
                if (flashId != null) {
                    val switched = runCatching {
                        cm.setTorchMode(flashId, next)
                        true
                    }.onFailure {
                        Log.e(TAG, "setTorchMode failed for camera $flashId", it)
                    }.getOrDefault(false)

                    if (switched) {
                        onScreenTorchRequested(false)
                        onControlsUpdated(currentControls.copy(flashlight = next))
                        "Device rear LED torch turned ${if (next) "ON" else "OFF"}."
                    } else {
                        // Camera flash busy or restricted — fall back to high-luminance Screen Torch
                        onScreenTorchRequested(next)
                        onControlsUpdated(currentControls.copy(flashlight = next))
                        if (next) "Hardware LED busy — activated full-brightness Screen Torch." else "Screen Torch turned OFF."
                    }
                } else {
                    // Device/emulator has no physical rear flash LED — provide real full-brightness Screen Torch
                    onScreenTorchRequested(next)
                    onControlsUpdated(currentControls.copy(flashlight = next))
                    if (next) "No rear flash LED detected — activated full-brightness Screen Torch." else "Screen Torch turned OFF."
                }
            }

            DeviceActionType.SET_BRIGHTNESS -> {
                val pct = action.numericValue.coerceIn(10, 100)
                onControlsUpdated(currentControls.copy(brightnessPct = pct))
                onBrightnessRequested(pct)
                "Screen luminance adjusted to $pct%."
            }

            DeviceActionType.SET_ALARM -> {
                "Alarm '${action.title.removePrefix("Set ").trim()}' armed for ${action.targetValue}."
            }

            DeviceActionType.PLAY_MUSIC -> {
                "Ambient audio synthesis started."
            }

            DeviceActionType.ADD_TASK -> "Task added to local ledger."
            DeviceActionType.CLEAR_COMPLETED_TASKS -> "Completed tasks cleared from ledger."
            DeviceActionType.ADD_NOTE -> "Note archived to local ledger."
        }
    }
}
