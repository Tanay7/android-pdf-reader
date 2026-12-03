package io.github.tanay7.photostudio.ui.editor

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.tanay7.photostudio.core.Images
import io.github.tanay7.photostudio.core.SaveFormat
import io.github.tanay7.photostudio.engine.TextLayer
import io.github.tanay7.photostudio.ui.LocalActions
import io.github.tanay7.photostudio.ui.Screen
import io.github.tanay7.photostudio.ui.components.IconAction
import io.github.tanay7.photostudio.ui.components.ToolButton
import io.github.tanay7.photostudio.ui.theme.AppIcons
import io.github.tanay7.photostudio.ui.theme.EditorTheme
import kotlin.math.max
import kotlin.math.roundToInt

/** Lets tests open the editor on a picture of their own (no file, no decoder), and reach its view model. */
object EditorTestHooks {
    var preview: Bitmap? = null
    var lastViewModel: EditorViewModel? = null
}

/**
 * A view-model store that lives exactly as long as one editor session: closing the editor clears it, so its preview
 * buffers are freed at once and opening the same photo again starts from the original, not from discarded edits.
 */
@Composable
private fun rememberSessionOwner(): ViewModelStoreOwner {
    val owner = remember { object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() } }
    DisposableEffect(owner) { onDispose { owner.viewModelStore.clear() } }
    return owner
}

/**
 * The editor: the photo in the middle, the tool's controls under it and the tools at the bottom (on a phone held
 * upright), or the controls and tools in a side panel (on tablets, unfolded foldables, landscape phones and desktop
 * windows). Undo, redo, compare (hold), layers, history and Save are always on top.
 */
@Composable
fun EditorScreen(screen: Screen.Editor, onClose: () -> Unit, onSaved: (Uri) -> Unit) {
    val app = LocalContext.current.applicationContext as android.app.Application
    val vm: EditorViewModel = viewModel(viewModelStoreOwner = rememberSessionOwner(), key = "editor", factory = ViewModelProvider.AndroidViewModelFactory.getInstance(app))
    EditorTestHooks.lastViewModel = vm
    val cfg = LocalConfiguration.current
    val density = LocalDensity.current
    // About the screen's size: sharp on screen, and small enough that every slider move re-renders at once.
    val maxSide = with(density) { max(cfg.screenWidthDp, cfg.screenHeightDp).dp.toPx() }.roundToInt().coerceIn(1440, 2048)
    LaunchedEffect(screen.uri) { vm.open(screen.uri, screen.mime, maxSide, EditorTestHooks.preview) }
    val ui by vm.ui.collectAsStateWithLifecycle()
    val frame by vm.frame.collectAsStateWithLifecycle()
    val thumbs by vm.thumbs.collectAsStateWithLifecycle()
    val final by vm.finalPreview.collectAsStateWithLifecycle()
    var compare by remember { mutableStateOf(false) }
    var layersOpen by remember { mutableStateOf(false) }
    var historyOpen by remember { mutableStateOf(false) }
    var saveOpen by remember { mutableStateOf(false) }
    var exitAsk by remember { mutableStateOf(false) }
    var textEdit by remember { mutableStateOf<TextEdit?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val actions = LocalActions.current
    val context = LocalContext.current
    var pendingOptions by remember { mutableStateOf<SaveOptions?>(null) }
    val mime = remember { mutableStateOf("image/jpeg") }
    val contract = remember {
        object : ActivityResultContracts.CreateDocument("image/jpeg") {
            override fun createIntent(context: Context, input: String): Intent = super.createIntent(context, input).setType(mime.value)
        }
    }
    val saveAs = rememberLauncherForActivityResult(contract) { uri -> val o = pendingOptions; if (uri != null && o != null) vm.save(o, SaveTarget.To(uri)) }

    LaunchedEffect(ui.message) { ui.message?.let { snackbar.showSnackbar(it); vm.dismissMessage() } }
    BackHandler { if (ui.saving) Unit else if (ui.dirty) exitAsk = true else onClose() }

    fun doSave(o: SaveOptions, kind: SaveTargetKind) {
        saveOpen = false
        when (kind) {
            SaveTargetKind.Copy -> vm.save(o, SaveTarget.Copy) { uri -> if (uri != null && screen.forResult) onSaved(uri) }
            SaveTargetKind.Share -> vm.save(o, SaveTarget.Share) { uri -> if (uri != null) actions.share(listOf(uri), o.format.mime) }
            SaveTargetKind.SaveAs -> { pendingOptions = o; mime.value = o.format.mime; saveAs.launch("${Images.baseName(ui.name)}_edited.${o.format.ext}") }
            SaveTargetKind.Replace -> {
                if (screen.uri.authority == MediaStore.AUTHORITY) {
                    actions.requestConsent(MediaStore.createWriteRequest(context.contentResolver, listOf(screen.uri))) { ok -> if (ok) vm.save(o, SaveTarget.Replace) }
                } else vm.save(o, SaveTarget.Replace)
            }
        }
    }

    EditorTheme {
      CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                val boxW = maxWidth
                val boxH = maxHeight
                val side = boxW >= 600.dp && boxW > boxH * 1.05f
                val topBar = @Composable {
                    TopBar(ui, onClose = { if (ui.dirty) exitAsk = true else onClose() }, onUndo = vm::undo, onRedo = vm::redo, onCompare = { compare = it },
                        onLayers = { layersOpen = true }, onHistory = { historyOpen = true }, onSave = { saveOpen = true })
                }
                val canvas = @Composable { m: Modifier ->
                    Box(m) {
                        when {
                            ui.error != null -> Column(Modifier.align(Alignment.Center).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(AppIcons.BrokenImage, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.height(12.dp))
                                Text(ui.error ?: "", textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                TextButton(onClose) { Text("Close") }
                            }
                            ui.loading || frame == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                            else -> EditorCanvas(vm, ui, frame, final, compare, onEditText = { textEdit = TextEdit(it) }, modifier = Modifier.fillMaxSize())
                        }
                    }
                }
                val options = @Composable { m: Modifier ->
                    Column(m.verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) { ToolOptions(vm, ui, thumbs, frame?.histogram) { textEdit = it } }
                }
                if (side) {
                    Row(Modifier.fillMaxSize()) {
                        Column(Modifier.weight(1f).fillMaxHeight()) { topBar(); canvas(Modifier.weight(1f).fillMaxWidth()) }
                        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Column(Modifier.width(if (boxW >= 1000.dp) 420.dp else 360.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surface)) {
                            LazyVerticalGrid(GridCells.Adaptive(78.dp), Modifier.fillMaxWidth().heightIn(max = 220.dp), contentPadding = PaddingValues(8.dp)) {
                                items(Tool.entries) { t -> ToolButton(t.icon, t.label, t == ui.tool, { vm.selectTool(t) }) }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            options(Modifier.weight(1f).fillMaxWidth())
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        topBar()
                        canvas(Modifier.weight(1f).fillMaxWidth())
                        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
                            options(Modifier.fillMaxWidth().heightIn(max = boxH * 0.4f))
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            // Narrow enough that part of the next tool always shows: the row scrolls.
                            LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)) {
                                items(Tool.entries) { t -> ToolButton(t.icon, t.label, t == ui.tool, { vm.selectTool(t) }, Modifier.width(60.dp)) }
                            }
                        }
                    }
                }
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 140.dp))
            if (ui.saving) {
                Box(Modifier.fillMaxSize().background(Color(0x99000000)).pointerInput(Unit) { detectTapGestures { } }, contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(progress = { ui.progress })
                        Spacer(Modifier.height(12.dp))
                        Text("Saving… ${(ui.progress * 100).roundToInt()}%", color = Color.White)
                    }
                }
            }
        }
        if (layersOpen) LayersSheet(vm, ui) { layersOpen = false }
        if (historyOpen) HistorySheet(vm, ui) { historyOpen = false }
        if (saveOpen) {
            val sameType = SaveFormat.forMime(ui.mime) == vm.lastOptions().format
            SaveDialog(vm, ui, canReplace = sameType && !screen.forResult, onDismiss = { saveOpen = false }, onSave = ::doSave)
        }
        textEdit?.let { e ->
            TextEditorDialog(e, onDismiss = { textEdit = null }) { text, style ->
                val l = e.layer
                if (l == null) vm.addText(text, style) else vm.updateLayer(l.id, "Edit text") { (it as TextLayer).copy(text = text, style = style) }
                textEdit = null
            }
        }
        if (exitAsk) AlertDialog(
            onDismissRequest = { exitAsk = false },
            title = { Text("Discard changes?") },
            text = { Text("Your edits to this photo haven't been saved.") },
            confirmButton = { TextButton({ exitAsk = false; onClose() }) { Text("Discard", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton({ exitAsk = false; saveOpen = true }) { Text("Save") } },
        )
      }
    }
}

