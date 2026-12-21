package lt.oranges.orangtask.wear

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import lt.oranges.orangtask.R
import lt.oranges.orangtask.core.i18n.AppStrings
import lt.oranges.orangtask.core.network.userMessage
import lt.oranges.orangtask.core.sync.SyncCoordinator
import lt.oranges.orangtask.tasks.TaskRepository
import javax.inject.Inject

data class WearTaskTarget(val listId: String, val taskId: String)

/** Resolve a notification's task after authentication, using cached data first. */
@HiltViewModel
class WearNotificationViewModel @Inject constructor(
    private val tasks: TaskRepository,
    private val sync: SyncCoordinator,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    private val _target = MutableStateFlow<WearTaskTarget?>(null)
    val target = _target.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()
    private var resolution: Job? = null
    private var resolvingId: String? = null
    private var generation = 0L

    fun openTask(id: String) {
        if (resolvingId == id && resolution?.isActive == true) return
        val request = ++generation
        resolution?.cancel()
        resolution = null
        resolvingId = id
        handled()
        if (id.isBlank()) {
            resolvingId = null
            _error.value = AppStrings.get(context, R.string.wear_task_missing)
            return
        }
        resolution = viewModelScope.launch {
            try {
                var task = tasks.observeById(id).first()
                if (task == null) {
                    sync.fullRefresh()
                    task = tasks.observeById(id).first()
                }
                if (request != generation) return@launch
                if (task == null) {
                    _error.value = AppStrings.get(context, R.string.wear_task_missing)
                } else {
                    _target.value = WearTaskTarget(task.listId, task.id)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (request == generation) _error.value = e.userMessage(context)
            } finally {
                if (request == generation) {
                    resolvingId = null
                    resolution = null
                }
            }
        }
    }

    fun handled() {
        _target.value = null
        _error.value = null
    }
}
