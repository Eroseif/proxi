package app.proxi.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.proxi.data.ProfileEntity
import app.proxi.wireless.WirelessDiagnosticsScreen

@Composable
fun ProxiApp(vm: MainViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        when (val s = state) {
            ProfileState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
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
    NavHost(navController = nav, startDestination = "main") {
        composable("main") {
            MainScreen(
                profile = profile,
                onEditProfile = { nav.navigate("editProfile") },
                onDiagnostics = { nav.navigate("diagnostics") }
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
    }
}