@Composable
private fun TopBar(
    ui: EditorUi,
    onClose: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onCompare: (Boolean) -> Unit,
    onLayers: () -> Unit,
    onHistory: () -> Unit,
    onSave: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconAction(AppIcons.Close, "Close", onClose)
        IconAction(AppIcons.Undo, "Undo", onUndo, enabled = ui.history.canUndo)
        IconAction(AppIcons.Redo, "Redo", onRedo, enabled = ui.history.canRedo)
        Spacer(Modifier.weight(1f))
        Box(
            Modifier.size(48.dp).pointerInput(Unit) { detectTapGestures(onPress = { onCompare(true); tryAwaitRelease(); onCompare(false) }) },
            contentAlignment = Alignment.Center,
        ) { Icon(AppIcons.Compare, "Hold to compare with the original", tint = MaterialTheme.colorScheme.onSurface) }
        IconButton(onLayers) {
            val n = ui.state.layers.size
            if (n > 0) BadgedBox(badge = { Badge { Text("$n") } }) { Icon(AppIcons.Layers, "Layers") } else Icon(AppIcons.Layers, "Layers")
        }
        IconAction(AppIcons.History, "History", onHistory)
        Button(onSave, enabled = !ui.loading && ui.error == null, contentPadding = PaddingValues(horizontal = 18.dp), modifier = Modifier.padding(start = 4.dp, end = 4.dp)) {
            Text("Save", maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun ToolOptions(vm: EditorViewModel, ui: EditorUi, thumbs: List<Pair<String, Bitmap>>, histogram: io.github.tanay7.photostudio.engine.Histogram?, onText: (TextEdit) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        when (ui.tool) {
            Tool.Crop -> CropPanel(vm, ui)
            Tool.Filters -> FiltersPanel(vm, ui, thumbs)
            Tool.Adjust -> AdjustPanel(vm, ui)
            Tool.Curves -> CurvesPanel(vm, ui, histogram)
            Tool.Color -> ColorPanel(vm, ui)
            Tool.Retouch -> RetouchPanel(vm, ui)
            Tool.Effects -> EffectsPanel(vm, ui)
            Tool.Text -> TextPanel(vm, ui, onText)
            Tool.Stickers -> StickersPanel(vm, ui)
            Tool.Draw -> DrawPanel(vm, ui)
            Tool.Resize -> ResizePanel(vm, ui)
        }
    }
}
