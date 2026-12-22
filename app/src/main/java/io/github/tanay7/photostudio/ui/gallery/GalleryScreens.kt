package io.github.tanay7.photostudio.ui.gallery

import android.Manifest
import android.app.PendingIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.tanay7.photostudio.core.MediaItem
import io.github.tanay7.photostudio.core.Thumbnail
import io.github.tanay7.photostudio.ui.LocalActions
import io.github.tanay7.photostudio.ui.Nav
import io.github.tanay7.photostudio.ui.Screen
import io.github.tanay7.photostudio.ui.SettingsDialog
import io.github.tanay7.photostudio.ui.ViewerSource
import io.github.tanay7.photostudio.ui.theme.AppIcons
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.max

private enum class HomeTab(val label: String, val icon: ImageVector) {
    Pictures("Pictures", AppIcons.Pictures), Albums("Albums", AppIcons.Albums), Favorites("Favorites", AppIcons.Favorite)
}

/** Pictures, Albums and Favorites, with a bottom bar on phones and a rail on tablets, foldables and desktop windows. */
@Composable
fun HomeScreen(vm: GalleryViewModel, nav: Nav) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val wide = LocalConfiguration.current.screenWidthDp >= 600
    val content: @Composable (Modifier) -> Unit = { m ->
        Box(m) {
            when (HomeTab.entries[tab]) {
                HomeTab.Pictures -> PicturesPane(vm, nav)
                HomeTab.Albums -> AlbumsPane(vm, nav)
                HomeTab.Favorites -> FavoritesPane(vm, nav)
            }
        }
    }
    if (wide) {
        Row(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
            NavigationRail(Modifier.padding(top = 8.dp), header = {
                Icon(AppIcons.Image, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(vertical = 16.dp).size(28.dp))
            }) {
                Spacer(Modifier.weight(1f))
                HomeTab.entries.forEachIndexed { i, t ->
                    NavigationRailItem(selected = tab == i, onClick = { tab = i }, icon = { Icon(t.icon, null) }, label = { Text(t.label) })
                }
                Spacer(Modifier.weight(1f))
            }
            content(Modifier.weight(1f).fillMaxSize().navigationBarsPadding())
        }
    } else {
        Scaffold(
            bottomBar = {
                NavigationBar {
                    HomeTab.entries.forEachIndexed { i, t ->
                        NavigationBarItem(selected = tab == i, onClick = { tab = i }, icon = { Icon(t.icon, null) }, label = { Text(t.label) })
                    }
                }
            },
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
        ) { pad -> content(Modifier.padding(pad).fillMaxSize()) }
    }
}

@Composable
private fun PicturesPane(vm: GalleryViewModel, nav: Nav) {
    val items by vm.items.collectAsStateWithLifecycle()
    PhotoGridPane(vm, nav, "Pictures", items, ViewerSource.All, home = true)
}

@Composable
private fun FavoritesPane(vm: GalleryViewModel, nav: Nav) {
    val all by vm.items.collectAsStateWithLifecycle()
    val items = remember(all) { all.filter { it.favorite } }
    PhotoGridPane(vm, nav, "Favorites", items, ViewerSource.Favorites, emptyText = "Tap the heart on a picture to add it here.")
}

@Composable
fun AlbumScreen(vm: GalleryViewModel, nav: Nav, screen: Screen.Album) {
    val all by vm.items.collectAsStateWithLifecycle()
    val items = remember(all, screen.id) { all.filter { it.bucketId == screen.id } }
    PhotoGridPane(vm, nav, screen.name, items, ViewerSource.Album(screen.id), back = true)
}

