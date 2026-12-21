package lt.oranges.orangtask.notifications

import javax.inject.Inject
import javax.inject.Singleton

/** No Firebase in this build, so there is nothing to register. */
@Singleton
class PushRegistrar @Inject constructor() {
    fun register() = Unit
    fun unregister() = Unit
}
