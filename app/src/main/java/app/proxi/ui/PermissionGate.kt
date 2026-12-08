package app.proxi.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.proxi.R
import app.proxi.wireless.DiagnosticsPermissions

private fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

/** Mandatory permission screen: shown on first launch and whenever a permission is missing. */
@Composable
fun PermissionGate(onGranted: () -> Unit) {
    val context = LocalContext.current
    var blocked by remember { mutableStateOf(false) }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (DiagnosticsPermissions.allGranted(context)) {
            onGranted()
        } else {
            val activity = context.findActivity()
            blocked = activity != null && DiagnosticsPermissions.required().any {
                !activity.shouldShowRequestPermissionRationale(it) &&
                    androidx.core.content.ContextCompat.checkSelfPermission(context, it) !=
                    android.content.pm.PackageManager.PERMISSION_GRANTED
            }
        }
    }

    LaunchedEffect(Unit) { launcher.launch(DiagnosticsPermissions.required()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (DiagnosticsPermissions.allGranted(context)) onGranted()
    }

    Column(
        Modifier.fillMaxSize().systemBarsPadding().padding(28.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Image(painterResource(R.drawable.proxi_logo_white),
        colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(androidx.compose.material3.MaterialTheme.colorScheme.onBackground), contentDescription = null, modifier = Modifier.size(110.dp))
        Text("Permissions required", style = MaterialTheme.typography.headlineSmall)
        Text(
            "PROXI finds and talks to people nearby using Bluetooth and Wi-Fi, so it cannot work without these permissions. " +
                "They are only used to reach nearby phones. PROXI never reads your contacts, messages or location.",
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Button(
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                if (blocked) {
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                    )
                } else {
                    launcher.launch(DiagnosticsPermissions.required())
                }
            }
        ) { Text(if (blocked) "Open app settings" else "Grant permissions") }
        if (blocked) {
            Text(
                "Android will not ask again. Open app settings, choose Permissions, and allow everything listed (Nearby devices / Location), then come back.",
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
