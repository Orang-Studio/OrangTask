package lt.oranges.orangtask.auth

import lt.oranges.orangtask.core.network.AuthResponse
import lt.oranges.orangtask.core.network.UserDto
import org.junit.Assert.*
import org.junit.Test

class AuthLoginProfileTest {
    private val user = UserDto("user-1", "person@example.invalid")

    @Test fun requiresPinPreventsHandoffWhenUserProfileOmitsThePinFlag() {
        assertTrue(loginProfile(AuthResponse(user = user, requiresPin = true))!!.pinEnabled)
    }

    @Test fun anExplicitPinFlagRemainsProtected() {
        assertTrue(loginProfile(AuthResponse(user = user.copy(pinEnabled = true)))!!.pinEnabled)
    }

    @Test fun oauthWithoutAProfileCannotAnnounceAReadyAccount() {
        assertNull(loginProfile(AuthResponse(accessToken = "access", refreshToken = "refresh")))
    }

    @Test fun anAccountWithoutPinRemainsUnprotected() {
        assertEquals(user, loginProfile(AuthResponse(user = user)))
    }
}
