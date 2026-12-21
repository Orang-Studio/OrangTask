package lt.oranges.orangtask.wear

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.navArgument
import androidx.wear.compose.material.CircularProgressIndicator
import androidx.wear.compose.navigation.*
import lt.oranges.orangtask.R
import lt.oranges.orangtask.auth.SessionState
import lt.oranges.orangtask.core.i18n.tr
import lt.oranges.orangtask.home.SyncViewModel
import lt.oranges.orangtask.search.SearchUiState
import lt.oranges.orangtask.search.SearchViewModel

@Composable
fun WearApp(session: SessionState,
    notificationTaskId: String? = null, onNotificationHandled: () -> Unit = {}) {
    val nav = rememberSwipeDismissableNavController()
    val pairingVm: WearPairingViewModel = hiltViewModel()
    val openingPhone by pairingVm.openingPhone.collectAsStateWithLifecycle()
    val phoneOpened by pairingVm.phoneOpened.collectAsStateWithLifecycle()
    val phoneError by pairingVm.error.collectAsStateWithLifecycle()
    val notificationVm: WearNotificationViewModel = hiltViewModel()
    val notificationTarget by notificationVm.target.collectAsStateWithLifecycle()
    val notificationError by notificationVm.error.collectAsStateWithLifecycle()
    val phase = when (session) {
        SessionState.Loading -> "loading"
        SessionState.LoggedOut, SessionState.RequiresPin -> "pairing"
        is SessionState.Active -> "active"
    }
    val accountId = (session as? SessionState.Active)?.user?.id
    LaunchedEffect(phase, accountId) {
        nav.navigate(if (phase == "active") "view/today" else phase) {
            popUpTo(nav.graph.id) { inclusive = true }
            launchSingleTop = true
        }
    }
    LaunchedEffect(phase, notificationTaskId) {
        if (phase == "active" && notificationTaskId != null) notificationVm.openTask(notificationTaskId)
    }
    LaunchedEffect(phase, notificationTarget) {
        if (phase == "active") notificationTarget?.takeIf { it.taskId == notificationTaskId }?.let { target ->
            nav.navigate("task/${Uri.encode(target.listId)}/${Uri.encode(target.taskId)}") { launchSingleTop = true }
            notificationVm.handled()
            onNotificationHandled()
        }
    }
    if (session is SessionState.Active) {
        val context = LocalContext.current
        val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
        LaunchedEffect(session.user?.id) {
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context,
                    Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        val sync: SyncViewModel = hiltViewModel()
        LifecycleStartEffect(session.user?.id) {
            sync.start()
            onStopOrDispose { sync.stop() }
        }
    }
    fun tasks(listId: String, taskId: String) {
        nav.navigate(if (taskId.isBlank()) "list/${Uri.encode(listId)}"
            else "task/${Uri.encode(listId)}/${Uri.encode(taskId)}")
    }
    SwipeDismissableNavHost(navController = nav, startDestination = "loading") {
        composable("loading") { WearLoading() }
        composable("pairing") { WearPairingScreen(pairingVm) }
        composable("view/{kind}", arguments = listOf(navArgument("kind") { type = NavType.StringType })) { entry ->
            if (session is SessionState.Active) WearTaskListScreen(hiltViewModel(entry),
                onMenu = { nav.navigate("menu") }, onBack = { nav.popBackStack() }, onTask = ::tasks)
        }
        composable("list/{listId}", arguments = listOf(navArgument("listId") { type = NavType.StringType })) { entry ->
            if (session is SessionState.Active) WearTaskListScreen(hiltViewModel(entry),
                onMenu = { nav.navigate("menu") }, onBack = { nav.popBackStack() }, onTask = ::tasks)
        }
        composable("task/{listId}/{task}", arguments = listOf(
            navArgument("listId") { type = NavType.StringType }, navArgument("task") { type = NavType.StringType },
        )) { entry ->
            if (session is SessionState.Active) WearTaskDetailScreen(hiltViewModel(entry), onBack = { nav.popBackStack() }, onTask = ::tasks)
        }
        composable("menu") {
            if (session is SessionState.Active) WearPage(tr(R.string.app_name), onBack = { nav.popBackStack() }) {
                listOf("today" to R.string.today, "all" to R.string.all_tasks,
                    "upcoming" to R.string.upcoming, "overdue" to R.string.overdue,
                    "assigned" to R.string.assigned_to_me).forEach { (kind, label) ->
                    item { WearAction(tr(label), icon = Icons.Default.Checklist) { nav.navigate("view/$kind") } }
                }
                item { WearAction(tr(R.string.lists), icon = Icons.Default.Folder) { nav.navigate("lists") } }
                item { WearAction(tr(R.string.search), icon = Icons.Default.Search) { nav.navigate("search") } }
                item { WearAction(tr(R.string.scratchpads), icon = Icons.Default.Notes) { nav.navigate("notes") } }
                item { WearAction(tr(R.string.notifications), icon = Icons.Default.Notifications) { nav.navigate("notifications") } }
                item { WearAction(tr(R.string.settings), icon = Icons.Default.Settings) { nav.navigate("settings") } }
            }
        }
        composable("lists") {
            if (session is SessionState.Active) WearListsScreen(onBack = { nav.popBackStack() },
                onList = { nav.navigate("list/${Uri.encode(it)}") })
        }
        composable("search") {
            if (session is SessionState.Active) WearSearchScreen(onBack = { nav.popBackStack() }, onTask = ::tasks)
        }
        composable("notes") {
            if (session is SessionState.Active) WearScratchpadsScreen(onBack = { nav.popBackStack() })
        }
        composable("notifications") {
            if (session is SessionState.Active) WearNotificationsScreen(onBack = { nav.popBackStack() }, onTask = ::tasks)
        }
        composable("settings") {
            if (session is SessionState.Active) WearSettingsScreen(session.user,
                onBack = { nav.popBackStack() }, onOpenPhone = pairingVm::openPhone,
                phoneLoginOpening = openingPhone, phoneLoginOpened = phoneOpened, phoneLoginError = phoneError)
        }
    }
    if (phase == "active" && notificationError != null) {
        val dismiss = { notificationVm.handled(); onNotificationHandled() }
        Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                WearPage(tr(R.string.notifications)) {
                    notificationError!!.chunked(160).forEach { block -> item { WearMessage(block) } }
                    item { WearAction(tr(R.string.wear_retry)) { notificationTaskId?.let(notificationVm::openTask) } }
                    item { WearAction(tr(R.string.wear_dismiss), onClick = dismiss) }
                }
            }
        }
    }
}

@Composable
private fun WearLoading() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(32.dp))
    }
}

@Composable
private fun WearSearchScreen(onBack: () -> Unit, onTask: (String, String) -> Unit,
    vm: SearchViewModel = hiltViewModel()) {
    val query by vm.query.collectAsStateWithLifecycle()
    val state by vm.state.collectAsStateWithLifecycle()
    val input = rememberWearTextInput()
    WearPage(tr(R.string.search), onBack) {
        item { val title = tr(R.string.search_tasks_placeholder)
            WearAction(title, query.takeIf { it.isNotBlank() }, Icons.Default.Search) {
                input(title, query, vm::onQueryChange)
            }
        }
        when (val result = state) {
            SearchUiState.Idle -> item { WearMessage(tr(R.string.wear_search_hint)) }
            SearchUiState.Searching -> item { WearMessage(tr(R.string.searching)) }
            is SearchUiState.Error -> item { WearMessage(result.message) }
            is SearchUiState.Results -> {
                if (result.results.isEmpty()) item { WearMessage(tr(R.string.no_tasks_yet)) }
                items(result.results.size) { index ->
                    val task = result.results[index]
                    WearAction(task.title, task.listName) { onTask(task.listId, task.id) }
                }
            }
        }
    }
}
