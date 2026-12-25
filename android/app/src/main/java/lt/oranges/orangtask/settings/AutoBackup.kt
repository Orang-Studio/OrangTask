package lt.oranges.orangtask.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.net.toUri
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import lt.oranges.orangtask.auth.AuthRepository
import retrofit2.HttpException
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

enum class BackupEvery(val days: Long) { OFF(0), DAILY(1), WEEKLY(7) }

enum class BackupProblem { FOLDER, NETWORK, SERVER }

@Serializable
data class BackupState(
    val every: BackupEvery = BackupEvery.OFF,
    val folder: String? = null,
    val folderName: String = "",
    val lastAt: Long? = null,
    val problem: BackupProblem? = null,
    // oldest first, only these may ever be deleted
    val files: List<String> = emptyList(),
)

/** The turn can pass while another account is signed in. */
internal fun BackupState.missed(now: Long): Boolean = every != BackupEvery.OFF && folder != null &&
    problem != BackupProblem.FOLDER && now - (lastAt ?: 0) >= TimeUnit.DAYS.toMillis(every.days)

internal const val KEEP_BACKUPS = 10

/** The folder choice of one account, the other accounts keep theirs. */
internal fun Map<String, BackupState>.withFolder(
    userId: String, folder: String, name: String, every: BackupEvery, granted: Boolean,
): Map<String, BackupState> {
    val same = get(userId)?.takeIf { it.folder == folder } ?: BackupState()
    return this + (userId to same.copy(
        every = every, folder = folder, folderName = name, problem = if (granted) null else BackupProblem.FOLDER,
    ))
}

/** Saves the JSON export into a folder the user picked. */
@Singleton
class AutoBackup @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: SettingsRepository,
    private val auth: AuthRepository,
) {
    private val prefs = context.getSharedPreferences("orangtask_backup", Context.MODE_PRIVATE)
    private val stored = MutableStateFlow(
        prefs.getString(STATES, null)?.let { runCatching { Json.decodeFromString<Map<String, BackupState>>(it) }.getOrNull() }
            ?: emptyMap(),
    )
    val states = stored.asStateFlow()
    private val running = Mutex()

    private fun me(): String? = auth.cachedUser()?.id

    fun mine(states: Map<String, BackupState>): BackupState = states[me()] ?: BackupState()

    fun setEvery(every: BackupEvery) {
        val userId = me() ?: return
        save(userId) { it.copy(every = every) }
        schedule(userId, ExistingPeriodicWorkPolicy.UPDATE)
    }

    fun setFolder(tree: Uri, every: BackupEvery) {
        val userId = me() ?: return
        val old = stored.value[userId]?.folder
        val access = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val granted = runCatching { context.contentResolver.takePersistableUriPermission(tree, access) }.isSuccess
        update { it.withFolder(userId, tree.toString(), nameOf(tree), every, granted) }
        if (old != null && stored.value.values.none { it.folder == old }) {
            runCatching { context.contentResolver.releasePersistableUriPermission(old.toUri(), access) }
        }
        schedule(userId, ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE)
    }

    fun catchUp() {
        val userId = me() ?: return
        if (mine(stored.value).missed(System.currentTimeMillis())) schedule(userId, ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE)
    }

    private fun schedule(userId: String, policy: ExistingPeriodicWorkPolicy) {
        val work = WorkManager.getInstance(context)
        val every = stored.value[userId]?.every ?: BackupEvery.OFF
        if (every == BackupEvery.OFF) {
            work.cancelUniqueWork(WORK + userId)
            return
        }
        work.enqueueUniquePeriodicWork(
            WORK + userId, policy,
            PeriodicWorkRequestBuilder<BackupWorker>(every.days, TimeUnit.DAYS)
                .setInputData(workDataOf(BackupWorker.USER to userId))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build(),
        )
    }

    /** False when trying again soon could help. */
    suspend fun run(userId: String): Boolean = running.withLock { withContext(Dispatchers.IO) { backUp(userId) } }

    private suspend fun backUp(userId: String): Boolean {
        val start = stored.value[userId] ?: return true
        val folder = start.folder
        if (start.every == BackupEvery.OFF || folder == null || me() != userId) return true
        val export = File(context.cacheDir, "orangtask-backup.json")
        try {
            val problem = try {
                settings.exportTo(export)
                null
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                BackupProblem.NETWORK
            } catch (_: Exception) {
                BackupProblem.SERVER
            }
            // the folder or the account may have changed meanwhile
            if (stored.value[userId]?.folder != folder || me() != userId) return true
            if (problem != null) {
                save(userId) { it.copy(problem = problem) }
                return false
            }
            val made = runCatching { write(export, folder.toUri()) }.getOrNull()
            if (made == null) {
                save(userId) { it.copy(problem = BackupProblem.FOLDER) }
                return true
            }
            val files = start.files + made.toString()
            val extra = files.dropLast(KEEP_BACKUPS)
            extra.forEach { runCatching { DocumentsContract.deleteDocument(context.contentResolver, it.toUri()) } }
            save(userId) { if (it.folder != folder) it else it.copy(lastAt = System.currentTimeMillis(), problem = null, files = files - extra.toSet()) }
            return true
        } finally {
            export.delete()
        }
    }

    private fun write(export: File, tree: Uri): Uri {
        val resolver = context.contentResolver
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val name = "orangtask-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm")) + ".json"
        val target = DocumentsContract.createDocument(resolver, parent, "application/json", name)
            ?: throw IOException("No file")
        try {
            (resolver.openOutputStream(target) ?: throw IOException("No stream")).use { out ->
                export.inputStream().use { it.copyTo(out) }
            }
        } catch (e: Exception) {
            runCatching { DocumentsContract.deleteDocument(resolver, target) }
            throw e
        }
        return target
    }

    private fun nameOf(tree: Uri): String = runCatching {
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        context.contentResolver.query(root, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull().orEmpty()

    private fun save(userId: String, change: (BackupState) -> BackupState) =
        update { it + (userId to change(it[userId] ?: BackupState())) }

    private fun update(change: (Map<String, BackupState>) -> Map<String, BackupState>) {
        stored.update(change)
        prefs.edit().putString(STATES, Json.encodeToString(stored.value)).apply()
    }

    private companion object {
        const val STATES = "states"
        const val WORK = "backup-"
    }
}

@HiltWorker
class BackupWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted parameters: WorkerParameters,
    private val backup: AutoBackup,
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val userId = inputData.getString(USER) ?: return Result.success()
        return if (backup.run(userId) || runAttemptCount >= 5) Result.success() else Result.retry()
    }

    companion object {
        const val USER = "user"
    }
}
