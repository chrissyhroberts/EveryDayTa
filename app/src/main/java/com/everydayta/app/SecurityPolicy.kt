package com.everydayta.app

enum class LockTimeoutMinutes(val minutes: Int) {
    IMMEDIATE(0), ONE(1), FIVE(5), FIFTEEN(15)
}

enum class SensitiveAction {
    COLD_START,
    RETURN_AFTER_TIMEOUT,
    ENABLE_GLOBAL_SHARING,
    ENABLE_TRACKER_SHARING,
    CHANGE_DESTINATION,
    DISCONNECT_DESTINATION,
    CHANGE_PARTICIPANT,
    EXPORT_DATA,
    DELETE_DATA,
    CHANGE_SECURITY_SETTINGS,
    ROUTINE_ENTRY,
    DISABLE_SHARING,
    BACKGROUND_SYNC,
    WIDGET_ENTRY
}

object SecurityPolicy {
    fun requiresFreshAuthentication(action: SensitiveAction): Boolean = when (action) {
        SensitiveAction.COLD_START,
        SensitiveAction.RETURN_AFTER_TIMEOUT,
        SensitiveAction.ENABLE_GLOBAL_SHARING,
        SensitiveAction.ENABLE_TRACKER_SHARING,
        SensitiveAction.CHANGE_DESTINATION,
        SensitiveAction.DISCONNECT_DESTINATION,
        SensitiveAction.CHANGE_PARTICIPANT,
        SensitiveAction.EXPORT_DATA,
        SensitiveAction.DELETE_DATA,
        SensitiveAction.CHANGE_SECURITY_SETTINGS -> true
        else -> false
    }

    fun canProceedWithoutAuthentication(action: SensitiveAction, appUnlocked: Boolean): Boolean = when {
        action == SensitiveAction.BACKGROUND_SYNC -> true
        action == SensitiveAction.WIDGET_ENTRY -> true
        action == SensitiveAction.DISABLE_SHARING && appUnlocked -> true
        action == SensitiveAction.ROUTINE_ENTRY && appUnlocked -> true
        else -> false
    }
}