/** A titled grid of pictures by date, with selection (long press), sharing, favorites and the recycle bin. */
@Composable
private fun PhotoGridPane(
    vm: GalleryViewModel,
    nav: Nav,
    title: String,
    items: List<MediaItem>,
    source: ViewerSource,
    home: Boolean = false,
    back: Boolean = false,
    emptyText: String = "No pictures yet.",
) {
    val access by vm.access.collectAsStateWithLifecycle()
    val loaded by vm.loaded.collectAsStateWithLifecycle()
    val columns by vm.settings.columns.collectAsStateWithLifecycle()
    var selected by remember { mutableStateOf(setOf<Long>()) }
    val actions = LocalActions.current
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    var menu by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    val pickToEdit = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let { nav.push(Screen.Editor(it)) } }
    val openFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { nav.push(Screen.Viewer(ViewerSource.Single(it), 0)) } }
    // Only pictures that are still there: one can be deleted elsewhere while it is selected.
    val chosen = remember(items, selected) { if (selected.isEmpty()) emptyList() else items.filter { it.id in selected } }
    val selecting = chosen.isNotEmpty()
    /** Asks Android for [request] of the selected pictures, and deselects those it was done for. */
    fun change(request: (List<MediaItem>) -> PendingIntent) {
        val part = vm.batch(chosen)
        actions.requestConsent(request(part)) { ok -> if (ok) selected = selected - part.map { it.id }.toSet() }
    }
    androidx.activity.compose.BackHandler(enabled = selecting) { selected = emptySet() }

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            if (selecting) {
                TopAppBar(
                    title = { Text("${chosen.size} selected") },
                    navigationIcon = { IconButton({ selected = emptySet() }) { Icon(AppIcons.Close, "Cancel selection") } },
                    actions = {
                        IconButton({ selected = if (chosen.size == items.size) emptySet() else items.map { it.id }.toSet() }) { Icon(AppIcons.SelectAll, "Select all") }
                        IconButton({ actions.share(chosen.map { it.uri }, "image/*") }) { Icon(AppIcons.Share, "Share") }
                        IconButton({
                            val fav = !chosen.all { it.favorite }
                            change { vm.favoriteRequest(it, fav) }
                        }) { Icon(if (chosen.all { it.favorite }) AppIcons.FavoriteFilled else AppIcons.Favorite, "Favorite") }
                        IconButton({ change { vm.trashRequest(it) } }) { Icon(AppIcons.Delete, "Move to recycle bin") }
                    },
                )
            } else {
                LargeTopAppBar(
                    title = {
                        Column {
                            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (scroll.state.collapsedFraction < 0.5f && items.isNotEmpty()) {
                                Text("${items.size} picture${if (items.size == 1) "" else "s"}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    },
                    navigationIcon = { if (back) IconButton({ nav.pop() }) { Icon(AppIcons.Back, "Back") } },
                    actions = {
                        IconButton({ pickToEdit.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { Icon(AppIcons.AddPhoto, "Edit a photo") }
                        if (home) {
                            IconButton({ menu = true }) { Icon(AppIcons.MoreVert, "More") }
                            DropdownMenu(menu, { menu = false }) {
                                DropdownMenuItem({ Text("Open file") }, leadingIcon = { Icon(AppIcons.FolderOpen, null) }, onClick = { menu = false; openFile.launch(arrayOf("image/*")) })
                                DropdownMenuItem({ Text("Recycle bin") }, leadingIcon = { Icon(AppIcons.Delete, null) }, onClick = { menu = false; nav.push(Screen.RecycleBin) })
                                DropdownMenuItem({ Text("Bigger pictures") }, leadingIcon = { Icon(AppIcons.ZoomIn, null) }, onClick = { menu = false; vm.settings.setColumns(columns - 1) })
                                DropdownMenuItem({ Text("Smaller pictures") }, leadingIcon = { Icon(AppIcons.GridView, null) }, onClick = { menu = false; vm.settings.setColumns(columns + 1) })
                                DropdownMenuItem({ Text("Settings") }, leadingIcon = { Icon(AppIcons.Settings, null) }, onClick = { menu = false; settings = true })
                            }
                        }
                    },
                    scrollBehavior = scroll,
                )
            }
        },
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().then(if (back) Modifier.navigationBarsPadding() else Modifier)) {
            if (home && access == Access.Partial) PartialAccessCard(vm)
            when {
                access == Access.None && home -> NoAccess(vm, onPick = { pickToEdit.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, onOpen = { openFile.launch(arrayOf("image/*")) })
                loaded && items.isEmpty() -> EmptyState(AppIcons.Image, emptyText)
                else -> PhotoGrid(
                    items = items, columns = columns, selected = selected,
                    onColumns = { vm.settings.setColumns(it) },
                    onOpen = { i -> if (selecting) selected = selected.toggle(items[i].id) else nav.push(Screen.Viewer(source, i)) },
                    onLongPress = { i -> selected = selected.toggle(items[i].id) },
                )
            }
        }
    }
    if (settings) SettingsDialog(vm) { settings = false }
}

private fun Set<Long>.toggle(id: Long) = if (id in this) this - id else this + id

private sealed interface GridRow
private class Header(val label: String) : GridRow
private class Cell(val index: Int, val item: MediaItem) : GridRow

/** The day (or, zoomed out, the month) a picture belongs to, Samsung-style. */
private fun dateLabel(date: LocalDate, today: LocalDate, byMonth: Boolean): String {
    if (byMonth) return date.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault()))
    val days = ChronoUnit.DAYS.between(date, today)
    return when {
        days == 0L -> "Today"
        days == 1L -> "Yesterday"
        date.year == today.year -> date.format(DateTimeFormatter.ofPattern("EEE, d MMM", Locale.getDefault()))
        else -> date.format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault()))
    }
}

