package lt.oranges.orangtask.core.network

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TokenStore @Inject constructor(@ApplicationContext context: Context) : SessionTokenAccess {

    private val prefs: SharedPreferences = EncryptedSharedPreferences.create(
        context,
        "auth_tokens",
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )
    private val lock = Any()
    @Volatile private var tokens = SessionTokens(
        prefs.getString(KEY_ACCESS, null), prefs.getString(KEY_REFRESH, null), 0L,
    )
    private val _sessionExpired = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val _sessionChanges = MutableStateFlow(0L)

    val sessionExpired: SharedFlow<Unit> = _sessionExpired
    /** Replayed on collection, including while no activity is running. */
    val sessionChanges: StateFlow<Long> = _sessionChanges.asStateFlow()
    val sessionRevision: Long get() = tokens.revision
    override val accessToken: String? get() = tokens.accessToken
    override val refreshToken: String? get() = tokens.refreshToken
    override fun snapshot(): SessionTokens = tokens

    var pinVerifiedUntil: Long
        get() = prefs.getLong(KEY_PIN_UNTIL, 0L)
        set(value) = synchronized(lock) {
            persist(prefs.edit().putLong(KEY_PIN_UNTIL, value))
            changed()
        }

    var cachedUserJson: String?
        get() = prefs.getString(KEY_USER, null)
        set(value) = synchronized(lock) { setCachedUser(value) }

    val hasSession: Boolean get() = !refreshToken.isNullOrBlank()
    val pinUnlockValid: Boolean get() = System.currentTimeMillis() < pinVerifiedUntil

    fun markPinVerified(expectedRevision: Long? = null): Boolean = synchronized(lock) {
        if (expectedRevision != null && tokens.revision != expectedRevision) return false
        pinVerifiedUntil = System.currentTimeMillis() + PIN_TTL_MS
        true
    }

    fun storeTokens(access: String?, refresh: String?) = synchronized(lock) {
        val old = tokens
        val nextRefresh = refresh ?: old.refreshToken
        val newLogin = nextRefresh != old.refreshToken
        val next = SessionTokens(access ?: old.accessToken, nextRefresh, old.revision + if (newLogin) 1 else 0)
        val editor = prefs.edit().putString(KEY_ACCESS, next.accessToken).putString(KEY_REFRESH, next.refreshToken)
        if (newLogin) editor.remove(KEY_USER).remove(KEY_PIN_UNTIL)
        persist(editor)
        tokens = next
        if (newLogin) changed()
    }

    /** Stores the tokens and user in one durable write before announcing the login. */
    fun installSession(access: String, refresh: String, userJson: String?) = synchronized(lock) {
        require(access.isNotBlank() && refresh.isNotBlank())
        persist(prefs.edit().putString(KEY_ACCESS, access).putString(KEY_REFRESH, refresh)
            .putString(KEY_USER, userJson).remove(KEY_PIN_UNTIL))
        tokens = SessionTokens(access, refresh, tokens.revision + 1)
        changed()
    }

    override fun replaceAccessToken(expectedRevision: Long, access: String): Boolean = synchronized(lock) {
        if (tokens.revision != expectedRevision || !hasSession) return false
        persist(prefs.edit().putString(KEY_ACCESS, access))
        tokens = tokens.copy(accessToken = access)
        true
    }

    fun cacheUserIfCurrent(expectedRevision: Long, userJson: String): Boolean = synchronized(lock) {
        if (tokens.revision != expectedRevision || !hasSession) return false
        setCachedUser(userJson)
        true
    }

    fun clear() = synchronized(lock) { clearLocked() }

    fun clearIfCurrent(expectedRevision: Long, allowExpired: Boolean = false): Boolean = synchronized(lock) {
        if (tokens.revision != expectedRevision && (!allowExpired || hasSession)) return false
        clearLocked()
        true
    }

    override fun expireSession(expectedRevision: Long): Boolean = synchronized(lock) {
        if (tokens.revision != expectedRevision) return false
        // Retain account identity and its offline edits for a same-account phone handoff.
        // Explicit logout still clears the profile and Room cache.
        clearLocked(keepCachedUser = true)
        _sessionExpired.tryEmit(Unit)
        true
    }

    fun notifySessionExpired() {
        expireSession(sessionRevision)
    }

    private fun setCachedUser(value: String?) {
        if (prefs.getString(KEY_USER, null) == value) return
        persist(prefs.edit().putString(KEY_USER, value))
        changed()
    }

    private fun clearLocked(keepCachedUser: Boolean = false) {
        val editor = prefs.edit().remove(KEY_ACCESS).remove(KEY_REFRESH).remove(KEY_PIN_UNTIL)
        if (!keepCachedUser) editor.remove(KEY_USER)
        persist(editor)
        tokens = SessionTokens(null, null, tokens.revision + 1)
        changed()
    }

    private fun changed() { _sessionChanges.value += 1 }

    private fun persist(editor: SharedPreferences.Editor) {
        check(editor.commit()) { "Unable to persist the session" }
    }

    companion object {
        private const val KEY_ACCESS = "access_token"
        private const val KEY_REFRESH = "refresh_token"
        private const val KEY_PIN_UNTIL = "pin_verified_until"
        private const val KEY_USER = "cached_user"
        private const val PIN_TTL_MS = 7L * 24 * 60 * 60 * 1000
    }
}
