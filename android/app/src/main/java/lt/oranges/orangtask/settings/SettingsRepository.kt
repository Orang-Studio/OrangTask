package lt.oranges.orangtask.settings

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import lt.oranges.orangtask.R
import lt.oranges.orangtask.auth.hashPin
import lt.oranges.orangtask.auth.trustFingers
import lt.oranges.orangtask.core.i18n.AppStrings
import lt.oranges.orangtask.core.network.ApiKeyDto
import lt.oranges.orangtask.core.network.GithubConnectionDto
import lt.oranges.orangtask.core.network.GithubDisconnectRequest
import lt.oranges.orangtask.core.network.GithubSettingsRequest
import lt.oranges.orangtask.core.network.GithubStatusResponse
import lt.oranges.orangtask.core.network.ChannelPref
import lt.oranges.orangtask.core.network.CreateApiKeyRequest
import lt.oranges.orangtask.core.network.CreateWebhookRequest
import lt.oranges.orangtask.core.network.CreatedApiKeyDto
import lt.oranges.orangtask.core.network.DeleteAccountRequest
import lt.oranges.orangtask.core.network.ImportResult
import lt.oranges.orangtask.core.network.KeepImportRequest
import lt.oranges.orangtask.core.network.KeepImportResult
import lt.oranges.orangtask.core.network.NotificationDto
import lt.oranges.orangtask.core.network.NotificationPrefs
import lt.oranges.orangtask.core.network.OrangApi
import lt.oranges.orangtask.core.network.PinRequest
import lt.oranges.orangtask.core.network.TestWebhookResponse
import lt.oranges.orangtask.core.network.TokenStore
import lt.oranges.orangtask.core.network.UpdateProfileRequest
import lt.oranges.orangtask.core.network.UpdateWebhookRequest
import lt.oranges.orangtask.core.network.UserDto
import lt.oranges.orangtask.core.network.WebhookDeliveryDto
import lt.oranges.orangtask.core.network.WebhookDto
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import lt.oranges.orangtask.notifications.ReminderScheduler
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SettingsRepository @Inject constructor(
    private val reminders: ReminderScheduler,
    private val api: OrangApi,
    private val tokenStore: TokenStore,
    private val json: Json,
    @ApplicationContext private val context: Context,
) {

    suspend fun updateProfile(name: String, avatarUrl: String?): UserDto {
        val updated = api.updateProfile(
            UpdateProfileRequest(name = name, avatarUrl = avatarUrl?.takeIf { it.isNotBlank() })
        ).user
        val cached = tokenStore.cachedUserJson
            ?.let { runCatching { json.decodeFromString(UserDto.serializer(), it) }.getOrNull() }
        val merged = updated.copy(pinEnabled = cached?.pinEnabled ?: false)
        tokenStore.cachedUserJson = json.encodeToString(UserDto.serializer(), merged)
        return merged
    }

    suspend fun pinStatus(): Boolean = api.pinStatus().hasPin

    suspend fun setPin(pin: String) {
        val revision = tokenStore.sessionRevision
        val version = api.setPin(PinRequest(pin)).pinVersion
        tokenStore.markPinVerified(revision, withContext(Dispatchers.Default) { trustFingers(); hashPin(pin) }, version)
        cacheUserPinEnabled(true)
    }

    suspend fun removePin() {
        api.removePin()
        cacheUserPinEnabled(false)
    }

    private fun cacheUserPinEnabled(enabled: Boolean) {
        val cached = tokenStore.cachedUserJson
            ?.let { runCatching { json.decodeFromString(UserDto.serializer(), it) }.getOrNull() }
            ?: return
        tokenStore.cachedUserJson =
            json.encodeToString(UserDto.serializer(), cached.copy(pinEnabled = enabled))
    }

    suspend fun notificationPrefs(): Map<String, ChannelPref> =
        api.getNotificationPrefs().prefs.also { mirrorReminderPref(it) }

    suspend fun saveNotificationPrefs(prefs: Map<String, ChannelPref>): Map<String, ChannelPref> =
        api.putNotificationPrefs(NotificationPrefs(prefs)).prefs.also { mirrorReminderPref(it) }

    // local alarms follow the same switch as the push
    private suspend fun mirrorReminderPref(prefs: Map<String, ChannelPref>) =
        reminders.setEnabled(prefs["task_reminder"]?.push != false)

    fun canRingExactly(): Boolean = reminders.canRingExactly()

    suspend fun apiKeys(): List<ApiKeyDto> = api.getApiKeys().keys

    suspend fun githubStatus(): GithubStatusResponse = api.getGithubStatus()

    suspend fun githubConnectUrl(): String = api.connectGithub().url

    suspend fun updateGithubSettings(body: GithubSettingsRequest): GithubConnectionDto =
        api.updateGithubSettings(body).connection

    suspend fun syncGithub() {
        api.syncGithub()
    }

    suspend fun disconnectGithub(deleteTasks: Boolean) {
        api.disconnectGithub(GithubDisconnectRequest(deleteTasks))
    }

    suspend fun createApiKey(name: String): CreatedApiKeyDto =
        api.createApiKey(CreateApiKeyRequest(name.trim())).key

    suspend fun deleteApiKey(id: String) {
        api.deleteApiKey(id)
    }

    suspend fun webhooks(): List<WebhookDto> = api.getWebhooks().webhooks

    suspend fun createWebhook(name: String, url: String?, direction: String, events: List<String>?): WebhookDto =
        api.createWebhook(CreateWebhookRequest(name, url, direction, events)).webhook

    suspend fun setWebhookEnabled(id: String, enabled: Boolean): WebhookDto =
        api.updateWebhook(id, UpdateWebhookRequest(enabled = enabled)).webhook

    suspend fun deleteWebhook(id: String) {
        api.deleteWebhook(id)
    }

    suspend fun webhookDeliveries(id: String): List<WebhookDeliveryDto> =
        api.getWebhookDeliveries(id).deliveries

    suspend fun testWebhook(id: String): TestWebhookResponse = api.testWebhook(id)

    suspend fun notifications(): List<NotificationDto> = api.getNotifications().notifications

    suspend fun markNotificationRead(id: String) {
        api.markNotificationRead(id)
    }

    suspend fun markAllNotificationsRead() {
        api.markAllNotificationsRead()
    }

    suspend fun exportTo(target: File) = withContext(Dispatchers.IO) {
        api.exportData().use { body ->
            body.byteStream().use { input ->
                target.outputStream().use { input.copyTo(it) }
            }
        }
    }

    suspend fun importData(export: String): ImportResult =
        api.importData(export.toRequestBody("application/json".toMediaType()))

    suspend fun importGoogleKeep(
        notes: List<JsonObject>,
        listName: String,
        includeArchived: Boolean,
        includeTrashed: Boolean,
    ): KeepImportResult = api.importGoogleKeep(
        KeepImportRequest(
            notes,
            listName.trim().ifEmpty { AppStrings.get(context, R.string.google_keep) },
            includeArchived,
            includeTrashed,
        )
    )

    suspend fun deleteAccount(email: String) {
        api.deleteAccount(DeleteAccountRequest(email))
    }
}
