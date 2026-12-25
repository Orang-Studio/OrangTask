package lt.oranges.orangtask.auth

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import lt.oranges.orangtask.core.i18n.tr
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.withResumed
import kotlinx.coroutines.awaitCancellation
import lt.oranges.orangtask.R
import lt.oranges.orangtask.settings.findActivity
import lt.oranges.orangtask.ui.components.BrandButton
import lt.oranges.orangtask.ui.components.FieldLabel
import lt.oranges.orangtask.ui.components.Logo
import lt.oranges.orangtask.ui.components.OrangTextField
import lt.oranges.orangtask.ui.components.isDarkTheme
import lt.oranges.orangtask.ui.components.rememberHaptics
import lt.oranges.orangtask.ui.theme.Gray400
import lt.oranges.orangtask.ui.theme.Ink900

@Composable
fun PinScreen(
    onLeave: () -> Unit,
    onUnlocked: () -> Unit = {},
    // asked again inside the app before the lock is made weaker
    confirming: Boolean = false,
    viewModel: PinViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val haptics = rememberHaptics()

    LaunchedEffect(Unit) {
        viewModel.countDown()
        viewModel.unlocked.collect {
            haptics.success()
            onUnlocked()
        }
    }
    LaunchedEffect(state.error) {
        if (state.error != null) haptics.error()
    }

    val activity = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val focus = remember { FocusRequester() }
    val promptTitle = tr(R.string.unlock_your_tasks)
    val usePin = tr(R.string.use_pin)
    var asked by rememberSaveable { mutableStateOf(false) }
    var biometrics by remember { mutableStateOf(false) }
    fun typePin() { runCatching { focus.requestFocus() } }
    fun ask() = viewModel.askBiometrics(activity, promptTitle, usePin, ::typePin)

    LaunchedEffect(Unit) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            try {
                // android refuses the dialog before the app is in front
                lifecycle.withResumed {
                    // a finger may have been added while the app was away
                    biometrics = viewModel.canUseBiometrics
                    if (!asked) if (biometrics) ask() else typePin()
                    asked = true
                }
                awaitCancellation()
            } finally {
                if (activity.findActivity()?.isChangingConfigurations != true) {
                    asked = false
                    viewModel.closeBiometrics()
                }
            }
        }
    }

    val background = if (isDarkTheme()) Ink900 else MaterialTheme.colorScheme.background
    val pinTextStyle = TextStyle(fontSize = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = 12.sp)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(background)
            .safeDrawingPadding(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .widthIn(max = 400.dp)
                .padding(16.dp),
        ) {
            Logo(48.dp)

            if (state.recoverMessage != null) {

                Text(
                    tr(R.string.reset_pin_title),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 2.sp,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.padding(top = 16.dp),
                )
                Text(
                    state.recoverMessage ?: "",
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp, bottom = 32.dp),
                )

                OrangTextField(
                    value = state.recoverCode,
                    onValueChange = viewModel::onRecoverCodeChange,
                    placeholder = tr(R.string.pin_reset_code_placeholder),
                    centered = true,
                    textStyle = pinTextStyle,
                    minHeight = 64.dp,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                )

                state.recoverError?.let {
                    Text(it, fontSize = 14.sp, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 16.dp))
                }

                Spacer(Modifier.height(24.dp))
                BrandButton(
                    text = if (state.recoverBusy) tr(R.string.sending_reset_code)
                    else tr(R.string.remove_pin_and_continue),
                    onClick = viewModel::submitPinReset,
                    enabled = state.recoverCode.length == 6 && !state.recoverBusy,
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(onClick = viewModel::requestPinReset, enabled = !state.recoverBusy, modifier = Modifier.padding(top = 8.dp)) {
                    Text(tr(R.string.resend_code), fontSize = 14.sp, color = Gray400)
                }
                TextButton(onClick = viewModel::backToPinEntry) {
                    Text(tr(R.string.back_to_pin_entry), fontSize = 14.sp, color = Gray400)
                }
            } else {

                Text(
                    tr(R.string.enter_your_pin),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 2.sp,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.padding(top = 16.dp),
                )
                Text(
                    tr(R.string.unlock_your_tasks),
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp, bottom = 32.dp),
                )

                OrangTextField(
                    value = state.pin,
                    onValueChange = viewModel::onPinChange,
                    placeholder = tr(R.string.pin_placeholder),
                    centered = true,
                    isError = state.error != null,
                    isPassword = true,
                    textStyle = pinTextStyle,
                    minHeight = 64.dp,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { viewModel.verify() }),
                    modifier = Modifier.focusRequester(focus),
                )

                val problem = if (state.waitSeconds > 0) {
                    tr(R.string.wrong_pin_wait, DateUtils.formatElapsedTime(state.waitSeconds))
                } else state.error
                if (problem != null) {
                    Text(
                        problem,
                        fontSize = 14.sp,
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 16.dp),
                    )
                }

                Spacer(Modifier.height(24.dp))
                BrandButton(
                    text = tr(R.string.unlock),
                    onClick = viewModel::verify,
                    enabled = state.pin.length >= 4 && !state.submitting && state.waitSeconds == 0L,
                    modifier = Modifier.fillMaxWidth(),
                )

                if (biometrics) {
                    BrandButton(
                        text = tr(R.string.fingerprint_or_face),
                        secondary = true,
                        onClick = ::ask,
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    )
                }

                if (!confirming) TextButton(onClick = viewModel::requestPinReset, enabled = !state.recoverBusy, modifier = Modifier.padding(top = 16.dp)) {
                    Text(
                        if (state.recoverBusy) tr(R.string.sending_reset_code)
                        else tr(R.string.forgot_pin),
                        fontSize = 14.sp,
                        color = Gray400,
                    )
                }
                state.recoverError?.let {
                    Text(it, fontSize = 14.sp, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 4.dp))
                }
                TextButton(onClick = { viewModel.reset(); onLeave() }) {
                    Text(tr(if (confirming) R.string.cancel else R.string.sign_out_instead), fontSize = 14.sp, color = Gray400)
                }
            }
        }
    }
}
