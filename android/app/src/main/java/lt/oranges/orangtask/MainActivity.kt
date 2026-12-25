package lt.oranges.orangtask

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalView
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.activity.viewModels
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import lt.oranges.orangtask.auth.CaptchaCallback
import lt.oranges.orangtask.auth.CaptchaTokenStore
import lt.oranges.orangtask.auth.SessionState
import lt.oranges.orangtask.auth.SessionViewModel
import lt.oranges.orangtask.core.i18n.AppStrings
import lt.oranges.orangtask.core.network.TokenStore
import lt.oranges.orangtask.navigation.AppNavHost
import lt.oranges.orangtask.ui.components.isDarkTheme
import lt.oranges.orangtask.ui.theme.OrangTaskTheme
import lt.oranges.orangtask.ui.theme.ThemePrefs

@AndroidEntryPoint
class MainActivity : LocalizedActivity() {
    private val sessionViewModel: SessionViewModel by viewModels()

    @Inject
    lateinit var captchaTokenStore: CaptchaTokenStore

    @Inject
    lateinit var themePrefs: ThemePrefs

    @Inject
    lateinit var tokenStore: TokenStore

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        splash.setKeepOnScreenCondition {
            sessionViewModel.state.value is SessionState.Loading
        }

        setContent {
            OrangTaskTheme(mode = themePrefs.mode) {

                val dark = isDarkTheme()
                val view = LocalView.current
                SideEffect {
                    val controller = WindowCompat.getInsetsController(window, view)
                    controller.isAppearanceLightStatusBars = !dark
                    controller.isAppearanceLightNavigationBars = !dark
                }
                val state by sessionViewModel.state.collectAsStateWithLifecycle()
                val hasPin = (state as? SessionState.Active)?.user?.pinEnabled == true
                LaunchedEffect(hasPin) { hideFromRecents(hasPin) }
                AppNavHost(sessionState = state, sessionViewModel = sessionViewModel)
            }
        }

        handleDeepLink(intent)
    }

    override fun onStart() {
        tokenStore.appLock.appShown()
        super.onStart()
        sessionViewModel.onShown()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) tokenStore.appLock.appLeft()
    }

    private fun hideFromRecents(hide: Boolean) {
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(!hide)
        // older phones only have this one, it blocks screenshots too
        else window.setFlags(if (hide) WindowManager.LayoutParams.FLAG_SECURE else 0, WindowManager.LayoutParams.FLAG_SECURE)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleDeepLink(intent)
    }

    private fun handleDeepLink(intent: Intent?) {
        val data = intent?.data ?: return
        intent.data = null
        when {
            data.scheme == "orangtask" && data.host == "auth-callback" -> handleOAuthCallback(data)
            data.scheme == "orangtask" && data.host == "github-callback" -> handleGithubCallback(data)
            data.scheme == "orangtask" && data.host == "magic-link" -> handleMagicLink(data)
            data.scheme == "orangtask" && data.host == "recaptcha" -> {
                CaptchaCallback.tokenFrom(data.toString())?.let(captchaTokenStore::set)
            }
            data.scheme == "https" && data.host == "task.oranges.lt" -> handleAppLink(data)
        }
    }

    private fun handleOAuthCallback(data: Uri) {
        val access = data.getQueryParameter("access")
        val refresh = data.getQueryParameter("refresh")
        val error = data.getQueryParameter("error")
        when {
            access != null && refresh != null -> sessionViewModel.onOAuthTokens(access, refresh)
            error != null -> Toast.makeText(this, oauthErrorMessage(error), Toast.LENGTH_LONG).show()
        }
    }

    private fun handleGithubCallback(data: Uri) {
        val message = if (data.getQueryParameter("connected") == "1") {
            AppStrings.get(this, R.string.github_connected)
        } else {
            AppStrings.get(this, R.string.github_connect_error)
        }
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun handleAppLink(data: Uri) {
        when {
            data.path == "/auth/magic" -> handleMagicLink(data)
            data.path == "/login" && data.getQueryParameter("verification") == "success" -> {
                Toast.makeText(this, AppStrings.get(this, R.string.email_verified_sign_in), Toast.LENGTH_LONG).show()
            }
            data.path == "/login" && data.getQueryParameter("verification") == "invalid" -> {
                Toast.makeText(this, AppStrings.get(this, R.string.verification_link_invalid), Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun handleMagicLink(data: Uri) {
        sessionViewModel.onMagicLink(data.toString()) { message ->
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        }
    }

    private fun oauthErrorMessage(code: String): String = when (code) {
        "no_email" -> AppStrings.get(this, R.string.oauth_no_email)
        "link_in_use" -> AppStrings.get(this, R.string.oauth_link_in_use)
        "state" -> AppStrings.get(this, R.string.oauth_state)
        else -> AppStrings.get(this, R.string.oauth_generic)
    }
}
