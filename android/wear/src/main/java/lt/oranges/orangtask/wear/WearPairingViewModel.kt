package lt.oranges.orangtask.wear

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.wear.remote.interactions.RemoteActivityHelper
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import lt.oranges.orangtask.R
import lt.oranges.orangtask.companion.WearAuthCompanion
import lt.oranges.orangtask.core.i18n.AppStrings
import java.util.concurrent.ExecutionException
import javax.inject.Inject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@HiltViewModel
class WearPairingViewModel @Inject constructor(
    private val companion: WearAuthCompanion,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    val status = companion.status
    private val _openingPhone = MutableStateFlow(false)
    val openingPhone = _openingPhone.asStateFlow()
    private val _phoneOpened = MutableStateFlow(false)
    val phoneOpened = _phoneOpened.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()

    init {
        companion.requestLogin()
    }

    fun retry() {
        _error.value = null
        _phoneOpened.value = false
        companion.requestLogin(force = true)
    }

    /** Opening the phone is an explicit action; automatic pairing never starts an Activity. */
    fun openPhone() {
        if (_openingPhone.value) return
        _openingPhone.value = true
        _phoneOpened.value = false
        _error.value = null
        viewModelScope.launch {
            try {
                val executor = ContextCompat.getMainExecutor(context)
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse("orangtask://watch-auth"))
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
                companion.requestLogin(force = true)
            } catch (_: TimeoutCancellationException) {
                _error.value = AppStrings.get(context, R.string.wear_pairing_phone_unavailable)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _error.value = AppStrings.get(context, R.string.wear_pairing_phone_unavailable)
            } finally {
                _openingPhone.value = false
            }
        }
    }
}
