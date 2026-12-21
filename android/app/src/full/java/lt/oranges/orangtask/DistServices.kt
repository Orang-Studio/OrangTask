package lt.oranges.orangtask

import lt.oranges.orangtask.companion.WearAuthCompanion
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DistServices @Inject constructor(private val wearAuthCompanion: WearAuthCompanion) {
    fun start() = wearAuthCompanion.start()
}
