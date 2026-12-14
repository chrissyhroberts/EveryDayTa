package com.everydayta.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurityPolicyTest {
    @Test fun highRiskActionsRequireFreshAuthentication() {
        assertTrue(SecurityPolicy.requiresFreshAuthentication(SensitiveAction.ENABLE_GLOBAL_SHARING))
        assertTrue(SecurityPolicy.requiresFreshAuthentication(SensitiveAction.EXPORT_DATA))
        assertTrue(SecurityPolicy.requiresFreshAuthentication(SensitiveAction.DELETE_DATA))
        assertFalse(SecurityPolicy.requiresFreshAuthentication(SensitiveAction.ROUTINE_ENTRY))
        assertFalse(SecurityPolicy.requiresFreshAuthentication(SensitiveAction.DISABLE_SHARING))
    }

    @Test fun backgroundAndWidgetEntryDoNotRequireExtraPrompt() {
        assertTrue(SecurityPolicy.canProceedWithoutAuthentication(SensitiveAction.BACKGROUND_SYNC, false))
        assertTrue(SecurityPolicy.canProceedWithoutAuthentication(SensitiveAction.WIDGET_ENTRY, false))
        assertTrue(SecurityPolicy.canProceedWithoutAuthentication(SensitiveAction.DISABLE_SHARING, true))
        assertFalse(SecurityPolicy.canProceedWithoutAuthentication(SensitiveAction.DISABLE_SHARING, false))
    }
}
