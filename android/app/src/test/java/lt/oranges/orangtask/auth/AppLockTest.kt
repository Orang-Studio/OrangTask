package lt.oranges.orangtask.auth

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val MINUTE = 60_000L

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AppLockTest {
    private val prefs = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("lock", 0)
    private var now = Moment(boot = 7, elapsed = 500 * MINUTE)
    private var lock = AppLock(prefs) { now }

    private fun pass(millis: Long) { now = now.copy(elapsed = now.elapsed + millis) }
    private fun startProcessAgain() { lock = AppLock(prefs) { now } }
    private fun openWith(lockAfter: Long) {
        lock.appShown()
        lock.unlock()
        lock.changeLockAfter(lockAfter)
    }

    @Test fun asksAtTheFirstStartAlsoAfterAnUpdate() {
        prefs.edit().putLong("pin_verified_until", Long.MAX_VALUE).commit()
        startProcessAgain()
        lock.appShown()
        assertFalse(lock.open)
        assertEquals(0L, lock.lockAfter)
        assertTrue(lock.biometrics)
    }

    @Test fun rightAwayLocksOnLeavingAndNotWhileInUse() {
        openWith(0)
        pass(600 * MINUTE)
        assertTrue(lock.openNow)
        lock.appLeft()
        assertFalse(lock.open)
        lock.appShown()
        assertFalse(lock.open)
    }

    @Test fun countsFromLeavingAndLocksAtExactlyTheLimit() {
        openWith(10 * MINUTE)
        pass(60 * MINUTE)
        lock.appLeft()
        pass(10 * MINUTE - 1)
        assertTrue(lock.openNow)
        lock.appShown()
        assertTrue(lock.open)
        lock.appLeft()
        pass(10 * MINUTE)
        assertFalse(lock.openNow)
        lock.appShown()
        assertFalse(lock.open)
    }

    @Test fun aForceStopKeepsTheTime() {
        openWith(10 * MINUTE)
        lock.appLeft()
        pass(9 * MINUTE)
        startProcessAgain()
        assertTrue(lock.openNow)
        pass(MINUTE)
        startProcessAgain()
        assertFalse(lock.open)
        lock.appShown()
        assertFalse(lock.open)
    }

    @Test fun killedWhileOpenAsksAgain() {
        openWith(60 * MINUTE)
        lock.appLeft()
        lock.appShown()
        startProcessAgain()
        assertFalse(lock.open)
    }

    @Test fun aRestartLocksEvenWhenTheNewUptimeLooksRight() {
        openWith(60 * MINUTE)
        lock.appLeft()
        now = Moment(boot = 8, elapsed = now.elapsed + 1)
        startProcessAgain()
        assertFalse(lock.open)
    }

    @Test fun timeGoingBackLocks() {
        openWith(60 * MINUTE)
        lock.appLeft()
        pass(-1)
        assertFalse(lock.openNow)
        lock.appShown()
        assertFalse(lock.open)
    }

    @Test fun anAnswerAfterLeavingDoesNotOpen() {
        lock.appShown()
        lock.appLeft()
        lock.unlock()
        assertFalse(lock.open)
    }

    @Test fun knowsThePinOnlyAfterItWasStored() {
        assertNull(lock.matches("1234"))
        lock.remember(hashPin("1234"), "a")
        assertEquals(true, lock.matches("1234"))
        assertEquals(false, lock.matches("1235"))
        assertFalse(prefs.all.values.any { "1234" == it })
        assertFalse(hashPin("1234") == hashPin("1234"))
    }

    @Test fun aNewPinFromAnotherDeviceWins() {
        openWith(60 * MINUTE)
        lock.remember(hashPin("1234"), "a")
        lock.follow(enabled = true, version = null)
        lock.follow(enabled = true, version = "a")
        assertTrue(lock.open && lock.knowsPin)
        lock.follow(enabled = true, version = "b")
        assertFalse(lock.open || lock.knowsPin)
    }

    @Test fun aRemovedPinIsForgotten() {
        lock.remember(hashPin("1234"), "a")
        lock.follow(enabled = false, version = null)
        assertNull(lock.matches("1234"))
    }

    @Test fun signingOutClearsEverything() {
        openWith(60 * MINUTE)
        lock.remember(hashPin("1234"), "a")
        lock.changeBiometrics(false)
        lock.wrongTry()
        lock.reset()
        assertTrue(prefs.all.isEmpty())
        assertFalse(lock.open)
        assertEquals(0L, lock.lockAfter)
        assertTrue(lock.biometrics)
    }

    @Test fun wrongTriesWaitLongerEachTime() {
        repeat(4) { lock.wrongTry() }
        assertEquals(0L, lock.waitLeft())
        val waits = List(6) { lock.wrongTry(); lock.waitLeft() / 1000 }
        assertEquals(listOf(30L, 60L, 300L, 900L, 3600L, 3600L), waits)
        pass(20 * MINUTE)
        startProcessAgain()
        assertEquals(40 * MINUTE, lock.waitLeft())
        // a restart is no way around it
        now = Moment(boot = 8, elapsed = MINUTE)
        assertEquals(59 * MINUTE, lock.waitLeft())
        now = Moment(boot = 8, elapsed = 60 * MINUTE)
        assertEquals(0L, lock.waitLeft())
        lock.appShown()
        lock.unlock()
        lock.wrongTry()
        assertEquals(0L, lock.waitLeft())
    }
}
