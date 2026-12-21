package lt.oranges.orangtask

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import lt.oranges.orangtask.auth.SessionState
import lt.oranges.orangtask.auth.SessionViewModel
import lt.oranges.orangtask.notifications.AppNotifications
import lt.oranges.orangtask.wear.WearApp
import lt.oranges.orangtask.wear.WearTheme

@AndroidEntryPoint
class MainActivity : LocalizedActivity() {
    private val sessionViewModel: SessionViewModel by viewModels()
    private var notificationTaskId by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        notificationTaskId = savedInstanceState?.getString("notification_task")
            ?: intent.getStringExtra(AppNotifications.EXTRA_TASK_ID)

        splash.setKeepOnScreenCondition {
            sessionViewModel.state.value is SessionState.Loading
        }

        setContent {
            WearTheme {
                val state by sessionViewModel.state.collectAsStateWithLifecycle()
                WearApp(state, notificationTaskId) {
                    notificationTaskId = null
                    intent.removeExtra(AppNotifications.EXTRA_TASK_ID)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(AppNotifications.EXTRA_TASK_ID)?.let { notificationTaskId = it }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("notification_task", notificationTaskId)
        super.onSaveInstanceState(outState)
    }
}
