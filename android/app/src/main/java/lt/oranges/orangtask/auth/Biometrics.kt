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
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

private const val STORE = "AndroidKeyStore"
private const val FINGERS = "app_lock_fingers"

/** Android has one dialog for fingerprint and face since version 10. */
@Suppress("DEPRECATION")
fun canUseBiometrics(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < 29) return false
    val manager = context.getSystemService(BiometricManager::class.java) ?: return false
    val state = if (Build.VERSION.SDK_INT >= 30) manager.canAuthenticate(Authenticators.BIOMETRIC_WEAK) else manager.canAuthenticate()
    return state == BiometricManager.BIOMETRIC_SUCCESS
}

/** Android breaks this key when a finger is added, it can only be made while there is one. */
private fun makeFingersKey(): Boolean = runCatching {
    KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE).run {
        init(
            KeyGenParameterSpec.Builder(FINGERS, KeyProperties.PURPOSE_ENCRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setUserAuthenticationRequired(true)
                .setInvalidatedByBiometricEnrollment(true)
                .build(),
        )
        generateKey()
    }
}.isSuccess

private fun forgetFingers() {
    runCatching { KeyStore.getInstance(STORE).apply { load(null) }.deleteEntry(FINGERS) }
}

/** Call it when the PIN was typed, the fingers on this phone may open the app from now on. */
fun trustFingers() {
    if (Build.VERSION.SDK_INT < 29) return
    forgetFingers()
    makeFingersKey()
}

/** False when a finger was added since the PIN was last typed. */
fun fingersAreTrusted(): Boolean = runCatching {
    val key = KeyStore.getInstance(STORE).apply { load(null) }.getKey(FINGERS, null) as SecretKey?
    if (key != null) Cipher.getInstance("AES/GCM/NoPadding").init(Cipher.ENCRYPT_MODE, key)
    // no fingers back then, any there now are new
    else if (makeFingersKey()) return false.also { forgetFingers() }
}.isSuccess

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
