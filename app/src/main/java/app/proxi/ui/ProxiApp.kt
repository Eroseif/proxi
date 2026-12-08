package app.proxi.ui

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.proxi.CrashReporter
import app.proxi.data.NotifPrefs
import app.proxi.games.GameCatalog
import app.proxi.wireless.GameManager
import app.proxi.data.ProfileEntity
import app.proxi.data.SettingsStore
import app.proxi.wireless.DiagnosticsPermissions
import app.proxi.wireless.NearbyManager
import app.proxi.wireless.NearbyService
import app.proxi.wireless.WirelessDiagnosticsScreen

@Composable
fun ProxiApp(vm: MainViewModel = viewModel()) {
    val context = LocalContext.current
    var permsOk by remember { mutableStateOf(DiagnosticsPermissions.allGranted(context)) }
    val state by vm.state.collectAsStateWithLifecycle()
    var crash by remember { mutableStateOf(CrashReporter.pending(context)) }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        crash?.let { report ->
            AlertDialog(
                onDismissRequest = { CrashReporter.clear(context); crash = null },
                title = { Text("PROXI closed unexpectedly") },
                text = { Text("A short report was saved on this phone (technical details only, no messages). Sharing it helps fix the problem.") },
                confirmButton = {
                    TextButton(onClick = {
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, report)
                        }
                        context.startActivity(Intent.createChooser(send, "Share crash report"))
                        CrashReporter.clear(context)
                        crash = null
                    }) { Text("Share report") }
                },
                dismissButton = { TextButton(onClick = { CrashReporter.clear(context); crash = null }) { Text("Dismiss") } }
            )
        }
        if (!permsOk) {
            PermissionGate(onGranted = { permsOk = true })
            return@Surface
        }
        when (val s = state) {
            ProfileState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                androidx.compose.foundation.layout.Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(20.dp)) {
                    androidx.compose.foundation.Image(
                        androidx.compose.ui.res.painterResource(app.proxi.R.drawable.proxi_logo_white),
                        contentDescription = "PROXI",
                        modifier = Modifier.size(96.dp),
                        colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(MaterialTheme.colorScheme.onBackground)
                    )
                    CircularProgressIndicator()
                }
            }
            ProfileState.None -> ProfileScreen(
                initial = null,
                isSetup = true,
                onSave = { name, age, showAge, showPic, pic, remove ->
                    vm.saveProfile(name, age, showAge, showPic, pic, remove) {}
                },
                onBack = null
            )
            is ProfileState.Ready -> ReadyNav(s.profile, vm)
        }
    }
}

