package lt.oranges.orangtask.core.network

import android.content.Context
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import lt.oranges.orangtask.R
import lt.oranges.orangtask.core.i18n.AppStrings
import retrofit2.HttpException
import java.io.IOException

private val errorJson = Json { ignoreUnknownKeys = true }

private const val WRONG_PIN = "Wrong PIN"

internal fun saysWrongPin(code: Int, body: String?): Boolean = code == 401 && body?.contains(WRONG_PIN) == true

/** Any other error means the server did not check the PIN. */
internal fun Throwable.isWrongPin(): Boolean = this is HttpException &&
    saysWrongPin(code(), response()?.errorBody()?.source()?.peek()?.readUtf8())

fun Throwable.userMessage(context: Context): String = when (this) {
    is HttpException -> {
        val serverError = runCatching {
            response()?.errorBody()?.string()
                ?.let { errorJson.decodeFromString(ApiErrorBody.serializer(), it).error }
        }.getOrNull()
        serverError?.takeIf { it.isNotBlank() }?.let { text -> serverErrorText(text)?.let { AppStrings.get(context, it) } ?: text }
            ?: AppStrings.get(context, R.string.request_failed, code())
    }
    is IOException -> AppStrings.get(context, R.string.network_error)
    is SerializationException -> AppStrings.get(context, R.string.something_went_wrong)
    // the app itself puts readable texts into these
    is IllegalArgumentException, is IllegalStateException ->
        message?.let { text -> serverErrorText(text)?.let { AppStrings.get(context, it) } ?: text }
            ?: AppStrings.get(context, R.string.something_went_wrong)
    else -> AppStrings.get(context, R.string.something_went_wrong)
}

// the server answers in English, unknown texts stay as they are
internal val SERVER_ERRORS = mapOf(
    "Not found" to R.string.error_not_found,
    "Not found or not owner" to R.string.error_not_found,
    "List not found" to R.string.error_not_found,
    "Tag not found" to R.string.error_not_found,
    "Member not found" to R.string.error_not_found,
    "User not found" to R.string.error_no_account,
    "Forbidden" to R.string.error_view_only,
    "Viewers cannot add tasks" to R.string.error_view_only,
    "Viewers cannot edit tasks" to R.string.error_view_only,
    "Viewers cannot move tasks" to R.string.error_view_only,
    "Viewers cannot delete tasks" to R.string.error_view_only,
    "Viewers cannot complete tasks" to R.string.error_view_only,
    "Invalid credentials" to R.string.error_wrong_login,
    "Invalid or expired code" to R.string.error_code,
    "Enter a valid 6-digit code" to R.string.six_digit_code_error,
    "Too many attempts, request a new code" to R.string.error_code_tries,
    "Too many requests" to R.string.error_too_many,
    "Invalid link" to R.string.verification_link_invalid,
    "Expired or already used link" to R.string.verification_link_invalid,
    "Invalid email" to R.string.valid_email_error,
    "Email required" to R.string.valid_email_error,
    "Email already registered" to R.string.error_email_used,
    "Email does not match" to R.string.error_email_match,
    "Password too short" to R.string.password_min_length_error,
    "Complete the CAPTCHA challenge" to R.string.captcha_security_check_incomplete,
    "Wrong PIN" to R.string.wrong_pin_try_again,
    "PIN must be 4-6 digits" to R.string.error_pin_length,
    "Unauthorized" to R.string.error_sign_in_again,
    "Already a member" to R.string.error_already_member,
    "Cannot invite yourself" to R.string.error_invite_self,
    "Cannot remove the last owner" to R.string.error_last_owner,
    "List must have at least one owner" to R.string.error_last_owner,
    "The inbox cannot be changed" to R.string.error_inbox,
    "The inbox cannot be shared" to R.string.error_inbox,
    "The inbox cannot be deleted" to R.string.error_inbox,
    "Assignee is not a member of this list" to R.string.error_assignee,
    "This task just changed, try again" to R.string.error_just_changed,
    "A task cannot be its own parent" to R.string.error_task_parent,
    "Cannot move a task under one of its own subtasks" to R.string.error_task_parent,
    "This is not an OrangTask export" to R.string.import_invalid,
    "The export is too large" to R.string.import_too_big,
    "No notes to import" to R.string.no_google_keep_notes,
    "Too many notes (max 5000 per import)" to R.string.error_too_many_notes,
    "GitHub is not connected" to R.string.github_connect_error,
)

internal fun serverErrorText(error: String): Int? = SERVER_ERRORS[error] ?: when {
    error == "This list is read-only" -> R.string.error_view_only
    error.startsWith("Webhook URL") || error.startsWith("Webhook host") -> R.string.error_webhook_url
    Regex("must be at most \\d+ characters$") in error -> R.string.error_too_long
    else -> null
}
