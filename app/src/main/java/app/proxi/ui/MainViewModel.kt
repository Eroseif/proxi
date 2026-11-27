package app.proxi.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.proxi.data.IdentityStore
import app.proxi.data.ProfileEntity
import app.proxi.data.ProxiDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

sealed interface ProfileState {
    data object Loading : ProfileState
    data object None : ProfileState
    data class Ready(val profile: ProfileEntity) : ProfileState
}

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val dao = ProxiDatabase.get(app).profileDao()

    val state: StateFlow<ProfileState> = dao.observe()
        .map { if (it == null) ProfileState.None else ProfileState.Ready(it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, ProfileState.Loading)

    init {
        viewModelScope.launch(Dispatchers.IO) { IdentityStore.installId(app) }
    }

    fun saveProfile(
        name: String,
        age: Int?,
        showAge: Boolean,
        showPicture: Boolean,
        newPicture: Uri?,
        removePicture: Boolean,
        onDone: () -> Unit
    ) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                val context = getApplication<Application>()
                val file = File(context.filesDir, "profile.jpg")
                var path = dao.get()?.picturePath
                if (removePicture) {
                    file.delete()
                    path = null
                }
                if (newPicture != null) {
                    runCatching { ImageUtil.saveScaledJpeg(context, newPicture, file) }
                        .onSuccess { path = file.absolutePath }
                }
                dao.upsert(
                    ProfileEntity(
                        name = name.trim(), age = age, showAge = showAge,
                        showPicture = showPicture, picturePath = path
                    )
                )
            }
            onDone()
        }
    }
}
