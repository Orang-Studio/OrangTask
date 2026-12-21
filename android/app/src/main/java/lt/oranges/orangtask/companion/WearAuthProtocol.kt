package lt.oranges.orangtask.companion

/** Reject delayed grants from an old request, phone login, account or server. */
internal fun acceptsCompanionGrant(
    requestId: String, pendingRequest: String?, alreadyAccepted: String?,
    epoch: String, currentEpoch: String, signedIn: Boolean,
    userId: String, currentUserId: String, server: String, currentServer: String,
): Boolean = signedIn && requestId.isNotBlank() && requestId == pendingRequest &&
    requestId != alreadyAccepted && epoch.isNotBlank() && epoch == currentEpoch &&
    userId.isNotBlank() && userId == currentUserId && server == currentServer

enum class CompanionStatus {
    CHECKING, WAITING_FOR_PHONE, SIGN_IN_ON_PHONE, UNLOCK_PHONE, SIGNING_IN, CONNECTED,
}
