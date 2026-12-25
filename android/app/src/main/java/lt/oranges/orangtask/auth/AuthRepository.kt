package lt.oranges.orangtask.auth

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import lt.oranges.orangtask.BuildConfig
import lt.oranges.orangtask.R
import lt.oranges.orangtask.core.i18n.AppStrings
import lt.oranges.orangtask.core.i18n.LocalePreferences
import lt.oranges.orangtask.core.db.OrangDb
import lt.oranges.orangtask.core.network.AuthApi
import lt.oranges.orangtask.core.network.AuthResponse
import lt.oranges.orangtask.core.network.CodeRequest
import lt.oranges.orangtask.core.network.DemoRequest
import lt.oranges.orangtask.core.network.EmailCodeRequest
import lt.oranges.orangtask.core.network.EmailRequest
import lt.oranges.orangtask.core.network.LoginRequest
import lt.oranges.orangtask.core.network.LogoutRequest
import lt.oranges.orangtask.core.network.MeResponse
import lt.oranges.orangtask.core.network.PinRequest
import lt.oranges.orangtask.core.network.RegisterRequest
import lt.oranges.orangtask.core.network.ResetPasswordRequest
import lt.oranges.orangtask.core.network.SessionCacheGuard
import lt.oranges.orangtask.core.network.TimezoneRequest
import lt.oranges.orangtask.core.network.TokenStore
import lt.oranges.orangtask.core.network.UserDto
import lt.oranges.orangtask.core.network.isWrongPin
import lt.oranges.orangtask.core.sync.OfflineQueue
import java.io.IOException
import java.time.ZoneId
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

sealed interface LoginOutcome {
    data class Success(val user: UserDto?) : LoginOutcome
    data object RequiresPin : LoginOutcome
    data object RequiresEmail2fa : LoginOutcome
    data object RequiresEmailVerification : LoginOutcome
}

