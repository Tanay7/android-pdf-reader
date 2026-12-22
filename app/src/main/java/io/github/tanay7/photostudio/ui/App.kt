package io.github.tanay7.photostudio.ui

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.tanay7.reader.BuildConfig
import io.github.tanay7.photostudio.core.Images
import io.github.tanay7.photostudio.core.MediaItem
import io.github.tanay7.photostudio.ui.editor.EditorScreen
import io.github.tanay7.photostudio.ui.gallery.AlbumScreen
import io.github.tanay7.photostudio.ui.gallery.GalleryViewModel
import io.github.tanay7.photostudio.ui.gallery.HomeScreen
import io.github.tanay7.photostudio.ui.gallery.RecycleBinScreen
import io.github.tanay7.photostudio.ui.theme.PhotoStudioTheme
import io.github.tanay7.photostudio.ui.theme.ThemeMode
import io.github.tanay7.photostudio.ui.viewer.ViewerScreen

/** The screens, as a back stack. */
sealed interface Screen {
    data object Home : Screen
    data class Album(val id: Long, val name: String) : Screen
    data object RecycleBin : Screen
    data class Viewer(val source: ViewerSource, val start: Int) : Screen
    data class Editor(val uri: Uri, val forResult: Boolean = false, val mime: String? = null) : Screen
}

/** Which pictures the viewer pages through. */
sealed interface ViewerSource {
    data object All : ViewerSource
    data object Favorites : ViewerSource
    data class Album(val id: Long) : ViewerSource
    /** One picture opened from another app or a file. */
    data class Single(val uri: Uri) : ViewerSource
}

class Nav(start: Screen = Screen.Home) {
    val stack = mutableStateListOf(start)
    val top: Screen get() = stack.last()
    fun push(s: Screen) { stack.add(s) }
    fun replaceAll(s: Screen) { stack.clear(); stack.add(s) }
    fun pop(): Boolean = if (stack.size > 1) { stack.removeAt(stack.lastIndex); true } else false
}

/** What the screens need from the activity: finishing, returning an edit, and Android's consent dialogs. */
class AppActions(
    val finish: () -> Unit,
    val returnResult: (Uri) -> Unit,
    /** Shows Android's own consent dialog for a MediaStore change; [onDone] gets whether the user agreed. */
    val requestConsent: (PendingIntent, (Boolean) -> Unit) -> Unit,
    val share: (List<Uri>, String) -> Unit,
)

val LocalActions = staticCompositionLocalOf<AppActions> { error("no actions") }

@Composable
fun PhotoStudioApp(nav: Nav, finish: () -> Unit, returnResult: (Uri) -> Unit) {
    val gallery: GalleryViewModel = viewModel()
    val theme by gallery.settings.theme.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var pending by remember { mutableStateOf<((Boolean) -> Unit)?>(null) }
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        pending?.invoke(r.resultCode == android.app.Activity.RESULT_OK)
        pending = null
        gallery.reload()
    }
    val actions = remember {
        AppActions(
            finish = finish,
            returnResult = returnResult,
            requestConsent = { pi, done -> pending = done; consent.launch(IntentSenderRequest.Builder(pi.intentSender).build()) },
            share = { uris, mime ->
                val send = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
                else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                send.type = mime
                send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                try {
                    context.startActivity(Intent.createChooser(send, null))
                } catch (_: RuntimeException) { // Android can't hand over thousands of addresses at once
                    Toast.makeText(context, "That's too many pictures to share at once", Toast.LENGTH_LONG).show()
                }
            },
        )
    }
    BackHandler(enabled = nav.stack.size > 1 && nav.top !is Screen.Editor) { nav.pop() }
    PhotoStudioTheme(theme) {
        CompositionLocalProvider(LocalActions provides actions) {
            AnimatedContent(nav.top, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "screen") { screen ->
                when (screen) {
                    Screen.Home -> HomeScreen(gallery, nav)
                    is Screen.Album -> AlbumScreen(gallery, nav, screen)
                    Screen.RecycleBin -> RecycleBinScreen(gallery, nav)
                    is Screen.Viewer -> ViewerScreen(gallery, nav, screen)
                    is Screen.Editor -> EditorScreen(screen, onClose = { if (!nav.pop()) finish() }, onSaved = { uri ->
                        if (screen.forResult) returnResult(uri)
                    })
                }
            }
        }
    }
}

/** The list of pictures a viewer source stands for. */
fun itemsFor(source: ViewerSource, all: List<MediaItem>): List<MediaItem> = when (source) {
    ViewerSource.All -> all
    ViewerSource.Favorites -> all.filter { it.favorite }
    is ViewerSource.Album -> all.filter { it.bucketId == source.id }
    is ViewerSource.Single -> emptyList()
}

@Composable
fun SettingsDialog(gallery: GalleryViewModel, onDismiss: () -> Unit) {
    val theme by gallery.settings.theme.collectAsStateWithLifecycle()
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onDismiss) { Text("Done") } },
        title = { Text("Settings") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Theme", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                ThemeMode.entries.forEach { m ->
                    Row(Modifier.fillMaxWidth().selectable(theme == m) { gallery.settings.setTheme(m) }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(theme == m, onClick = { gallery.settings.setTheme(m) })
                        Text(m.label)
                    }
                }
                Text("About", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.fillMaxWidth())
                Text(
                    "Photo Studio, part of Lean Reader ${BuildConfig.VERSION_NAME} — a gallery and photo editor by Tanay C.\n\n" +
                        "Opens: ${Images.readableFormats.joinToString(", ")}.\n\n" +
                        "Saves: JPEG, PNG, WebP" + (if (Images.heifEncoder) ", HEIF" else "") + (if (Images.avifEncoder) ", AVIF" else "") +
                        ". Edits never change the original unless you choose Replace original.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
    )
}