/** Pictures in date groups; pinch to show more or fewer per row. */
@Composable
fun PhotoGrid(
    items: List<MediaItem>,
    columns: Int,
    selected: Set<Long>,
    onColumns: (Int) -> Unit,
    onOpen: (Int) -> Unit,
    onLongPress: (Int) -> Unit,
    showHeaders: Boolean = true,
    badge: ((MediaItem) -> String?)? = null,
) {
    val byMonth = columns >= 6
    val rows = remember(items, byMonth, showHeaders) {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val out = ArrayList<GridRow>(items.size + 64)
        var day: LocalDate? = null
        var last: String? = null
        items.forEachIndexed { i, it ->
            if (showHeaders) {
                // Written out once a day, not once a picture: with thousands of them that is most of the work.
                val date = Instant.ofEpochMilli(it.date).atZone(zone).toLocalDate()
                if (date != day) {
                    day = date
                    val label = dateLabel(date, today, byMonth)
                    if (label != last) { out += Header(label); last = label }
                }
            }
            out += Cell(i, it)
        }
        out
    }
    val currentColumns by androidx.compose.runtime.rememberUpdatedState(columns)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // The user's choice is for a phone; wider windows get more, so pictures stay about the same size.
        val cols = (columns * kotlin.math.sqrt(maxWidth.value / 411f)).toInt().coerceIn(2, 14)
        val cellPx = with(LocalDensity.current) { (maxWidth / cols).toPx() }.toInt()
        LazyVerticalGrid(
            columns = GridCells.Fixed(cols),
            modifier = Modifier.fillMaxSize().pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var zoom = 1f
                    do {
                        val ev = awaitPointerEvent(PointerEventPass.Initial)
                        if (ev.changes.count { it.pressed } >= 2) {
                            zoom *= ev.calculateZoom()
                            ev.changes.forEach { it.consume() }
                            if (zoom > 1.35f) { onColumns(currentColumns - 1); zoom = 1f } else if (zoom < 0.74f) { onColumns(currentColumns + 1); zoom = 1f }
                        }
                    } while (ev.changes.any { it.pressed })
                }
            },
            contentPadding = PaddingValues(bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            items(rows.size, key = { i -> when (val r = rows[i]) { is Header -> "h${r.label}$i"; is Cell -> r.item.id } }, span = { i ->
                GridItemSpan(if (rows[i] is Header) maxLineSpan else 1)
            }) { i ->
                when (val r = rows[i]) {
                    is Header -> Text(r.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(start = 16.dp, top = 18.dp, bottom = 8.dp))
                    is Cell -> GridCell(r.item, cellPx, r.item.id in selected, selected.isNotEmpty(), badge?.invoke(r.item),
                        onClick = { onOpen(r.index) }, onLongClick = { onLongPress(r.index) })
                }
            }
        }
    }
}

