package lt.oranges.orangtask.auth

import android.content.Context
import android.os.CancellationSignal
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import lt.oranges.orangtask.R
import lt.oranges.orangtask.core.i18n.AppStrings
import lt.oranges.orangtask.core.network.userMessage
import javax.inject.Inject

data class PinUiState(
    val pin: String = "",
    val error: String? = null,
    val waitSeconds: Long = 0,
    val submitting: Boolean = false,

    val recoverMessage: String? = null,
    val recoverCode: String = "",
    val recoverError: String? = null,
    val recoverBusy: Boolean = false,
)

@HiltViewModel
class PinViewModel @Inject constructor(
    private val repo: AuthRepository,
    @ApplicationContext private val context: Context,
) : ViewModel() {

    private val _state = MutableStateFlow(PinUiState())
    val state: StateFlow<PinUiState> = _state
    val unlocked = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    private var waiting: Job? = null
    private var dialog: CancellationSignal? = null

    /** Wrong tries may also come from the question in the settings. */
    fun countDown() {
        waiting?.cancel()
        waiting = viewModelScope.launch {
            do {
                val left = repo.pinWaitLeft()
                _state.update { it.copy(waitSeconds = (left + 999) / 1000) }
                delay(left.coerceAtMost(1000))
            } while (left > 0)
        }
    }

    private fun finish() {
        reset()
        unlocked.tryEmit(Unit)
    }

    fun reset() {
        _state.update { PinUiState(waitSeconds = it.waitSeconds) }
    }

    val canUseBiometrics: Boolean get() = repo.canUseBiometrics()

    /** The dialog outlives a turn of the phone because it is kept here. */
    fun askBiometrics(activity: Context, title: String, usePin: String, onRefused: () -> Unit) {
        if (dialog != null) return
        val revision = repo.sessionRevision
        dialog = askBiometrics(activity, title, usePin) { right ->
            dialog = null
            if (right && repo.unlockWithBiometrics(revision)) finish() else onRefused()
        }
    }

    fun closeBiometrics() {
        dialog?.cancel()
        dialog = null
    }

    fun onPinChange(value: String) {
        // a disabled field would lose the keyboard
        if (_state.value.waitSeconds > 0) return
        val digits = value.filter(Char::isDigit).take(6)
        _state.update { it.copy(pin = digits, error = null) }

        if (digits.length == 6) verify()
    }

    fun verify() {
        val s = _state.value
        if (s.pin.length < 4 || s.submitting || s.waitSeconds > 0) return
        viewModelScope.launch {
            _state.update { it.copy(submitting = true) }
            try {
                if (repo.verifyPin(s.pin)) finish()
                else {
                    _state.update { it.copy(error = AppStrings.get(context, R.string.wrong_pin_try_again), pin = "") }
                    countDown()
                }
            } catch (e: Exception) {
                _state.update { it.copy(error = e.userMessage(context)) }
            } finally {
                _state.update { it.copy(submitting = false) }
            }
        }
    }

    fun requestPinReset() {
        viewModelScope.launch {
            _state.update { it.copy(recoverBusy = true, recoverError = null) }
            try {
                repo.requestPinReset()
                _state.update {
                    it.copy(recoverMessage = AppStrings.get(context, R.string.pin_reset_message))
                }
            } catch (e: Exception) {
                _state.update { it.copy(recoverError = e.userMessage(context)) }
            } finally {
                _state.update { it.copy(recoverBusy = false) }
            }
        }
    }

    fun onRecoverCodeChange(value: String) = _state.update {
        it.copy(recoverCode = value.filter(Char::isDigit).take(6), recoverError = null)
    }

    fun submitPinReset() {
        val s = _state.value
        if (!Regex("^\\d{6}$").matches(s.recoverCode)) {
            _state.update { it.copy(recoverError = AppStrings.get(context, R.string.six_digit_code_error)) }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(recoverBusy = true, recoverError = null) }
            try {
                repo.resetPin(s.recoverCode)
                finish()
            } catch (e: Exception) {
                _state.update { it.copy(recoverError = e.userMessage(context)) }
            } finally {
                _state.update { it.copy(recoverBusy = false) }
            }
        }
    }

    fun backToPinEntry() = _state.update {
        it.copy(recoverMessage = null, recoverCode = "", recoverError = null)
    }
}
