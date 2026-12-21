package lt.oranges.orangtask.companion

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import lt.oranges.orangtask.BuildConfig
import lt.oranges.orangtask.auth.AuthRepository
import lt.oranges.orangtask.core.network.AuthResponse
import lt.oranges.orangtask.core.network.TokenStore
import lt.oranges.orangtask.core.network.SessionRequest
import lt.oranges.orangtask.core.network.UserDto
import lt.oranges.orangtask.core.sync.SyncCoordinator
import okhttp3.logging.HttpLoggingInterceptor
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.http.Body
import retrofit2.http.POST
import retrofit2.http.Tag
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
internal data class CompanionSessionRequest(
    @SerialName("refresh_token") val refreshToken: String,
    @SerialName("device_id") val deviceId: String,
)

internal interface CompanionApi {
    @POST("api/auth/companion-session")
    suspend fun provision(@Body body: CompanionSessionRequest, @Tag session: SessionRequest): AuthResponse
}

/** Retrofit may wrap Call.Factory, so use the injected HTTP client directly. */
internal fun createCompanionApi(retrofit: Retrofit, client: OkHttpClient): CompanionApi =
    retrofit.newBuilder().client(client.newBuilder().apply {
        // Companion bearer/refresh credentials must never appear in debug logs.
        interceptors().removeAll { it is HttpLoggingInterceptor }
        networkInterceptors().removeAll { it is HttpLoggingInterceptor }
    }.build()).build().create(CompanionApi::class.java)

private data class AuthItem(val item: DataItem, val map: DataMap) {
    val source: String get() = item.uri.host.orEmpty()
    val path: String get() = item.uri.path.orEmpty()
}

/**
 * Durable Data Layer requests wake the phone service without opening an Activity.
 * Each watch receives its own server session; transferred secrets are removed
 * after the watch commits them to encrypted storage. Losing connectivity never
 * clears the watch session. WorkManager retries unsuccessful exchanges.
 */
