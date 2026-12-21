package lt.oranges.orangtask.core.network

/** A revision identifies a login, so an old refresh response cannot change a newer login. */
data class SessionTokens(
    val accessToken: String?,
    val refreshToken: String?,
    val revision: Long,
)

interface SessionTokenAccess {
    val accessToken: String?
    val refreshToken: String?
    fun snapshot(): SessionTokens
    fun replaceAccessToken(expectedRevision: Long, access: String): Boolean
    fun expireSession(expectedRevision: Long): Boolean
}
