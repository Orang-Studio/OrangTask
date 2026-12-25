package lt.oranges.orangtask.auth

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** Time since the phone started, nobody can turn it back like the clock. */
internal data class Moment(val boot: Int, val elapsed: Long) {
    /** null after a restart, how long the phone was off is unknown */
    fun until(now: Moment): Long? = (now.elapsed - elapsed).takeIf { boot == now.boot && it >= 0 }

    override fun toString() = "$boot:$elapsed"

    companion object {
        fun of(text: String?): Moment? = text?.split(":")?.let { (boot, elapsed) -> Moment(boot.toInt(), elapsed.toLong()) }

        fun clock(context: Context): () -> Moment {
            val boot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)
            return { Moment(boot, SystemClock.elapsedRealtime()) }
        }
    }
}

private const val SECOND = 1000L

internal fun waitAfter(wrongTries: Int): Long = when (wrongTries) {
    in 0..4 -> 0
    5 -> 30 * SECOND
    6 -> 60 * SECOND
    7 -> 5 * 60 * SECOND
    8 -> 15 * 60 * SECOND
    else -> 60 * 60 * SECOND
}

/** Slow on purpose, a PIN has few digits. */
internal fun hashPin(pin: String, salt: ByteArray = ByteArray(16).also(SecureRandom()::nextBytes)): String {
    val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(pin.toCharArray(), salt, 150_000, 256))
    return Base64.getEncoder().run { encodeToString(salt) + ":" + encodeToString(key.encoded) }
}

/** Knows if the PIN has to be asked. The prefs are encrypted with a key from the Android Keystore. */
class AppLock internal constructor(private val prefs: SharedPreferences, private val now: () -> Moment) {
    private var visible = false
    private var leftAt: Moment? = Moment.of(prefs.getString(LEFT, null))

    /** How long the app may be away before it locks. */
    var lockAfter by mutableStateOf(prefs.getLong(LOCK_AFTER, 0))
        private set
    var biometrics by mutableStateOf(prefs.getBoolean(BIOMETRICS, true))
        private set

    // without a leave time the app was killed while open, so ask again
    var open by mutableStateOf(leftAt != null && inTime())
        private set

    /** Also right while the app is in the background. */
    val openNow: Boolean @Synchronized get() = open && inTime()

    private fun inTime(): Boolean {
        val away = (leftAt ?: return true).until(now())
        return away != null && away < lockAfter
    }

    @Synchronized fun appLeft() {
        visible = false
        if (!open) return
        if (lockAfter == 0L) return close()
        leftAt = now()
        prefs.edit().putString(LEFT, leftAt.toString()).commit()
    }

    @Synchronized fun appShown() {
        visible = true
        if (!open) return
        if (!inTime()) return close()
        leftAt = null
        prefs.edit().remove(LEFT).commit()
    }

    /** An answer that arrives after the app was left must not open it. */
    @Synchronized fun unlock() {
        if (!visible) return
        prefs.edit().remove(TRIES).remove(TRIED_AT).commit()
        open = true
    }

    private fun close() {
        open = false
        leftAt = null
        prefs.edit().remove(LEFT).commit()
    }

    val knowsPin: Boolean get() = prefs.contains(HASH)

    fun knows(version: String?): Boolean = version != null && knowsPin && version == prefs.getString(VERSION, null)

    @Synchronized fun remember(hash: String, version: String?) {
        prefs.edit().putString(HASH, hash).putString(VERSION, version).commit()
    }

    /** null when this phone does not know the PIN yet */
    fun matches(pin: String): Boolean? = prefs.getString(HASH, null)?.let {
        val salt = Base64.getDecoder().decode(it.substringBefore(":"))
        MessageDigest.isEqual(hashPin(pin, salt).toByteArray(), it.toByteArray())
    }

    /** The PIN may have been changed or removed on another device. */
    @Synchronized fun follow(enabled: Boolean, version: String?) {
        if (!enabled) forgetPin()
        else if (version != null && knowsPin && !knows(version)) forget()
    }

    private fun forgetPin() {
        if (knowsPin || prefs.contains(TRIES)) prefs.edit().remove(HASH).remove(VERSION).remove(TRIES).remove(TRIED_AT).commit()
    }

    @Synchronized fun forget() {
        forgetPin()
        close()
    }

    @Synchronized fun reset() {
        forget()
        prefs.edit().remove(LOCK_AFTER).remove(BIOMETRICS).commit()
        lockAfter = 0
        biometrics = true
    }

    @Synchronized fun wrongTry() {
        prefs.edit().putInt(TRIES, prefs.getInt(TRIES, 0) + 1).putString(TRIED_AT, now().toString()).commit()
    }

    fun waitLeft(): Long {
        val last = Moment.of(prefs.getString(TRIED_AT, null)) ?: return 0
        val now = now()
        // a restart starts the wait again
        return (waitAfter(prefs.getInt(TRIES, 0)) - (last.until(now) ?: now.elapsed)).coerceAtLeast(0)
    }

    fun changeLockAfter(millis: Long) {
        prefs.edit().putLong(LOCK_AFTER, millis).commit()
        lockAfter = millis
    }

    fun changeBiometrics(on: Boolean) {
        prefs.edit().putBoolean(BIOMETRICS, on).commit()
        biometrics = on
    }

    private companion object {
        const val LEFT = "lock_left_at"
        const val LOCK_AFTER = "lock_after"
        const val BIOMETRICS = "lock_biometrics"
        const val HASH = "pin_hash"
        const val VERSION = "pin_version"
        const val TRIES = "pin_tries"
        const val TRIED_AT = "pin_tried_at"
    }
}