@Singleton
class WearAuthCompanion @Inject constructor(
    @ApplicationContext private val context: Context,
    private val tokens: TokenStore,
    private val auth: AuthRepository,
    private val sync: SyncCoordinator,
    private val json: Json,
    retrofit: Retrofit,
    client: OkHttpClient,
) {
    private val prefs = context.getSharedPreferences("wear_companion_state", Context.MODE_PRIVATE)
    private val data = Wearable.getDataClient(context)
    private val nodes = Wearable.getNodeClient(context)
    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _status = MutableStateFlow(CompanionStatus.CHECKING)
    val status = _status.asStateFlow()
    private var started = false
    private val server = BuildConfig.API_BASE_URL.trimEnd('/')
    private val api: CompanionApi by lazy { createCompanionApi(retrofit, client) }

    @Synchronized
    fun start() {
        if (started) return
        started = true
        scope.launch {
            mutex.withLock {
                migrateWatchLogin()
            }
            tokens.sessionChanges.collect { schedule() }
        }
    }

    /** Also called by the manifest listener when neither app's Activity is open. */
    fun schedule() {
        val work = OneTimeWorkRequestBuilder<WearAuthSyncWorker>()
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        // New phone login/data interrupts an old retry's backoff immediately.
        // Token installation/acknowledgment below is protected from cancellation.
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, work)
    }

    fun requestLogin(force: Boolean = false) {
        if (force) prefs.edit().remove("pending_request").commit()
        schedule()
    }

    internal fun connectionUnavailable() {
        if (BuildConfig.IS_WEAR_APP && !tokens.hasSession) _status.value = CompanionStatus.WAITING_FOR_PHONE
    }

    internal suspend fun reconcile() = mutex.withLock {
        migrateWatchLogin()
        val local = nodes.localNode.await().id
        val buffer = data.dataItems.await()
        val items = try {
            buffer.mapNotNull { item ->
                if (!item.uri.path.orEmpty().startsWith(PREFIX)) null
                else runCatching { AuthItem(item.freeze(), DataMapItem.fromDataItem(item).dataMap) }.getOrNull()
            }
        } finally { buffer.release() }
        if (BuildConfig.IS_WEAR_APP) reconcileWatch(local, items) else reconcilePhone(local, items)
    }

    private suspend fun reconcilePhone(local: String, items: List<AuthItem>) {
        val snapshot = tokens.snapshot()
        val refresh = snapshot.refreshToken
        val signedIn = !refresh.isNullOrBlank()
        val user = auth.cachedUser() ?: if (signedIn) auth.me().user else null
        if (tokens.sessionRevision != snapshot.revision || tokens.refreshToken != refresh) return
        val epoch = refresh?.let(::fingerprint) ?: prefs.getString("logout_epoch", null)
            ?: UUID.randomUUID().toString().also { prefs.edit().putString("logout_epoch", it).commit() }
        val ready = signedIn && user != null && (!user.pinEnabled || tokens.pinUnlockValid)
        val state = DataMap().apply {
            putInt("version", 1); putString("server", server); putString("epoch", epoch)
            putBoolean("signed_in", signedIn); putBoolean("ready", ready)
            putString("user_id", user?.id.orEmpty())
        }
        val previous = items.firstOrNull { it.source == local && it.path == STATE }
        if (previous?.map != state) put(STATE, state)
        // Remove old transferred secrets even if the watch is disconnected at logout.
        items.filter { response -> response.source == local && response.path.startsWith(RESPONSE) &&
            (!signedIn || response.map.getString("epoch") != epoch || items.none { request ->
                request.source != local && request.path.startsWith(REQUEST) &&
                    request.source == response.map.getString("target_node") &&
                    request.map.getString("request_id") == response.map.getString("request_id") &&
                    request.map.getString("install_id") == response.map.getString("install_id")
            }) }.forEach {
            data.deleteDataItems(it.item.uri).await()
        }
        if (!ready || refresh == null) return
        val phoneUser = user ?: return
        items.filter { it.source != local && it.path.startsWith(REQUEST) }.forEach { request ->
            val map = request.map
            val install = map.getString("install_id").orEmpty()
            val id = map.getString("request_id").orEmpty()
            if (map.getString("server") != server || !validIdentifier(install) || !validIdentifier(id)) return@forEach
            val path = RESPONSE + install + "/" + id
            val completed = items.firstOrNull { it.source == local && it.path == path }
            if (completed?.map?.getString("request_id") == id && completed.map.getString("epoch") == epoch) return@forEach
            val grant = api.provision(CompanionSessionRequest(refresh, install), SessionRequest(snapshot.revision))
            val access = grant.accessToken ?: error("Companion access token missing")
            val childRefresh = grant.refreshToken ?: error("Companion refresh token missing")
            val grantedUser = grant.user ?: error("Companion account missing")
            // A phone logout/account switch during the network request wins.
            if (tokens.refreshToken != refresh || auth.cachedUser()?.id != phoneUser.id) return@forEach
            require(grantedUser.id == phoneUser.id)
            if (grantedUser.pinEnabled && !tokens.pinUnlockValid) {
                // A newly enabled PIN may be absent from the phone's cached profile.
                tokens.cacheUserIfCurrent(tokens.sessionRevision,
                    json.encodeToString(UserDto.serializer(), grantedUser))
                return@forEach
            }
            put(path, DataMap().apply {
                putInt("version", 1); putString("server", server); putString("epoch", epoch)
                putString("target_node", request.source); putString("install_id", install)
                putString("request_id", id); putString("user_id", phoneUser.id)
                putString("user", json.encodeToString(UserDto.serializer(), grantedUser))
                putString("access", access); putString("refresh", childRefresh)
            })
        }
    }

    private suspend fun reconcileWatch(local: String, items: List<AuthItem>) {
        val boundPhone = prefs.getString("phone_node", null)
        val phoneStates = items.filter {
            it.source != local && it.path == STATE && it.map.getString("server") == server &&
                it.map.getInt("version") == 1 && validIdentifier(it.map.getString("epoch").orEmpty()) &&
                it.map.containsKey("signed_in") && it.map.containsKey("ready")
        }
        val state = phoneStates.firstOrNull { it.source == boundPhone } ?: phoneStates.singleOrNull()
        if (state == null) {
            _status.value = if (tokens.hasSession) CompanionStatus.CONNECTED else CompanionStatus.WAITING_FOR_PHONE
            if (!tokens.hasSession) ensureRequest()
            return
        }
        val epoch = state.map.getString("epoch").orEmpty()
        val signedIn = state.map.getBoolean("signed_in")
        val userId = state.map.getString("user_id").orEmpty()
        val acceptedEpoch = prefs.getString("accepted_epoch", null)
        val acceptedUser = prefs.getString("accepted_user", null)
        if (tokens.hasSession && acceptedEpoch != null &&
            (!signedIn || epoch != acceptedEpoch || (userId.isNotBlank() && userId != acceptedUser))) {
            sync.stopAndAwait()
            auth.clearCompanionSession()
            prefs.edit().remove("pending_request").remove("accepted_request").commit()
        }
        prefs.edit().putString("phone_node", state.source).commit()
        val install = installationId()
        items.filter { it.source == state.source && it.path.startsWith(RESPONSE + install + "/") }.forEach { response ->
            val map = response.map
            val requestId = map.getString("request_id").orEmpty()
            if (requestId == prefs.getString("accepted_request", null) &&
                map.getString("target_node") == local) {
                // Finish cleanup after a process death between storage and acknowledgment.
                acknowledge(local, install, response, items)
                return@forEach
            }
            if (map.getString("target_node") != local || !acceptsCompanionGrant(
                    requestId, prefs.getString("pending_request", null), prefs.getString("accepted_request", null),
                    map.getString("epoch").orEmpty(), epoch, signedIn,
                    map.getString("user_id").orEmpty(), userId, map.getString("server").orEmpty(), server,
                )) return@forEach
            val user = json.decodeFromString(UserDto.serializer(), map.getString("user") ?: return@forEach)
            if (user.id != userId) return@forEach
            val access = map.getString("access")?.takeIf(String::isNotBlank) ?: return@forEach
            val refresh = map.getString("refresh")?.takeIf(String::isNotBlank) ?: return@forEach
            _status.value = CompanionStatus.SIGNING_IN
            withContext(NonCancellable) {
                if (auth.cachedUser()?.id != user.id) sync.stopAndAwait()
                auth.importCompanionSession(access, refresh, user)
                check(prefs.edit().putString("accepted_request", requestId).putString("accepted_epoch", epoch)
                    .putString("accepted_user", userId).commit())
            }
            // Credentials are acknowledged only after durable encrypted local storage.
            acknowledge(local, install, response, items)
        }
        _status.value = when {
            tokens.hasSession -> CompanionStatus.CONNECTED
            !signedIn -> CompanionStatus.SIGN_IN_ON_PHONE
            !state.map.getBoolean("ready") -> CompanionStatus.UNLOCK_PHONE
            else -> CompanionStatus.SIGNING_IN
        }
        if (!tokens.hasSession) ensureRequest()
    }

    private suspend fun ensureRequest() {
        val install = installationId()
        val previous = prefs.getString("pending_request", null)
        val accepted = prefs.getString("accepted_request", null)
        val id = previous?.takeIf { it != accepted } ?: UUID.randomUUID().toString().also {
            check(prefs.edit().putString("pending_request", it).commit())
        }
        // Reusing the request avoids resetting a pending handoff after a restart.
        put(REQUEST + install, DataMap().apply {
            putInt("version", 1); putString("server", server)
            putString("install_id", install); putString("request_id", id)
        })
    }

    private suspend fun acknowledge(local: String, install: String, response: AuthItem, items: List<AuthItem>) {
        val request = items.firstOrNull { it.source == local && it.path == REQUEST + install &&
            it.map.getString("request_id") == response.map.getString("request_id") }
        if (request != null) data.deleteDataItems(request.item.uri).await()
        data.deleteDataItems(response.item.uri).await()
    }

    private suspend fun put(path: String, map: DataMap) {
        val request = PutDataMapRequest.create(path)
        request.dataMap.putAll(map)
        // A GMS task may keep running after coroutine cancellation. Finish this
        // write before releasing the exchange mutex, so newer state wins last.
        withContext(NonCancellable) { data.putDataItem(request.asPutDataRequest().setUrgent()).await() }
    }

    private suspend fun migrateWatchLogin() {
        if (BuildConfig.IS_WEAR_APP && !prefs.getBoolean("phone_only_migrated", false)) {
            // Old standalone watch logins are replaced by phone-approved login.
            if (tokens.hasSession) {
                sync.stopAndAwait()
                auth.clearCompanionSession()
            }
            check(prefs.edit().putBoolean("phone_only_migrated", true).commit())
        }
    }

    private fun installationId(): String = prefs.getString("installation_id", null)
        ?: UUID.randomUUID().toString().also { check(prefs.edit().putString("installation_id", it).commit()) }

    companion object {
        internal const val PREFIX = "/orangtask/auth/"
        private const val STATE = PREFIX + "phone-state"
        private const val REQUEST = PREFIX + "request/"
        private const val RESPONSE = PREFIX + "response/"
        private const val WORK = "wear-companion-auth"
        private fun fingerprint(token: String): String = MessageDigest.getInstance("SHA-256")
            .digest(token.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        private fun validIdentifier(value: String) = value.matches(Regex("[A-Za-z0-9._:-]{1,128}"))
    }
}
