package com.shamia.assistant

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.shamia.assistant.engine.DeviceExecutor
import com.shamia.assistant.model.DeviceActionType
import com.shamia.assistant.model.DeviceControlState
import com.shamia.assistant.model.PendingAction
import com.shamia.assistant.model.PermissionCapability
import com.shamia.assistant.model.PermissionPolicy
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DeviceExecutorVaultTest {

    @Test
    fun checkPermissionVaultEnforcesDenyAndUnconfirmedAsk() {
        val deny = mapOf(PermissionCapability.DIAL_CONTACT to PermissionPolicy.DENY)
        assertTrue(
            DeviceExecutor.checkPermissionVault(PermissionCapability.DIAL_CONTACT, deny, userConfirmed = true)
                ?.contains("DENY") == true
        )

        val ask = mapOf(PermissionCapability.DIAL_CONTACT to PermissionPolicy.ASK)
        assertTrue(
            DeviceExecutor.checkPermissionVault(PermissionCapability.DIAL_CONTACT, ask, userConfirmed = false)
                ?.contains("ASK") == true
        )
        assertNull(
            DeviceExecutor.checkPermissionVault(PermissionCapability.DIAL_CONTACT, ask, userConfirmed = true)
        )

        val always = mapOf(PermissionCapability.DIAL_CONTACT to PermissionPolicy.ALWAYS)
        assertNull(
            DeviceExecutor.checkPermissionVault(PermissionCapability.DIAL_CONTACT, always, userConfirmed = false)
        )
    }

    @Test
    fun executeBlocksDirectCallerWhenPolicyIsDenyOrUnconfirmedAsk() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val action = PendingAction(
            id = "test-1",
            type = DeviceActionType.DIAL_CONTACT,
            capability = PermissionCapability.DIAL_CONTACT,
            title = "Dial",
            detail = "Dial test",
            targetValue = "1234567890"
        )
        val denyRes = DeviceExecutor.execute(
            context = context,
            action = action,
            currentControls = DeviceControlState(),
            policies = mapOf(PermissionCapability.DIAL_CONTACT to PermissionPolicy.DENY),
            userConfirmed = true,
            onControlsUpdated = {}
        )
        assertTrue(denyRes.contains("Blocked by Permission Vault"))

        val askUnconfirmedRes = DeviceExecutor.execute(
            context = context,
            action = action,
            currentControls = DeviceControlState(),
            policies = mapOf(PermissionCapability.DIAL_CONTACT to PermissionPolicy.ASK),
            userConfirmed = false,
            onControlsUpdated = {}
        )
        assertTrue(askUnconfirmedRes.contains("Blocked by Permission Vault"))
    }
}
