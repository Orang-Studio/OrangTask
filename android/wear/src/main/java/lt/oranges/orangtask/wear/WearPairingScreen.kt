package lt.oranges.orangtask.wear

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.material.CircularProgressIndicator
import lt.oranges.orangtask.R
import lt.oranges.orangtask.companion.CompanionStatus
import lt.oranges.orangtask.core.i18n.tr

@Composable
fun WearPairingScreen(viewModel: WearPairingViewModel = hiltViewModel()) {
    val status by viewModel.status.collectAsStateWithLifecycle()
    val openingPhone by viewModel.openingPhone.collectAsStateWithLifecycle()
    val phoneOpened by viewModel.phoneOpened.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val (message, hint) = when (status) {
        CompanionStatus.CHECKING -> R.string.wear_pairing_checking to R.string.wear_pairing_checking_hint
        CompanionStatus.WAITING_FOR_PHONE -> R.string.wear_pairing_waiting to R.string.wear_pairing_waiting_hint
        CompanionStatus.SIGN_IN_ON_PHONE -> R.string.wear_pairing_sign_in to R.string.wear_pairing_sign_in_hint
        CompanionStatus.UNLOCK_PHONE -> R.string.wear_pairing_unlock to R.string.wear_pairing_unlock_hint
        CompanionStatus.SIGNING_IN -> R.string.wear_pairing_signing_in to R.string.wear_pairing_signing_in_hint
        CompanionStatus.CONNECTED -> R.string.wear_pairing_connected to R.string.wear_pairing_connected_hint
    }
    WearPage(tr(R.string.wear_pairing_title)) {
        item { WearMessage(tr(message)) }
        if (status == CompanionStatus.CHECKING || status == CompanionStatus.SIGNING_IN ||
            status == CompanionStatus.CONNECTED) item {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(28.dp))
            }
        }
        item { WearMessage(tr(hint)) }
        error?.let { item { WearMessage(it) } }
        when {
            openingPhone -> item { WearMessage(tr(R.string.wear_pairing_opening_phone)) }
            phoneOpened -> item { WearMessage(tr(R.string.wear_pairing_phone_opened)) }
        }
        if (status != CompanionStatus.CONNECTED) {
            item { WearAction(tr(R.string.wear_retry), icon = Icons.Outlined.Refresh,
                enabled = !openingPhone, onClick = viewModel::retry) }
            item { WearAction(tr(R.string.wear_pairing_open_phone), icon = Icons.Outlined.PhoneAndroid,
                enabled = !openingPhone, onClick = viewModel::openPhone) }
        }
    }
}
