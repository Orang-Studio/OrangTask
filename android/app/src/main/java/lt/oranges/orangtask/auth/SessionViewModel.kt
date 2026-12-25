package lt.oranges.orangtask.auth

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import lt.oranges.orangtask.core.network.TokenStore
import lt.oranges.orangtask.core.network.UserDto
import lt.oranges.orangtask.core.network.userMessage
import lt.oranges.orangtask.notifications.PushRegistrar
import lt.oranges.orangtask.settings.AutoBackup
import javax.inject.Inject

sealed interface SessionState {
    data object Loading : SessionState
    data object LoggedOut : SessionState
    data class Active(val user: UserDto?) : SessionState
}

@HiltViewModel
class SessionViewModel @Inject constructor(
    private val repo: AuthRepository,
    private val tokenStore: TokenStore,
    private val pushRegistrar: PushRegistrar,
    private val backup: AutoBackup,
    @ApplicationContext private val context: Context,
) : ViewModel() {

    private val _state = MutableStateFlow<SessionState>(SessionState.Loading)
    val state: StateFlow<SessionState> = _state
    private var loadJob: Job? = null
    private var backupChecked: String? = null

    init {
        viewModelScope.launch {
            tokenStore.sessionChanges.collect { refresh() }
        }
    }

    fun locked(user: UserDto?): Boolean = user != null && repo.requiresPinLocally(user)

    /** Another device may have set, changed or removed the PIN meanwhile. */
    fun onShown() {
        if (_state.value is SessionState.Active) refresh()
    }

    fun refresh() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch { load() }
    }

    fun logout() {
        viewModelScope.launch {
            pushRegistrar.unregister()
            repo.logout()
        }
    }

    fun onOAuthTokens(access: String, refresh: String) {
        _state.value = SessionState.Loading
        viewModelScope.launch {
            try {
                repo.acceptOAuthTokens(access, refresh)
                refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _state.value = fromCache()
            }
        }
    }

    fun onMagicLink(url: String, onError: (String) -> Unit) {
        viewModelScope.launch {
            try {
                repo.verifyMagicLink(url)
                _state.value = SessionState.Loading
                refresh()
            } catch (e: Exception) {
                onError(e.userMessage(context))
            }
        }
    }

    private suspend fun load() {
        val revision = tokenStore.sessionRevision
        if (!tokenStore.hasSession) {
            _state.value = SessionState.LoggedOut
            backupChecked = null
            return
        }
        // the lock screen needs no answer from the server
        if (_state.value == SessionState.Loading && locked(repo.cachedUser())) _state.value = fromCache()
        val next = try {
            val me = repo.me()
            if (!locked(me.user)) {
                pushRegistrar.register()
                viewModelScope.launch { runCatching { repo.syncTimezone(me.user) } }
            }
            SessionState.Active(me.user)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A request's 401 may be the original failure after refresh got a timeout or 5xx.
            // The authenticator clears credentials only when the refresh token itself is rejected.
            fromCache()
        }
        if (tokenStore.sessionRevision != revision) return
        _state.value = next
        val user = (next as? SessionState.Active)?.user?.id
        if (user != null && user != backupChecked) backup.catchUp()
        backupChecked = user
    }

    private fun fromCache(): SessionState = recoverStoredSession(tokenStore.hasSession, repo.cachedUser())
}

internal fun recoverStoredSession(hasSession: Boolean, cached: UserDto?): SessionState =
    if (hasSession) SessionState.Active(cached) else SessionState.LoggedOut