@Composable
private fun GridCell(item: MediaItem, sizePx: Int, isSelected: Boolean, selecting: Boolean, badge: String?, onClick: () -> Unit, onLongClick: () -> Unit) {
    Box(Modifier.aspectRatio(1f).combinedClickable(onClick = onClick, onLongClick = onLongClick)) {
        Thumbnail(item, sizePx, Modifier.fillMaxSize().then(if (isSelected) Modifier.padding(10.dp).clip(RoundedCornerShape(10.dp)) else Modifier))
        if (selecting) {
            Icon(
                if (isSelected) AppIcons.CheckCircle else AppIcons.Unchecked, null,
                tint = if (isSelected) MaterialTheme.colorScheme.primary else Color.White,
                modifier = Modifier.align(Alignment.TopStart).padding(6.dp).size(22.dp).clip(CircleShape).background(if (isSelected) Color.White else Color(0x33000000)),
            )
        }
        if (item.favorite && !selecting) Icon(AppIcons.FavoriteFilled, null, tint = Color.White, modifier = Modifier.align(Alignment.BottomStart).padding(5.dp).size(16.dp))
        val kind = badge ?: when {
            item.mime.contains("gif") -> "GIF"
            item.mime.contains("dng") || item.mime.contains("raw") -> "RAW"
            else -> null
        }
        if (kind != null) Text(kind, color = Color.White, style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp).clip(RoundedCornerShape(6.dp)).background(Color(0x99000000)).padding(horizontal = 5.dp, vertical = 1.dp))
    }
}

@Composable
private fun AlbumsPane(vm: GalleryViewModel, nav: Nav) {
    val albums by vm.albums.collectAsStateWithLifecycle()
    val items by vm.items.collectAsStateWithLifecycle()
    val access by vm.access.collectAsStateWithLifecycle()
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val favorites = remember(items) { items.filter { it.favorite } }
    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = { LargeTopAppBar(title = { Text("Albums") }, scrollBehavior = scroll) },
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { pad ->
        if (access == Access.None) { Box(Modifier.padding(pad)) { EmptyState(AppIcons.Albums, "Allow access to your photos on the Pictures tab to see your albums.") }; return@Scaffold }
        Box(Modifier.padding(pad).fillMaxSize()) {
            val px = with(LocalDensity.current) { 220.dp.roundToPx() }
            LazyVerticalGrid(
                columns = GridCells.Adaptive(150.dp),
                contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                if (favorites.isNotEmpty()) item {
                    AlbumCard("Favorites", favorites.size, favorites.first(), px, AppIcons.FavoriteFilled) {
                        nav.push(Screen.Viewer(ViewerSource.Favorites, 0))
                    }
                }
                items(albums, key = { it.id }) { a ->
                    AlbumCard(a.name, a.count, a.cover, px) { nav.push(Screen.Album(a.id, a.name)) }
                }
                item { AlbumCard("Recycle bin", null, null, px, AppIcons.Delete) { nav.push(Screen.RecycleBin) } }
            }
        }
    }
}

@Composable
private fun AlbumCard(name: String, count: Int?, cover: MediaItem?, px: Int, icon: ImageVector? = null, onClick: () -> Unit) {
    Column(Modifier.clip(RoundedCornerShape(18.dp)).clickable(onClick = onClick)) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
            if (cover != null) Thumbnail(cover, px, Modifier.fillMaxSize())
            if (icon != null) {
                Icon(icon, null, tint = if (cover != null) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(if (cover != null) Alignment.TopEnd else Alignment.Center).padding(10.dp).size(if (cover != null) 20.dp else 40.dp))
            }
        }
        Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 4.dp, top = 8.dp))
        if (count != null) Text("$count", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp))
    }
}

