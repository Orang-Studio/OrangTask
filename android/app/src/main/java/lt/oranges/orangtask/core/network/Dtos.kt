package lt.oranges.orangtask.core.network

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import lt.oranges.orangtask.BuildConfig

@Serializable
data class UserDto(
    val id: String,
    val email: String,
    val name: String? = null,
    @SerialName("avatar_url") val avatarUrl: String? = null,
    @SerialName("pin_enabled") val pinEnabled: Boolean = false,
    // changes with every new PIN, older servers dont send it
    @SerialName("pin_version") val pinVersion: String? = null,
    val timezone: String? = null,
)

@Serializable
data class AuthResponse(
    val user: UserDto? = null,
    @SerialName("requires_pin") val requiresPin: Boolean = false,
    @SerialName("requires_email_2fa") val requiresEmail2fa: Boolean = false,
    @SerialName("requires_email_verification") val requiresEmailVerification: Boolean = false,
    @SerialName("recaptcha_required") val recaptchaRequired: Boolean = false,
    @SerialName("access_token") val accessToken: String? = null,
    @SerialName("refresh_token") val refreshToken: String? = null,
)

@Serializable
data class MeResponse(
    val user: UserDto,
    @SerialName("requires_pin") val requiresPin: Boolean = false,
)

@Serializable
data class OkResponse(
    val ok: Boolean = false,
    @SerialName("access_token") val accessToken: String? = null,
    @SerialName("pin_version") val pinVersion: String? = null,
)

@Serializable
data class ProvidersResponse(val github: Boolean = false, val google: Boolean = false)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class DeviceTokenRequest(
    val token: String,
    val platform: String = "android",
    // tells the server this version understands silent reminder messages
    @EncodeDefault val reminders: Boolean = !BuildConfig.IS_WEAR_APP,
)

@Serializable data class LoginRequest(
    val email: String,
    val password: String,
    @SerialName("recaptcha_token") val recaptchaToken: String? = null,
)
@Serializable data class RegisterRequest(
    val email: String,
    val password: String,
    val name: String,
    @SerialName("recaptcha_token") val recaptchaToken: String? = null,
)
@Serializable data class DemoRequest(val lang: String, val timezone: String)
@Serializable data class TimezoneRequest(val timezone: String)
@Serializable data class EmailCodeRequest(val email: String, val code: String)
@Serializable data class EmailRequest(val email: String)
@Serializable data class ResetPasswordRequest(val email: String, val code: String, val password: String)
@Serializable data class PinRequest(val pin: String)
@Serializable data class CodeRequest(val code: String)
@Serializable data class LogoutRequest(@SerialName("refresh_token") val refreshToken: String? = null)

@Serializable data class ApiErrorBody(val error: String? = null)
