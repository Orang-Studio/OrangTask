package lt.oranges.orangtask.companion

import org.junit.Assert.*
import org.junit.Test

class WearAuthProtocolTest {
    private fun accepts(request: String = "request", pending: String? = "request", accepted: String? = null,
        epoch: String = "login", current: String = "login", signedIn: Boolean = true,
        user: String = "user", currentUser: String = "user", server: String = "https://task.oranges.lt") =
        acceptsCompanionGrant(request, pending, accepted, epoch, current, signedIn,
            user, currentUser, server, "https://task.oranges.lt")

    @Test fun activePhoneGrantMatchesThePendingWatchRequest() { assertTrue(accepts()) }
    @Test fun delayedLoginCannotUndoPhoneLogout() { assertFalse(accepts(signedIn = false)) }
    @Test fun previousPhoneLoginCannotReplaceTheCurrentAccount() {
        assertFalse(accepts(epoch = "previous"))
        assertFalse(accepts(user = "previous-user"))
    }
    @Test fun duplicateResponseCannotOverwriteRenewedWatchCredentials() { assertFalse(accepts(accepted = "request")) }
    @Test fun oldOrUnsolicitedRequestCannotInstallCredentials() {
        assertFalse(accepts(request = "previous"))
        assertFalse(accepts(pending = null))
    }
    @Test fun serverConfigurationMustMatchBeforeSharingLogin() { assertFalse(accepts(server = "https://another.example")) }
}