/** Pictures moved to the recycle bin: Android keeps them 30 days, then deletes them. */
@Composable
fun RecycleBinScreen(vm: GalleryViewModel, nav: Nav) {
    val trash by vm.trash.collectAsStateWithLifecycle()
    val actions = LocalActions.current
    var selected by remember { mutableStateOf(setOf<Long>()) }
    LaunchedEffect(Unit) { vm.loadTrash() }
    androidx.activity.compose.BackHandler(enabled = selected.isNotEmpty()) { selected = emptySet() }
    // With nothing selected the buttons are for all of it; a selection whose pictures are gone is not that.
    val chosen = if (selected.isEmpty()) trash else trash.filter { it.id in selected }
    fun change(request: (List<MediaItem>) -> PendingIntent) {
        if (chosen.isEmpty()) { selected = emptySet(); vm.loadTrash(); return }
        actions.requestConsent(request(vm.batch(chosen))) { ok -> if (ok) selected = emptySet(); vm.loadTrash() }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (selected.isEmpty()) "Recycle bin" else "${selected.size} selected") },
                navigationIcon = { IconButton({ if (selected.isNotEmpty()) selected = emptySet() else nav.pop() }) { Icon(if (selected.isNotEmpty()) AppIcons.Close else AppIcons.Back, "Back") } },
                actions = {
                    if (trash.isNotEmpty()) {
                        TextButton({ change { vm.trashRequest(it, trash = false) } }) {
                            Text(if (selected.isEmpty()) "Restore all" else "Restore")
                        }
                        TextButton({ change { vm.deleteRequest(it) } }) {
                            Text(if (selected.isEmpty()) "Empty" else "Delete", color = MaterialTheme.colorScheme.error)
                        }
                    }
                },
            )
        },
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { pad ->
        Column(Modifier.padding(pad).navigationBarsPadding()) {
            Text("Pictures are deleted for good 30 days after they're moved here.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            if (trash.isEmpty()) EmptyState(AppIcons.Delete, "The recycle bin is empty.")
            else PhotoGrid(
                trash, 4, selected, onColumns = {}, showHeaders = false,
                onOpen = { i -> selected = selected.toggle(trash[i].id) },
                onLongPress = { i -> selected = selected.toggle(trash[i].id) },
                badge = { item -> item.expires.takeIf { it > 0 }?.let { "${max(0, ChronoUnit.DAYS.between(Instant.now(), Instant.ofEpochMilli(it)))} d" } },
            )
        }
    }
}

@Composable
fun EmptyState(icon: ImageVector, text: String, content: @Composable () -> Unit = {}) {
    Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f), modifier = Modifier.size(64.dp))
        Spacer(Modifier.height(16.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        content()
    }
}

private val mediaPermissions = arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED, Manifest.permission.ACCESS_MEDIA_LOCATION)

@Composable
private fun NoAccess(vm: GalleryViewModel, onPick: () -> Unit, onOpen: () -> Unit) {
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { vm.refreshAccess() }
    EmptyState(AppIcons.Pictures, "Allow Photo Studio to see your photos to browse and edit them here. You can also edit one photo without giving access.") {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Button({ ask.launch(mediaPermissions) }) { Text("Allow access") }
            OutlinedButton(onPick) { Icon(AppIcons.AddPhoto, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Edit a photo") }
            TextButton(onOpen) { Text("Open a file") }
        }
    }
}

@Composable
private fun PartialAccessCard(vm: GalleryViewModel) {
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { vm.refreshAccess() }
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), colors = CardDefaults.cardColors(MaterialTheme.colorScheme.secondaryContainer)) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Photo Studio sees only the photos you picked.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            TextButton({ ask.launch(mediaPermissions) }) { Text("Change") }
        }
    }
}
