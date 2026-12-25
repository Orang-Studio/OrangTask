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
    val userId: String? = null,
    val every: BackupEvery = BackupEvery.OFF,
    val folder: String? = null,
    val folderName: String = "",
    val lastAt: Long? = null,
    val problem: BackupProblem? = null,
    // oldest first, only these may ever be deleted
    val files: List<String> = emptyList(),
)

internal const val KEEP_BACKUPS = 10

/** Saves the JSON export into a folder the user picked. */
@Singleton
class AutoBackup @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: SettingsRepository,
    private val auth: AuthRepository,
) {
    private val prefs = context.getSharedPreferences("orangtask_backup", Context.MODE_PRIVATE)
    private val stored = MutableStateFlow(
        prefs.getString(STATE, null)?.let { runCatching { Json.decodeFromString<BackupState>(it) }.getOrNull() }
            ?: BackupState(),
    )
    val state = stored.asStateFlow()
    private val running = Mutex()

    /** Another account must not write into this folder. */
    fun isMine(state: BackupState): Boolean = state.userId != null && state.userId == auth.cachedUser()?.id

    fun setEvery(every: BackupEvery) {
        if (!isMine(stored.value)) return
        save { it.copy(every = every) }
        schedule(ExistingPeriodicWorkPolicy.UPDATE)
    }

    fun setFolder(tree: Uri, every: BackupEvery) {
        val userId = auth.cachedUser()?.id ?: return
        val old = stored.value
        val access = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val granted = runCatching { context.contentResolver.takePersistableUriPermission(tree, access) }.isSuccess
        val same = old.folder == tree.toString() && old.userId == userId
        if (old.folder != null && old.folder != tree.toString()) {
            runCatching { context.contentResolver.releasePersistableUriPermission(old.folder.toUri(), access) }
        }
        save {
            BackupState(
                userId, every, tree.toString(), nameOf(tree),
                lastAt = if (same) it.lastAt else null,
                problem = if (granted) null else BackupProblem.FOLDER,
                files = if (same) it.files else emptyList(),
            )
        }
        schedule(ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE)
    }

    private fun schedule(policy: ExistingPeriodicWorkPolicy) {
        val work = WorkManager.getInstance(context)
        val every = stored.value.every
        if (every == BackupEvery.OFF) {
            work.cancelUniqueWork(WORK)
            return
        }
        work.enqueueUniquePeriodicWork(
            WORK, policy,
            PeriodicWorkRequestBuilder<BackupWorker>(every.days, TimeUnit.DAYS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build(),
        )
    }

    /** False when trying again soon could help. */
    suspend fun run(): Boolean = running.withLock { withContext(Dispatchers.IO) { backUp() } }

    private suspend fun backUp(): Boolean {
        val start = stored.value
        val folder = start.folder
        if (start.every == BackupEvery.OFF || folder == null || !isMine(start)) return true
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
            if (stored.value.folder != folder || !isMine(start)) return true
            if (problem != null) {
                save { it.copy(problem = problem) }
                return false
            }
            val made = runCatching { write(export, folder.toUri()) }.getOrNull()
            if (made == null) {
                save { it.copy(problem = BackupProblem.FOLDER) }
                return true
            }
            val files = start.files + made.toString()
            val extra = files.dropLast(KEEP_BACKUPS)
            extra.forEach { runCatching { DocumentsContract.deleteDocument(context.contentResolver, it.toUri()) } }
            save { if (it.folder != folder) it else it.copy(lastAt = System.currentTimeMillis(), problem = null, files = files - extra.toSet()) }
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

    private fun save(change: (BackupState) -> BackupState) {
        stored.update(change)
        prefs.edit().putString(STATE, Json.encodeToString(BackupState.serializer(), stored.value)).apply()
    }

    private companion object {
        const val STATE = "state"
        const val WORK = "backup"
    }
}

@HiltWorker
class BackupWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted parameters: WorkerParameters,
    private val backup: AutoBackup,
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result =
        if (backup.run() || runAttemptCount >= 5) Result.success() else Result.retry()
}
