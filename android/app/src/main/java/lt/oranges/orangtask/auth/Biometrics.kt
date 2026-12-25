// the watch shares this file but never locks, so only the phone asks for the permission
@file:SuppressLint("MissingPermission")

package lt.oranges.orangtask.auth

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal

/** Android has one dialog for fingerprint and face since version 10. */
@Suppress("DEPRECATION")
fun canUseBiometrics(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < 29) return false
    val manager = context.getSystemService(BiometricManager::class.java) ?: return false
    val state = if (Build.VERSION.SDK_INT >= 30) manager.canAuthenticate(Authenticators.BIOMETRIC_WEAK) else manager.canAuthenticate()
    return state == BiometricManager.BIOMETRIC_SUCCESS
}

/** Cancel the signal to close the dialog. */
fun askBiometrics(context: Context, title: String, usePin: String, onEnd: (Boolean) -> Unit): CancellationSignal? {
    if (Build.VERSION.SDK_INT < 29) return null
    val signal = CancellationSignal()
    BiometricPrompt.Builder(context)
        .setTitle(title)
        // a face alone is enough, no extra tap
        .setConfirmationRequired(false)
        .setNegativeButton(usePin, context.mainExecutor) { _, _ -> onEnd(false) }
        .apply { if (Build.VERSION.SDK_INT >= 30) setAllowedAuthenticators(Authenticators.BIOMETRIC_WEAK) }
        .build()
        .authenticate(signal, context.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onEnd(true)
            override fun onAuthenticationError(code: Int, message: CharSequence?) = onEnd(false)
        })
    return signal
}