@Singleton
class AuthRepository @Inject constructor(
    private val api: AuthApi,
    private val tokenStore: TokenStore,
    private val json: Json,
    private val db: OrangDb,
    private val sessions: SessionCacheGuard,
    private val offlineQueue: OfflineQueue,
    @ApplicationContext private val context: Context,
) {
    private val sessionMutation = Mutex()

    suspend fun login(email: String, password: String, recaptchaToken: String? = null): LoginOutcome {
        val res = api.login(LoginRequest(email.trim(), password, recaptchaToken))
        return when {
            res.requiresEmail2fa -> LoginOutcome.RequiresEmail2fa
            res.requiresEmailVerification -> LoginOutcome.RequiresEmailVerification
            else -> completeLogin(res)
        }
    }

    suspend fun register(email: String, password: String, name: String, recaptchaToken: String): LoginOutcome {
        val res = api.register(RegisterRequest(email.trim(), password, name.trim(), recaptchaToken))
        return completeLogin(res)
    }

    suspend fun startDemo(): LoginOutcome {
        val lang = LocalePreferences.getTag(context) ?: Locale.getDefault().language
        return completeLogin(api.demo(DemoRequest(lang, ZoneId.systemDefault().id)))
    }

    // the server needs it for repeats and for what today means
    suspend fun syncTimezone(user: UserDto) {
        val zone = ZoneId.systemDefault().id
        if (!BuildConfig.IS_WEAR_APP && user.timezone != zone) api.setTimezone(TimezoneRequest(zone))
    }

    suspend fun verifyLoginCode(email: String, code: String): LoginOutcome =
        completeLogin(api.verifyLoginCode(EmailCodeRequest(email.trim(), code)))

    suspend fun resendLoginCode(email: String) {
        api.resendLoginCode(EmailRequest(email.trim()))
    }

    suspend fun resendVerification(email: String) {
        api.resendVerification(EmailRequest(email.trim()))
    }

    suspend fun sendMagicLink(email: String) {
        api.sendMagicLink(EmailRequest(email.trim()))
    }

    suspend fun providers() = api.providers()

    suspend fun verifyMagicLink(pasted: String): LoginOutcome {
        val token = MagicLink.tokenFrom(pasted)
            ?: throw IllegalArgumentException(AppStrings.get(context, R.string.invalid_magic_link_error))
        return completeLogin(api.verifyMagicLink(token))
    }

    suspend fun forgotPassword(email: String) {
        api.forgotPassword(EmailRequest(email.trim()))
    }

    suspend fun resetPassword(email: String, code: String, password: String) {
        api.resetPassword(ResetPasswordRequest(email.trim(), code, password))
    }

    suspend fun acceptOAuthTokens(access: String, refresh: String) {
        completeLogin(AuthResponse(accessToken = access, refreshToken = refresh))
    }

    suspend fun me(): MeResponse {
        val revision = tokenStore.sessionRevision
        val me = api.me()
        tokenStore.cacheUserIfCurrent(revision, json.encodeToString(UserDto.serializer(), me.user))
        if (tokenStore.sessionRevision == revision) tokenStore.appLock.follow(me.user.pinEnabled, me.user.pinVersion)
        return me
    }

    fun requiresPinLocally(user: UserDto): Boolean =
        !BuildConfig.IS_WEAR_APP && user.pinEnabled && !tokenStore.appLock.open

    /** The server decides, the hash on this phone only when it cannot be asked. */
    suspend fun verifyPin(pin: String): Boolean {
        val lock = tokenStore.appLock
        if (lock.waitLeft() > 0) return false
        val revision = tokenStore.sessionRevision
        var hash: String? = null
        var version: String? = null
        val right = try {
            // somebody on a bad line should not wait half a minute
            val answer = withTimeoutOrNull(if (lock.knowsPin) 5_000L else 45_000L) { api.pinVerify(PinRequest(pin)) }
                ?: throw IOException("No answer")
            version = answer.pinVersion
            if (!lock.knows(version)) hash = withContext(Dispatchers.Default) { hashPin(pin) }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val known = withContext(Dispatchers.Default) { lock.matches(pin) }
            if (e.isWrongPin()) {
                if (known == true) lock.forget()
                false
            } else known ?: throw e
        }
        if (right) {
            withContext(Dispatchers.Default) { trustFingers() }
            check(tokenStore.markPinVerified(revision, hash, version)) { "Session changed during PIN verification" }
        } else lock.wrongTry()
        return right
    }

    /** Only for somebody who already typed the PIN on this phone. */
    fun canUseBiometrics(): Boolean =
        tokenStore.appLock.let { it.biometrics && it.knowsPin } && canUseBiometrics(context) && fingersAreTrusted()

    val sessionRevision: Long get() = tokenStore.sessionRevision

    // the PIN may have changed elsewhere while the dialog was open
    fun unlockWithBiometrics(revision: Long): Boolean = canUseBiometrics() && tokenStore.markPinVerified(revision)

    fun pinWaitLeft(): Long = tokenStore.appLock.waitLeft()

    suspend fun requestPinReset() {
        api.pinForgot()
    }

    suspend fun resetPin(code: String) {
        val revision = tokenStore.sessionRevision
        api.pinReset(CodeRequest(code))
        check(tokenStore.markPinVerified(revision)) { "Session changed during PIN reset" }
    }

    suspend fun logout() {
        val session = tokenStore.snapshot()
        runCatching { api.logout(LogoutRequest(session.refreshToken)) }
        sessionMutation.withLock {
            offlineQueue.withReplayPaused {
                sessions.replace {
                    if (tokenStore.clearIfCurrent(session.revision, allowExpired = true)) {
                        withContext(Dispatchers.IO) { db.clearAllTables() }
                    }
                }
            }
        }
    }

    /** Companion credentials are a separate server session; never share the phone refresh token. */
    suspend fun importCompanionSession(access: String, refresh: String, user: UserDto) {
        require(access.isNotBlank() && refresh.isNotBlank())
        sessionMutation.withLock {
            offlineQueue.withReplayPaused {
                sessions.replace {
                    clearDifferentAccount(user)
                    tokenStore.installSession(access, refresh, json.encodeToString(UserDto.serializer(), user))
                }
            }
        }
    }

    /** Phone logout clears the local watch without revoking a different, newly installed login. */
    suspend fun clearCompanionSession() {
        val revision = tokenStore.sessionRevision
        sessionMutation.withLock {
            offlineQueue.withReplayPaused {
                sessions.replace {
                    if (tokenStore.clearIfCurrent(revision, allowExpired = true)) {
                        withContext(Dispatchers.IO) { db.clearAllTables() }
                    }
                }
            }
        }
    }

    private suspend fun completeLogin(res: AuthResponse): LoginOutcome {
        if (res.accessToken.isNullOrBlank() || res.refreshToken.isNullOrBlank()) {
            throw IllegalStateException(AppStrings.get(context, R.string.session_tokens_missing))
        }
        val user = loginProfile(res)
        sessionMutation.withLock {
            val previousRefresh = tokenStore.refreshToken
            if (!BuildConfig.IS_WEAR_APP && previousRefresh != null && previousRefresh != res.refreshToken) {
                // Replacing the phone login also revokes its children on disconnected watches.
                try {
                    api.logout(LogoutRequest(previousRefresh))
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // A server outage must not discard the newly authenticated phone session.
                }
            }
            offlineQueue.withReplayPaused {
                sessions.replace {
                    clearDifferentAccount(user)
                    tokenStore.installSession(
                        res.accessToken, res.refreshToken,
                        user?.let { json.encodeToString(UserDto.serializer(), it) },
                    )
                }
            }
        }
        return if (res.requiresPin) LoginOutcome.RequiresPin else LoginOutcome.Success(user)
    }

    fun cachedUser(): UserDto? = tokenStore.cachedUserJson?.let {
        runCatching { json.decodeFromString(UserDto.serializer(), it) }.getOrNull()
    }

    private suspend fun clearDifferentAccount(user: UserDto?) {
        if (user == null || cachedUser()?.id != user.id) {
            withContext(Dispatchers.IO) { db.clearAllTables() }
        }
    }
}

/** Native login responses may omit pin_enabled while explicitly requiring PIN approval. */
internal fun loginProfile(response: AuthResponse): UserDto? = response.user?.let {
    it.copy(pinEnabled = response.requiresPin || it.pinEnabled)
}