@Composable
private fun ReadyNav(profile: ProfileEntity, vm: MainViewModel) {
    val nav = rememberNavController()
    val context = LocalContext.current
    val prefs by SettingsStore.flow(context).collectAsStateWithLifecycle(NotifPrefs())
    val backgroundOn by rememberUpdatedState(prefs.background)
    val openChat by IntentRouter.chat.collectAsStateWithLifecycle()
    val gameSession by GameManager.session.collectAsStateWithLifecycle()
    val gameInvite by GameManager.incomingInvite.collectAsStateWithLifecycle()

    // A game starts (we invited someone, or accepted an invitation): show the game screen.
    LaunchedEffect(gameSession?.id) {
        if (gameSession != null) nav.navigate("game") { launchSingleTop = true }
    }
    gameInvite?.let { inv ->
        AlertDialog(
            onDismissRequest = { },
            icon = { GameLogo(inv.gameId, 44.dp) },
            title = { Text("${inv.peerName} invites you to play") },
            text = { Text(GameCatalog.title(inv.gameId)) },
            confirmButton = { TextButton(onClick = { GameManager.accept() }) { Text("Play") } },
            dismissButton = { TextButton(onClick = { GameManager.decline() }) { Text("Decline") } }
        )
    }

    LaunchedEffect(profile, profile.picturePath?.let { java.io.File(it).lastModified() }) {
        NearbyManager.setProfile(profile.name, profile.age, profile.showAge, profile.showPicture, profile.picturePath)
    }
    // Background mode: a foreground service keeps discovery running while the app is closed.
    LaunchedEffect(prefs.background) {
        val intent = Intent(context, NearbyService::class.java)
        if (prefs.background) ContextCompat.startForegroundService(context, intent) else context.stopService(intent)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { NearbyManager.start() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (!backgroundOn) NearbyManager.stop() }

    // Ask for the notification permission once (Android 13+); the app works without it.
    // At start, if Bluetooth is off, ask the user to switch it on (once per launch; Wi-Fi still works if they refuse).
    var askedBluetooth by rememberSaveable { mutableStateOf(false) }
    val bluetoothLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { }
    val askBluetooth: () -> Unit = {
        if (!askedBluetooth) {
            askedBluetooth = true
            val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            if (adapter != null && !adapter.isEnabled) {
                runCatching { bluetoothLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
            }
        }
    }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { askBluetooth() }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 && !SettingsStore.permissionAsked(context)) {
            SettingsStore.setPermissionAsked(context)
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            askBluetooth()
        }
    }
    // Notification tap -> open that chat.
    LaunchedEffect(openChat) {
        openChat?.let {
            if (it.startsWith("g:")) nav.navigate("group/${it.removePrefix("g:")}") { launchSingleTop = true }
            else nav.navigate("chat/$it") { launchSingleTop = true }
            IntentRouter.chat.value = null
        }
    }

    NavHost(navController = nav, startDestination = "main") {
        composable("main") {
            MainScreen(
                profile = profile,
                onEditProfile = { nav.navigate("editProfile") },
                onDiagnostics = { nav.navigate("diagnostics") },
                onCredits = { nav.navigate("credits") },
                onNotifications = { nav.navigate("notifications") },
                onPrivacy = { nav.navigate("privacy") },
                onTranslation = { nav.navigate("translation") },
                onAppearance = { nav.navigate("appearance") },
                onHotspot = { nav.navigate("hotspot") },
                onOpenGroup = { id -> nav.navigate("group/$id") },
                onCreateGroup = { nav.navigate("createGroup") },
                onOpenChat = { id -> nav.navigate("chat/$id") }
            )
        }
        composable("editProfile") {
            ProfileScreen(
                initial = profile,
                isSetup = false,
                onSave = { name, age, showAge, showPic, pic, remove ->
                    vm.saveProfile(name, age, showAge, showPic, pic, remove) { nav.popBackStack() }
                },
                onBack = { nav.popBackStack() }
            )
        }
        composable("diagnostics") {
            WirelessDiagnosticsScreen(profileName = profile.name, onBack = { nav.popBackStack() })
        }
        composable("credits") { CreditsScreen(onBack = { nav.popBackStack() }) }
        composable("notifications") { NotificationSettingsScreen(onBack = { nav.popBackStack() }) }
        composable("privacy") { PrivacyScreen(onBack = { nav.popBackStack() }) }
        composable("translation") { TranslationSettingsScreen(onBack = { nav.popBackStack() }) }
        composable("appearance") { AppearanceScreen(onBack = { nav.popBackStack() }) }
        composable("hotspot") { HotspotScreen(onBack = { nav.popBackStack() }) }
        composable("game") { GameScreen(onClose = { nav.popBackStack() }) }
        composable("createGroup") {
            CreateGroupScreen(
                onBack = { nav.popBackStack() },
                onCreated = { id -> nav.navigate("group/$id") { popUpTo("createGroup") { inclusive = true } } }
            )
        }
        composable(
            "group/{groupId}",
            arguments = listOf(navArgument("groupId") { type = NavType.StringType })
        ) { entry ->
            val gid = entry.arguments?.getString("groupId") ?: ""
            GroupScreen(groupId = gid, onBack = { nav.popBackStack() }, onInfo = { nav.navigate("groupInfo/$gid") })
        }
        composable(
            "groupInfo/{groupId}",
            arguments = listOf(navArgument("groupId") { type = NavType.StringType })
        ) { entry ->
            GroupInfoScreen(
                groupId = entry.arguments?.getString("groupId") ?: "",
                onBack = { nav.popBackStack() },
                onLeftOrDeleted = { nav.popBackStack("main", false) }
            )
        }
        composable(
            "chat/{peerId}",
            arguments = listOf(navArgument("peerId") { type = NavType.StringType })
        ) { entry ->
            ChatScreen(peerId = entry.arguments?.getString("peerId") ?: "", onBack = { nav.popBackStack() })
        }
    }
}
