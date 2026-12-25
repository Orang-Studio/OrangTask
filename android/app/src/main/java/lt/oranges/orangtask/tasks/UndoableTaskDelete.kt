package lt.oranges.orangtask.tasks

import android.content.Context
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import lt.oranges.orangtask.R
import lt.oranges.orangtask.core.db.TaskEntity
import lt.oranges.orangtask.core.i18n.AppStrings
import javax.inject.Inject
import javax.inject.Singleton

data class PendingTaskAction(
    val task: TaskEntity,
    val complete: Boolean,
)

// what a list looks like once the waiting actions are done
fun List<TaskEntity>.withPending(actions: Collection<PendingTaskAction>, showsDone: Boolean): List<TaskEntity> {
    if (actions.isEmpty()) return this
    val (completes, deletes) = actions.partition { it.complete }
    val completed = completes.map { it.task.id }
    val deleted = deletes.map { it.task.id }
    return filterNot { it.id in deleted || it.parentId in deleted }
        .filterNot { !showsDone && it.id in completed }
        .map { if (it.id in completed) it.copy(status = "done") else it }
}

// keeps swipes and deletes waiting until the app wide snackbar has either timed out or been undone
@Singleton
class UndoableTaskDeleteCoordinator internal constructor(
    private val taskRepository: TaskRepository,
    private val context: Context,
    private val scope: CoroutineScope,
) {
    // outlives every screen so leaving one never cancels a delete
    @Inject constructor(taskRepository: TaskRepository, @ApplicationContext context: Context) :
        this(taskRepository, context, CoroutineScope(SupervisorJob() + Dispatchers.IO))

    private val order = Mutex()
    private val errorChannel = Channel<String>(Channel.UNLIMITED)
    private val waiting = MutableStateFlow<List<PendingTaskAction>>(emptyList())
    private val running = MutableStateFlow<List<PendingTaskAction>>(emptyList())

    val pending: Flow<List<PendingTaskAction>> = combine(waiting, running) { a, b -> a + b }
    val next: Flow<PendingTaskAction?> = waiting.map { it.firstOrNull() }.distinctUntilChanged()
    val errors: Flow<String> = errorChannel.receiveAsFlow()

    fun stage(task: TaskEntity, complete: Boolean) {
        val earlier = waiting.value.firstOrNull { it.task.id == task.id }
        if (earlier?.complete == complete) return
        if (earlier != null) commit(earlier)
        waiting.update { it + PendingTaskAction(task, complete) }
    }

    fun undo(action: PendingTaskAction) = waiting.update { it - action }

    fun undoComplete(taskId: String): Boolean {
        val action = waiting.value.firstOrNull { it.complete && it.task.id == taskId } ?: return false
        undo(action)
        return true
    }

    // leaving hands the work to the offline queue, which survives the app being closed
    fun commitAll() = waiting.value.forEach { commit(it, leaving = true) }

    fun commit(action: PendingTaskAction, leaving: Boolean = false) {
        if (action !in waiting.value) return
        running.update { it + action }
        waiting.update { it - action }
        scope.launch {
            try {
                order.withLock {
                    if (action.complete) taskRepository.setCompleted(action.task.id, true, queued = leaving)
                    else taskRepository.deleteTask(action.task.id, queued = leaving)
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                val message = if (action.complete) R.string.could_not_complete_task else R.string.could_not_delete_task
                errorChannel.send(AppStrings.get(context, message))
            } finally {
                running.update { it - action }
            }
        }
    }
}

@HiltViewModel
class UndoableTaskDeleteViewModel @Inject constructor(
    private val coordinator: UndoableTaskDeleteCoordinator,
) : ViewModel() {
    val next: Flow<PendingTaskAction?> = coordinator.next
    val errors: Flow<String> = coordinator.errors

    fun undo(action: PendingTaskAction) = coordinator.undo(action)
    fun commit(action: PendingTaskAction) = coordinator.commit(action)
    fun commitAll() = coordinator.commitAll()
}
