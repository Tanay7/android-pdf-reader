package io.github.tanay7.photostudio.ui.gallery

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.tanay7.photostudio.core.Album
import io.github.tanay7.photostudio.core.MediaItem
import io.github.tanay7.photostudio.core.MediaRepository
import io.github.tanay7.photostudio.ui.theme.ThemeMode
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch

/** How much of the photo library the app may read. */
enum class Access { None, Partial, Full }

/** The user's few settings, kept in SharedPreferences. */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    val theme = MutableStateFlow(ThemeMode.entries.getOrElse(prefs.getInt("theme", 0)) { ThemeMode.System })
    val columns = MutableStateFlow(prefs.getInt("columns", 4))

    fun setTheme(t: ThemeMode) { theme.value = t; prefs.edit().putInt("theme", t.ordinal).apply() }
    fun setColumns(c: Int) { columns.value = c.coerceIn(2, 8); prefs.edit().putInt("columns", columns.value).apply() }

    fun int(key: String, def: Int) = prefs.getInt(key, def)
    fun putInt(key: String, v: Int) = prefs.edit().putInt(key, v).apply()
    fun bool(key: String, def: Boolean) = prefs.getBoolean(key, def)
    fun putBool(key: String, v: Boolean) = prefs.edit().putBoolean(key, v).apply()

    companion object {
        @Volatile private var instance: Settings? = null
        fun of(context: Context) = instance ?: synchronized(this) { instance ?: Settings(context.applicationContext).also { instance = it } }
    }
}

class GalleryViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = MediaRepository(app)
    val settings = Settings.of(app)

    private val _items = MutableStateFlow<List<MediaItem>>(emptyList())
    val items: StateFlow<List<MediaItem>> = _items.asStateFlow()

    private val _albums = MutableStateFlow<List<Album>>(emptyList())
    val albums: StateFlow<List<Album>> = _albums.asStateFlow()

    private val _trash = MutableStateFlow<List<MediaItem>>(emptyList())
    val trash: StateFlow<List<MediaItem>> = _trash.asStateFlow()

    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    private val _access = MutableStateFlow(Access.None)
    val access: StateFlow<Access> = _access.asStateFlow()

    private var watching: Job? = null

    /** Tests show the gallery with pictures of their own. */
    var fake: List<MediaItem>? = null
        set(value) { field = value; if (value != null) { _items.value = value; _albums.value = MediaRepository.albums(value); _loaded.value = true; _access.value = Access.Full } }

    init { refreshAccess() }

    fun refreshAccess() {
        if (fake != null) return
        val ctx = getApplication<Application>()
        fun granted(p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
        _access.value = when {
            granted(Manifest.permission.READ_MEDIA_IMAGES) -> Access.Full
            granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) -> Access.Partial
            else -> Access.None
        }
        reload()
        if (_access.value != Access.None && watching == null) {
            watching = viewModelScope.launch { repo.changes().debounce(400).collect { reload() } }
        }
    }

    fun reload() {
        if (fake != null) return
        viewModelScope.launch {
            val list = if (_access.value == Access.None) emptyList() else repo.load()
            if (fake != null) return@launch
            _items.value = list
            _albums.value = MediaRepository.albums(list)
            _loaded.value = true
        }
    }

    fun loadTrash() {
        if (fake != null) return
        viewModelScope.launch { _trash.value = repo.load(trashed = true) }
    }

    fun trashRequest(items: List<MediaItem>, trash: Boolean = true) = repo.trashRequest(items.map { it.uri }, trash)
    fun deleteRequest(items: List<MediaItem>) = repo.deleteRequest(items.map { it.uri })
    fun favoriteRequest(items: List<MediaItem>, favorite: Boolean) = repo.favoriteRequest(items.map { it.uri }, favorite)
    fun writeRequest(items: List<android.net.Uri>) = repo.writeRequest(items)
}
