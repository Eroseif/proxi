package app.proxi.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import app.proxi.R
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.proxi.data.ProfileEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun ProfileScreen(
    initial: ProfileEntity?,
    isSetup: Boolean,
    onSave: (name: String, age: Int?, showAge: Boolean, showPicture: Boolean, newPicture: Uri?, removePicture: Boolean) -> Unit,
    onBack: (() -> Unit)?
) {
    val context = LocalContext.current
    var name by rememberSaveable { mutableStateOf(initial?.name ?: "") }
    var ageText by rememberSaveable { mutableStateOf(initial?.age?.toString() ?: "") }
    var showAge by rememberSaveable { mutableStateOf(initial?.showAge ?: false) }
    var showPic by rememberSaveable { mutableStateOf(initial?.showPicture ?: false) }
    var newPic by rememberSaveable { mutableStateOf<Uri?>(null) }
    var removePic by rememberSaveable { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            newPic = uri
            removePic = false
        }
    }

    val savedBitmap by rememberProfileBitmap(if (removePic) null else initial?.picturePath)
    val pickedBitmap by produceState<Bitmap?>(null, newPic) {
        val uri = newPic
        value = if (uri == null) null else withContext(Dispatchers.IO) {
            runCatching { ImageUtil.decode(context, uri, 512) }.getOrNull()
        }
    }
    val shownBitmap = if (newPic != null) pickedBitmap else savedBitmap
    val hasPicture = newPic != null || (!removePic && initial?.picturePath != null)

    val age = ageText.toIntOrNull()
    val ageValid = ageText.isBlank() || (age != null && age in 1..120)
    val canSave = name.trim().isNotEmpty() && ageValid

    Column(
        Modifier
            .fillMaxSize()
            .systemBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
            }
            Text(
                if (isSetup) "Create your profile" else "Edit profile",
                style = MaterialTheme.typography.headlineSmall
            )
        }
        if (isSetup) {
            Image(
                painterResource(R.drawable.proxi_logo_white),
        colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(androidx.compose.material3.MaterialTheme.colorScheme.onBackground),
                contentDescription = "PROXI logo",
                modifier = Modifier.size(96.dp).align(Alignment.CenterHorizontally)
            )
            Text(
                "No phone number, email or registration needed. Your profile stays on this phone and is only shared with people nearby according to the settings below.",
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Avatar(shownBitmap, name, 88.dp)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }) { Text(if (hasPicture) "Change picture" else "Add picture (optional)") }
                if (hasPicture) {
                    OutlinedButton(onClick = {
                        newPic = null
                        removePic = true
                    }) { Text("Remove picture") }
                }
            }
        }

        OutlinedTextField(
            value = name,
            onValueChange = { if (it.length <= 30) name = it },
            label = { Text("Name (required)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = ageText,
            onValueChange = { if (it.length <= 3 && it.all(Char::isDigit)) ageText = it },
            label = { Text("Age (optional)") },
            singleLine = true,
            isError = !ageValid,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth()
        )

        Text("Privacy", style = MaterialTheme.typography.titleMedium)
        SwitchRow("Show my age to nearby people", showAge) { showAge = it }
        SwitchRow("Show my profile picture to nearby people", showPic) { showPic = it }

        Button(
            onClick = { onSave(name, age, showAge, showPic, newPic, removePic) },
            enabled = canSave,
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (isSetup) "Continue" else "Save") }
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
