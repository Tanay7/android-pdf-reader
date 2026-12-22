package io.github.tanay7.photostudio.ui.viewer

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.util.LruCache
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.tanay7.photostudio.core.Images
import io.github.tanay7.photostudio.core.MediaItem
import io.github.tanay7.photostudio.core.PhotoDetails
import io.github.tanay7.photostudio.ui.LocalActions
import io.github.tanay7.photostudio.ui.Nav
import io.github.tanay7.photostudio.ui.Screen
import io.github.tanay7.photostudio.ui.ViewerSource
import io.github.tanay7.photostudio.ui.gallery.GalleryViewModel
import io.github.tanay7.photostudio.ui.itemsFor
import io.github.tanay7.photostudio.ui.theme.AppIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import kotlin.math.max
import kotlin.math.min

/** Full-screen photos: swipe between them, pinch or double-tap to zoom, and Edit, Share, Favorite, Delete, Details. */
@Composable
fun ViewerScreen(vm: GalleryViewModel, nav: Nav, screen: Screen.Viewer) {
    val all by vm.items.collectAsStateWithLifecycle()
    val single = (screen.source as? ViewerSource.Single)?.uri
    val items = remember(all, screen.source) { itemsFor(screen.source, all) }
    val count = if (single != null) 1 else items.size
    LaunchedEffect(count) { if (count == 0 && single == null) nav.pop() }
    if (count == 0) return
    val pager = rememberPagerState(initialPage = screen.start.coerceIn(0, count - 1)) { count }
    var chrome by remember { mutableStateOf(true) }
    var zoomed by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val actions = LocalActions.current
    val cache = remember { LruCache<Uri, ImageBitmap>(4) }
    val wide = LocalConfiguration.current.screenWidthDp >= 840
    val page = pager.currentPage.coerceIn(0, count - 1)
    val item = items.getOrNull(page)
    val uri = single ?: item!!.uri
    LaunchedEffect(uri) { zoomed = false } // a zoomed photo that is deleted leaves another one, not zoomed, in its place
    var menu by remember { mutableStateOf(false) }

    Row(Modifier.fillMaxSize().background(Color.Black)) {
        Box(Modifier.weight(1f).fillMaxHeight()) {
            HorizontalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = !zoomed, beyondViewportPageCount = 1, key = { i -> items.getOrNull(i)?.id ?: i }) { i ->
                val u = single ?: items[i].uri
                ZoomableImage(u, cache, onTap = { chrome = !chrome }, onZoom = { zoomed = it })
            }
            Fade(chrome, Modifier.align(Alignment.TopCenter)) {
                Row(
                    Modifier.fillMaxWidth().background(Color(0x66000000)).statusBarsPadding().padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton({ if (!nav.pop()) actions.finish() }) { Icon(AppIcons.Back, "Back", tint = Color.White) }
                    Column(Modifier.weight(1f)) {
                        Text(item?.let { DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(it.date)) } ?: Images.displayName(context, uri),
                            color = Color.White, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (item != null) Text(DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(item.date)), color = Color(0xCCFFFFFF), style = MaterialTheme.typography.bodySmall)
                    }
                    IconButton({ info = !info }) { Icon(AppIcons.Info, "Details", tint = Color.White) }
                    Box {
                        IconButton({ menu = true }) { Icon(AppIcons.MoreVert, "More", tint = Color.White) }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem({ Text("Set as wallpaper or contact photo") }, leadingIcon = { Icon(AppIcons.Wallpaper, null) }, onClick = {
                                menu = false
                                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_ATTACH_DATA).setDataAndType(uri, item?.mime ?: "image/*")
                                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Set as"))
                            })
                            DropdownMenuItem({ Text("Open with") }, leadingIcon = { Icon(AppIcons.OpenInNew, null) }, onClick = {
                                menu = false
                                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW).setDataAndType(uri, item?.mime ?: "image/*")
                                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Open with"))
                            })
                        }
                    }
                }
            }
            Fade(chrome, Modifier.align(Alignment.BottomCenter)) {
                Row(
                    Modifier.fillMaxWidth().background(Color(0x66000000)).navigationBarsPadding().padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    if (item != null) {
                        BarButton(if (item.favorite) AppIcons.FavoriteFilled else AppIcons.Favorite, if (item.favorite) "Unfavorite" else "Favorite") {
                            actions.requestConsent(vm.favoriteRequest(listOf(item), !item.favorite)) {}
                        }
                    }
                    BarButton(AppIcons.Edit, "Edit") { nav.push(Screen.Editor(uri, mime = item?.mime)) }
                    BarButton(AppIcons.Share, "Share") { actions.share(listOf(uri), item?.mime ?: "image/*") }
                    if (item != null) BarButton(AppIcons.Delete, "Delete") { actions.requestConsent(vm.trashRequest(listOf(item))) {} }
                }
            }
        }
        if (info && wide) {
            Column(Modifier.width(340.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surface).windowInsetsPadding(WindowInsets.safeDrawing)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Details", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).padding(16.dp))
                    IconButton({ info = false }) { Icon(AppIcons.Close, "Close") }
                }
                DetailsContent(uri, item)
            }
        }
    }
    if (info && !wide) {
        ModalBottomSheet(onDismissRequest = { info = false }) {
            Text("Details", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 20.dp))
            DetailsContent(uri, item)
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun Fade(visible: Boolean, modifier: Modifier, content: @Composable () -> Unit) {
    AnimatedVisibility(visible, modifier, enter = fadeIn(), exit = fadeOut()) { content() }
}

@Composable
private fun BarButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    IconButton(onClick) { Icon(icon, label, tint = Color.White) }
}

