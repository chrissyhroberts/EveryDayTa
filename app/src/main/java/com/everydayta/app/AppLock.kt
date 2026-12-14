package com.everydayta.app

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.setContent
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.core.content.ContextCompat

object AppLock {
    private val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG or
        BiometricManager.Authenticators.DEVICE_CREDENTIAL

    fun authenticate(
        activity: FragmentActivity,
        title: String,
        subtitle: String,
        onSuccess: () -> Unit,
        onFailure: (String) -> Unit
    ) {
        if (BiometricManager.from(activity).canAuthenticate(authenticators) !=
            BiometricManager.BIOMETRIC_SUCCESS) {
            onFailure("Set up a fingerprint, strong biometric or device screen lock in Android settings")
            return
        }
        val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onSuccess()
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) =
                    onFailure(errString.toString())
            })
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle(title)
                .setSubtitle(subtitle)
                .setAllowedAuthenticators(authenticators)
                .build()
        )
    }
}

/** Wrap every user-facing Activity so no app content is displayed while locked. */
fun FragmentActivity.setAppLockedContent(content: @Composable () -> Unit) {
    applyScreenshotProtection()
    setContent {
        EveryDayTaTheme {
            AppLockGate(this@setAppLockedContent, content)
        }
    }
}

@Composable
private fun AppLockGate(activity: FragmentActivity, content: @Composable () -> Unit) {
    if (LocalInspectionMode.current) {
        content()
        return
    }
    var unlocked by remember(activity) { mutableStateOf(false) }
    var promptInFlight by remember(activity) { mutableStateOf(false) }
    var attemptedThisResume by remember(activity) { mutableStateOf(false) }
    var error by remember(activity) { mutableStateOf<String?>(null) }

    fun requestUnlock() {
        if (promptInFlight || unlocked) return
        promptInFlight = true
        error = null
        AppLock.authenticate(
            activity,
            title = "Unlock EveryDayTa",
            subtitle = "Use your fingerprint or device screen lock",
            onSuccess = {
                promptInFlight = false
                unlocked = true
                error = null
            },
            onFailure = { reason ->
                promptInFlight = false
                error = reason
            }
        )
    }

    val currentUnlocked by rememberUpdatedState(unlocked)
    val currentPromptInFlight by rememberUpdatedState(promptInFlight)
    val currentAttempted by rememberUpdatedState(attemptedThisResume)
    val currentRequest by rememberUpdatedState { requestUnlock() }
    DisposableEffect(activity) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    if (!currentUnlocked && !currentPromptInFlight && !currentAttempted) {
                        attemptedThisResume = true
                        currentRequest()
                    }
                }
                Lifecycle.Event.ON_STOP -> {
                    if (!currentPromptInFlight) {
                        unlocked = false
                        attemptedThisResume = false
                    }
                }
                else -> Unit
            }
        }
        activity.lifecycle.addObserver(observer)
        onDispose { activity.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(activity) {
        if (activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
            !unlocked && !promptInFlight && !attemptedThisResume) {
            attemptedThisResume = true
            requestUnlock()
        }
    }

    if (unlocked) {
        content()
    } else {
        Surface(Modifier.fillMaxSize(), color = DayStyle.canvas) {
            Column(
                Modifier.fillMaxSize().padding(28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                EveryDayTaHeading()
                Text("EveryDayTa is locked")
                Text(error ?: "Unlock with your fingerprint or device screen lock to continue.")
                Button(onClick = {
                    attemptedThisResume = true
                    requestUnlock()
                }) { Text("Unlock") }
                TextButton(onClick = {
                    activity.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
                }) { Text("Open Android security settings") }
            }
        }
    }
}
