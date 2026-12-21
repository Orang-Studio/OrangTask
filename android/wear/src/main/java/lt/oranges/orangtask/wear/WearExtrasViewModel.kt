package lt.oranges.orangtask.wear

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import androidx.wear.remote.interactions.RemoteActivityHelper
import lt.oranges.orangtask.BuildConfig
import lt.oranges.orangtask.R
import lt.oranges.orangtask.core.db.ScratchpadEntity
import lt.oranges.orangtask.core.i18n.AppStrings
import lt.oranges.orangtask.core.network.ChannelPref
import lt.oranges.orangtask.core.network.NotificationDto
import lt.oranges.orangtask.core.network.TokenStore
import lt.oranges.orangtask.core.network.UserDto
import lt.oranges.orangtask.core.network.userMessage
import lt.oranges.orangtask.scratchpads.ScratchpadRepository
import lt.oranges.orangtask.settings.SettingsRepository
import javax.inject.Inject
import java.util.concurrent.ExecutionException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Watch mutations surface failures, and keep the phone's repositories/offline queue. */
@HiltViewModel
class WearExtrasViewModel @Inject constructor(
    private val scratchpadRepository: ScratchpadRepository,
    private val settingsRepository: SettingsRepository,
    tokenStore: TokenStore,
    json: Json,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    val scratchpads: StateFlow<List<ScratchpadEntity>> = scratchpadRepository.scratchpads
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _notifications = MutableStateFlow<List<NotificationDto>>(emptyList())
    val notifications = _notifications.asStateFlow()
    private val _prefs = MutableStateFlow<Map<String, ChannelPref>?>(null)
    val prefs = _prefs.asStateFlow()
    private val _profile = MutableStateFlow<UserDto?>(
        tokenStore.cachedUserJson?.let { cached ->
            runCatching { json.decodeFromString(UserDto.serializer(), cached) }.getOrNull()
        },
    )
    val profile = _profile.asStateFlow()
    private val _hasPin = MutableStateFlow<Boolean?>(null)
    val hasPin = _hasPin.asStateFlow()
    private val _loading = MutableStateFlow(false)
    val loading = _loading.asStateFlow()
    private val _saving = MutableStateFlow(false)
    val saving = _saving.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()
    private val _saved = MutableStateFlow(false)
    val saved = _saved.asStateFlow()
    private val _openingPhone = MutableStateFlow(false)
    val openingPhone = _openingPhone.asStateFlow()
    private val _phoneOpened = MutableStateFlow(false)
    val phoneOpened = _phoneOpened.asStateFlow()

    fun clearFeedback() {
        _error.value = null
        _saved.value = false
        _phoneOpened.value = false
    }

    fun showError(message: String) {
        _error.value = message
        _saved.value = false
    }

    fun refreshScratchpads() = load { scratchpadRepository.refreshScratchpads() }

    fun createScratchpad(title: String, onCreated: (String) -> Unit) = mutate {
        onCreated(scratchpadRepository.createScratchpad(title = title).id)
    }

    fun renameScratchpad(id: String, title: String) = mutate {
        // A title change never rewrites an existing note's formatting/content.
        scratchpadRepository.setTitle(id, title)
    }

    fun saveScratchpadContent(id: String, content: String) = mutate {
        scratchpadRepository.setContent(id, content)
    }

    fun deleteScratchpad(id: String, onDeleted: () -> Unit) = mutate {
        scratchpadRepository.deleteScratchpad(id)
        onDeleted()
    }

    fun refreshNotifications() = load {
        _notifications.value = settingsRepository.notifications()
    }

    fun markRead(id: String) = mutate {
        settingsRepository.markNotificationRead(id)
        _notifications.value = _notifications.value.map { if (it.id == id) it.copy(read = true) else it }
    }

    fun markAllRead() = mutate {
        settingsRepository.markAllNotificationsRead()
        _notifications.value = _notifications.value.map { it.copy(read = true) }
    }

    fun loadPreferences() = load {
        _prefs.value = settingsRepository.notificationPrefs()
    }

    fun setChannel(type: String, push: Boolean, enabled: Boolean) = mutate {
        val current = _prefs.value ?: return@mutate
        val before = current[type] ?: ChannelPref()
        val next = current + (type to if (push) before.copy(push = enabled) else before.copy(email = enabled))
        // Publish only confirmed preferences; failed network writes leave the controls unchanged.
        _prefs.value = settingsRepository.saveNotificationPrefs(next)
    }

    fun saveProfile(name: String, avatarUrl: String?) = mutate {
        _profile.value = settingsRepository.updateProfile(name.trim(), avatarUrl)
    }

    fun loadPinStatus() = load { _hasPin.value = settingsRepository.pinStatus() }

    fun setPin(pin: String) {
        if (!Regex("^[0-9]{4,6}$").matches(pin)) {
            _error.value = AppStrings.get(context, R.string.wear_pin_validation)
            return
        }
        mutate {
            settingsRepository.setPin(pin)
            _hasPin.value = true
        }
    }

    fun removePin() = mutate {
        settingsRepository.removePin()
        _hasPin.value = false
    }

    fun openPhoneSettings() {
        if (_openingPhone.value) return
        _openingPhone.value = true
        clearFeedback()
        viewModelScope.launch {
            try {
                val executor = ContextCompat.getMainExecutor(context)
                val intent = Intent(Intent.ACTION_VIEW)
                    .setData(Uri.parse("${BuildConfig.API_BASE_URL.trimEnd('/')}/settings"))
                    .addCategory(Intent.CATEGORY_BROWSABLE)
                val future = RemoteActivityHelper(context, executor).startRemoteActivity(intent)
                withTimeout(15_000) {
                    suspendCancellableCoroutine<Unit> { continuation ->
                        future.addListener({
                            if (continuation.isActive) {
                                try {
                                    future.get()
                                    continuation.resume(Unit)
                                } catch (e: ExecutionException) {
                                    continuation.resumeWithException(e.cause ?: e)
                                } catch (e: Exception) {
                                    continuation.resumeWithException(e)
                                }
                            }
                        }, executor)
                        continuation.invokeOnCancellation { future.cancel(true) }
                    }
                }
                _phoneOpened.value = true
            } catch (e: TimeoutCancellationException) {
                _error.value = AppStrings.get(context, R.string.wear_phone_open_failed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _error.value = AppStrings.get(context, R.string.wear_phone_open_failed)
            } finally {
                _openingPhone.value = false
            }
        }
    }

    private fun load(action: suspend () -> Unit) {
        if (_loading.value || _saving.value) return
        _loading.value = true
        _error.value = null
        viewModelScope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _error.value = e.userMessage(context)
            } finally {
                _loading.value = false
            }
        }
    }

    private fun mutate(action: suspend () -> Unit) {
        if (_saving.value || _loading.value) return
        _saving.value = true
        clearFeedback()
        viewModelScope.launch {
            try {
                action()
                _saved.value = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _error.value = e.userMessage(context)
            } finally {
                _saving.value = false
            }
        }
    }
}

object WearHapticPreferences {
    private const val FILE = "orangtask_wear_preferences"
    private const val KEY = "touch_vibration"

    fun enabled(context: Context): Boolean =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(KEY, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(KEY, enabled).apply()
    }
}