@Composable
private fun DetailsContent(uri: Uri, item: MediaItem?) {
    val context = LocalContext.current
    val read by produceState<Result<PhotoDetails>?>(null, uri) { value = withContext(Dispatchers.IO) { runCatching { Images.details(context, uri, item) } } }
    val details = read?.getOrNull()
    if (read?.isFailure == true) { Text("The details of this picture couldn't be read.", modifier = Modifier.padding(20.dp)); return }
    if (details == null) { Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }; return }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (details.date > 0) DetailRow(AppIcons.Calendar, DateFormat.getDateTimeInstance(DateFormat.LONG, DateFormat.SHORT).format(Date(details.date)), null)
        DetailRow(AppIcons.Image, details.name, listOf(
            Images.formatBytes(details.bytes),
            if (details.width > 0) "${details.width} × ${details.height}" else null,
            if (details.width > 0) String.format(java.util.Locale.US, "%.1f MP", details.width * details.height / 1e6) else null,
            details.mime.substringAfter('/').uppercase(),
        ).filterNotNull().joinToString("  ·  "))
        if (details.camera != null || details.aperture != null) {
            DetailRow(AppIcons.Camera, details.camera ?: "Camera", listOfNotNull(details.aperture, details.shutter, details.iso, details.focal, details.flash).joinToString("  ·  ").ifBlank { null })
            details.lens?.let { DetailRow(AppIcons.Focus, it, null) }
        }
        details.latLong?.let { ll ->
            DetailRow(AppIcons.Location, String.format(java.util.Locale.US, "%.5f, %.5f", ll[0], ll[1]), "Open in maps") {
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:${ll[0]},${ll[1]}?q=${ll[0]},${ll[1]}")))
                } catch (_: ActivityNotFoundException) {
                    Toast.makeText(context, "No maps app is installed", Toast.LENGTH_SHORT).show()
                }
            }
        }
        HorizontalDivider()
        DetailRow(AppIcons.FolderOpen, details.path, null)
    }
}

@Composable
private fun DetailRow(icon: ImageVector, title: String, subtitle: String?, onClick: (() -> Unit)? = null) {
    Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp).size(22.dp))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) {
                if (onClick != null) androidx.compose.material3.TextButton(onClick, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text(subtitle) }
                else Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** A photo decoded at about screen size, which pinch, pan and double tap zoom (to 8×). */
@Composable
fun ZoomableImage(uri: Uri, cache: LruCache<Uri, ImageBitmap>, onTap: () -> Unit, onZoom: (Boolean) -> Unit) {
    val context = LocalContext.current
    val cfg = LocalConfiguration.current
    val density = LocalDensity.current
    val maxSide = with(density) { (max(cfg.screenWidthDp, cfg.screenHeightDp).dp.toPx() * 1.6f).toInt() }.coerceIn(1024, 4096)
    var broken by remember(uri) { mutableStateOf(false) }
    val image by produceState(cache.get(uri), uri) {
        if (value == null) value = withContext(Dispatchers.IO) {
            runCatching { Images.decode(context, uri, maxSide = maxSide).asImageBitmap() }.getOrNull()
        }?.also { cache.put(uri, it) }
        broken = value == null
    }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var lastTap by remember { mutableStateOf(0L) }
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val cw = constraints.maxWidth.toFloat(); val ch = constraints.maxHeight.toFloat()
        val img = image
        if (img == null) {
            if (broken) Icon(AppIcons.BrokenImage, "This picture can't be shown", tint = Color.White, modifier = Modifier.size(56.dp))
            else CircularProgressIndicator(color = Color.White)
            return@BoxWithConstraints
        }
        val aspect = img.width.toFloat() / img.height
        val fitW = min(cw, ch * aspect); val fitH = fitW / aspect
        fun clamp(o: Offset, s: Float) = Offset(
            o.x.coerceIn(-max(0f, (fitW * s - cw) / 2), max(0f, (fitW * s - cw) / 2)),
            o.y.coerceIn(-max(0f, (fitH * s - ch) / 2), max(0f, (fitH * s - ch) / 2)),
        )
        Image(
            img, null, contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize()
                .pointerInput(img) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val start = System.currentTimeMillis()
                        var moved = false
                        do {
                            val ev = awaitPointerEvent()
                            val pressed = ev.changes.count { it.pressed }
                            val middle = ev.calculateCentroid(useCurrent = true)
                            // There is no middle, only a position without numbers, once the last finger is up.
                            if ((pressed >= 2 || scale > 1.01f) && middle.isSpecified) {
                                val z = ev.calculateZoom()
                                val pan = ev.calculatePan()
                                val c = middle - Offset(cw / 2, ch / 2)
                                val ns = (scale * z).coerceIn(1f, 8f)
                                val k = ns / scale
                                offset = clamp(c * (1 - k) + offset * k + pan, ns)
                                scale = ns
                                onZoom(scale > 1.01f)
                                ev.changes.forEach { if (it.positionChanged()) it.consume() }
                                if (z != 1f || pan.getDistance() > 1f) moved = true
                            } else if (ev.changes.any { (it.position - down.position).getDistance() > viewConfiguration.touchSlop }) {
                                moved = true
                            }
                        } while (ev.changes.any { it.pressed })
                        if (!moved && System.currentTimeMillis() - start < 300) {
                            val now = System.currentTimeMillis()
                            if (now - lastTap < 300) {
                                if (scale > 1.01f) { scale = 1f; offset = Offset.Zero } else {
                                    val c = down.position - Offset(cw / 2, ch / 2)
                                    scale = 2.5f; offset = clamp(c * (1 - 2.5f), 2.5f)
                                }
                                onZoom(scale > 1.01f)
                                lastTap = 0L
                            } else {
                                lastTap = now
                                onTap()
                            }
                        }
                    }
                }
                .graphicsLayer(scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y),
        )
    }
}
