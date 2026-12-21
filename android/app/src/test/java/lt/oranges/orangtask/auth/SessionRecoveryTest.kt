package lt.oranges.orangtask.auth

import lt.oranges.orangtask.core.network.UserDto
import org.junit.Assert.assertEquals
import org.junit.Test

class SessionRecoveryTest {
    private val user = UserDto("user-1", "person@example.invalid", pinEnabled = true)

    @Test fun unreachableServerDoesNotDiscardStoredCredentialsWithoutACachedProfile() {
        assertEquals(SessionState.Active(null), recoverStoredSession(true, null, false))
    }

    @Test fun cachedProfileRemainsUsableWhileTheServerIsUnreachable() {
        assertEquals(SessionState.Active(user), recoverStoredSession(true, user, false))
    }

    @Test fun phonePinStillProtectsTheOfflinePhoneSession() {
        assertEquals(SessionState.RequiresPin, recoverStoredSession(true, user, true))
    }

    @Test fun missingCredentialsRemainLoggedOutEvenWhenAProfileIsCached() {
        assertEquals(SessionState.LoggedOut, recoverStoredSession(false, user, false))
    }

    @Test fun rejectedCredentialsCannotBeRestoredByACachedPinProtectedProfile() {
        assertEquals(SessionState.LoggedOut, recoverStoredSession(false, user, true))
    }
}
