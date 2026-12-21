package lt.oranges.orangtask.companion

import com.google.android.gms.wearable.CapabilityInfo
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.WearableListenerService
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/** The Data Layer starts this service even when the phone Activity is closed. */
@AndroidEntryPoint
class WearAuthListenerService : WearableListenerService() {
    @Inject lateinit var companion: WearAuthCompanion

    override fun onDataChanged(events: DataEventBuffer) {
        // No payload/callback-buffer reference escapes. The durable worker reads
        // the latest stored state, so merged and reordered callbacks are harmless.
        if (events.any { it.dataItem.uri.path.orEmpty().startsWith(WearAuthCompanion.PREFIX) }) companion.schedule()
    }

    override fun onCapabilityChanged(capabilityInfo: CapabilityInfo) {
        companion.schedule()
    }
}
