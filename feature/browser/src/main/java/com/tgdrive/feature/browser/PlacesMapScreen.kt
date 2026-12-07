package com.tgdrive.feature.browser

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.designsystem.theme.TgTypography
import java.io.File
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sinh
import kotlin.math.tan

private const val TILE_SIZE_PX = 256.0

private fun lonToWorldX(lon: Double, zoom: Int): Double =
    ((lon + 180.0) / 360.0) * (TILE_SIZE_PX * 2.0.pow(zoom))

private fun latToWorldY(lat: Double, zoom: Int): Double {
    val clipped = lat.coerceIn(-85.05112878, 85.05112878)
    val rad = Math.toRadians(clipped)
    val mercN = ln(tan(rad) + 1.0 / cos(rad))
    return (1.0 - mercN / PI) / 2.0 * (TILE_SIZE_PX * 2.0.pow(zoom))
}

private fun worldXToLon(wx: Double, zoom: Int): Double =
    (wx / (TILE_SIZE_PX * 2.0.pow(zoom))) * 360.0 - 180.0

private fun worldYToLat(wy: Double, zoom: Int): Double {
    val n = PI - (2.0 * PI * wy) / (TILE_SIZE_PX * 2.0.pow(zoom))
    return Math.toDegrees(atan(sinh(n)))
}

/**
 * Pure Compose interactive slippy OpenStreetMap map with pan/zoom gestures,
 * density heatmap overlay, cluster pins, and a viewport-filtered photo strip.
 */
@Composable
internal fun PlacesSlippyMapView(
    places: List<PlaceCluster>,
    allGeotaggedMedia: List<FileCacheEntity>,
    scanningExif: Boolean,
    allowExternalMapTiles: Boolean,
    onSetAllowExternalMapTiles: (Boolean) -> Unit,
    onScanExif: () -> Unit,
    onSwitchToList: () -> Unit,
    onOpenMedia: (FileCacheEntity) -> Unit,
    onOpenPlace: (String) -> Unit,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val initialCenter = places.firstOrNull()?.let { it.lat to it.lng } ?: (48.8566 to 2.3522)

    var zoom by remember { mutableIntStateOf(if (places.isNotEmpty()) 5 else 3) }
    var centerLat by remember(initialCenter) { mutableDoubleStateOf(initialCenter.first) }
    var centerLng by remember(initialCenter) { mutableDoubleStateOf(initialCenter.second) }
    var mapSize by remember { mutableStateOf(IntSize(800, 600)) }
    var showHeatmap by remember { mutableStateOf(true) }
    var accumScale by remember { mutableStateOf(1f) }

    val worldCenterX = lonToWorldX(centerLng, zoom)
    val worldCenterY = latToWorldY(centerLat, zoom)
    val leftWorld = worldCenterX - mapSize.width / 2.0
    val topWorld = worldCenterY - mapSize.height / 2.0
    val rightWorld = worldCenterX + mapSize.width / 2.0
    val bottomWorld = worldCenterY + mapSize.height / 2.0

    val minVisibleLat = worldYToLat(bottomWorld, zoom)
    val maxVisibleLat = worldYToLat(topWorld, zoom)
    val minVisibleLng = worldXToLon(leftWorld, zoom)
    val maxVisibleLng = worldXToLon(rightWorld, zoom)

    val viewportPhotos = remember(allGeotaggedMedia, minVisibleLat, maxVisibleLat, minVisibleLng, maxVisibleLng) {
        allGeotaggedMedia.filter { item ->
            val lat = item.exifLat ?: return@filter false
            val lng = item.exifLng ?: return@filter false
            lat in minVisibleLat..maxVisibleLat && lng in minVisibleLng..maxVisibleLng
        }
    }

    val tileCount = 1 shl zoom
    val minTileX = floor(leftWorld / TILE_SIZE_PX).toInt()
    val maxTileX = floor(rightWorld / TILE_SIZE_PX).toInt()
    val minTileY = floor(topWorld / TILE_SIZE_PX).toInt().coerceIn(0, tileCount - 1)
    val maxTileY = floor(bottomWorld / TILE_SIZE_PX).toInt().coerceIn(0, tileCount - 1)

    Column(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds()
                .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                .onSizeChanged { mapSize = it }
                .pointerInput(zoom) {
                    detectTransformGestures { _, pan, zoomChange, _ ->
                        val nextWX = lonToWorldX(centerLng, zoom) - pan.x
                        val nextWY = latToWorldY(centerLat, zoom) - pan.y
                        centerLng = worldXToLon(nextWX, zoom).coerceIn(-180.0, 180.0)
                        centerLat = worldYToLat(nextWY, zoom).coerceIn(-82.0, 82.0)

                        accumScale *= zoomChange
                        if (accumScale >= 1.35f && zoom < 16) {
                            zoom += 1
                            accumScale = 1f
                        } else if (accumScale <= 0.72f && zoom > 2) {
                            zoom -= 1
                            accumScale = 1f
                        }
                    }
                },
        ) {
            val tileDp = with(density) { TILE_SIZE_PX.toFloat().toDp() }
            if (allowExternalMapTiles) {
                for (ty in minTileY..maxTileY) {
                    for (rawTx in minTileX..maxTileX) {
                        val tx = ((rawTx % tileCount) + tileCount) % tileCount
                        val px = (rawTx * TILE_SIZE_PX - leftWorld).roundToInt()
                        val py = (ty * TILE_SIZE_PX - topWorld).roundToInt()
                        key(zoom, rawTx, ty) {
                            val tileReq = remember(context, zoom, tx, ty) {
                                ImageRequest.Builder(context)
                                    .data("https://tile.openstreetmap.org/$zoom/$tx/$ty.png")
                                    .setHeader("User-Agent", "TelegramDrive-Android/2.0")
                                    .crossfade(false)
                                    .build()
                            }
                            AsyncImage(
                                model = tileReq,
                                contentDescription = null,
                                contentScale = ContentScale.FillBounds,
                                modifier = Modifier
                                    .offset { IntOffset(px, py) }
                                    .size(tileDp),
                            )
                        }
                    }
                }
            } else {
                val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val step = TILE_SIZE_PX.toFloat().coerceAtLeast(64f)
                    val offsetX = (-(leftWorld % step)).toFloat()
                    val offsetY = (-(topWorld % step)).toFloat()
                    var x = offsetX
                    while (x < size.width) {
                        drawLine(gridColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
                        x += step
                    }
                    var y = offsetY
                    while (y < size.height) {
                        drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                        y += step
                    }
                }
            }

            if (showHeatmap && places.isNotEmpty()) {
                val maxItems = (places.maxOfOrNull { it.items.size } ?: 1).coerceAtLeast(1)
                Canvas(modifier = Modifier.fillMaxSize()) {
                    for (cluster in places) {
                        val cx = (lonToWorldX(cluster.lng, zoom) - leftWorld).toFloat()
                        val cy = (latToWorldY(cluster.lat, zoom) - topWorld).toFloat()
                        val marginPx = 48.dp.toPx()
                        if (
                            cx < -marginPx ||
                            cx > size.width + marginPx ||
                            cy < -marginPx ||
                            cy > size.height + marginPx
                        ) {
                            continue
                        }
                        val ratio = (cluster.items.size.toFloat() / maxItems).coerceIn(0.2f, 1f)
                        val radius = (18.dp + (34f * ratio).dp).toPx()
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    Color(0xBBFF5722),
                                    Color(0x55FF9800),
                                    Color.Transparent,
                                ),
                                center = Offset(cx, cy),
                                radius = radius,
                            ),
                            radius = radius,
                            center = Offset(cx, cy),
                        )
                    }
                }
            }

            val pinHalfPx = with(density) { 19.dp.roundToPx() }
            val pinMarginPx = with(density) { 40.dp.roundToPx() }
            for (cluster in places) {
                val cx = (lonToWorldX(cluster.lng, zoom) - leftWorld).roundToInt()
                val cy = (latToWorldY(cluster.lat, zoom) - topWorld).roundToInt()
                if (
                    cx in -pinMarginPx..(mapSize.width + pinMarginPx) &&
                    cy in -pinMarginPx..(mapSize.height + pinMarginPx)
                ) {
                    key(cluster.id) {
                        val leadThumbPath = cluster.items.firstOrNull()?.thumbnailPath
                        val leadThumb = remember(leadThumbPath) {
                            leadThumbPath?.let(::File)?.takeIf { it.isFile && it.length() > 0L }
                        }
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surface,
                            shadowElevation = 4.dp,
                            modifier = Modifier
                                .offset { IntOffset(cx - pinHalfPx, cy - pinHalfPx) }
                                .clickable { onOpenPlace(cluster.id) },
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(4.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primaryContainer),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (leadThumb != null) {
                                        AsyncImage(
                                            model = leadThumb,
                                            contentDescription = cluster.title,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    } else {
                                        Icon(
                                            Icons.Filled.LocationOn,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = "${cluster.items.size}",
                                    style = TgTypography.Caption,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(end = 6.dp),
                                )
                            }
                        }
                    }
                }
            }

            // Map Top Overlay Bar
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                    shadowElevation = 2.dp,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.places_in_view_zoom, viewportPhotos.size, zoom),
                            style = TgTypography.Caption,
                            fontWeight = FontWeight.SemiBold,
                        )
                        TextButton(
                            onClick = { showHeatmap = !showHeatmap },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Text(
                                stringResource(
                                    if (showHeatmap) R.string.places_heatmap_on else R.string.places_heatmap_off,
                                ),
                            )
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                        shadowElevation = 2.dp,
                    ) {
                        IconButton(onClick = onScanExif, enabled = !scanningExif) {
                            Icon(
                                Icons.Filled.MyLocation,
                                contentDescription = stringResource(R.string.places_scan_exif_gps),
                            )
                        }
                    }
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                        shadowElevation = 2.dp,
                    ) {
                        IconButton(onClick = onSwitchToList) {
                            Icon(
                                Icons.AutoMirrored.Filled.List,
                                contentDescription = stringResource(R.string.places_list_view),
                            )
                        }
                    }
                }
            }

            if (!allowExternalMapTiles) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                    shadowElevation = 3.dp,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 12.dp, bottom = 12.dp, end = 76.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.places_map_offline_notice),
                            style = TgTypography.Caption,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = { onSetAllowExternalMapTiles(true) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text(stringResource(R.string.places_map_enable_tiles))
                        }
                    }
                }
            }

            // Zoom +/- Controls
            Column(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surface, shadowElevation = 3.dp) {
                    IconButton(onClick = { if (zoom < 16) zoom += 1 }) {
                        Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.places_zoom_in))
                    }
                }
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surface, shadowElevation = 3.dp) {
                    IconButton(onClick = { if (zoom > 2) zoom -= 1 }) {
                        Icon(Icons.Filled.Remove, contentDescription = stringResource(R.string.places_zoom_out))
                    }
                }
            }
        }

        // Live Viewport Sheet
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 2.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(vertical = 10.dp)) {
                Text(
                    text = if (viewportPhotos.isEmpty()) {
                        stringResource(R.string.photos_places_empty_title)
                    } else {
                        stringResource(R.string.places_in_this_area, viewportPhotos.size)
                    },
                    style = TgTypography.Display.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
                if (viewportPhotos.isNotEmpty()) {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(viewportPhotos.take(60), key = { "${it.chatId}_${it.messageId}" }) { photo ->
                            val tf = remember(photo.thumbnailPath) {
                                photo.thumbnailPath?.let(::File)?.takeIf { it.isFile && it.length() > 0L }
                            }
                            Box(
                                modifier = Modifier
                                    .height(78.dp)
                                    .aspectRatio(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                    .clickable { onOpenMedia(photo) },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (tf != null) {
                                    AsyncImage(
                                        model = tf,
                                        contentDescription = photo.fileName,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                } else {
                                    Icon(Icons.Filled.LocationOn, contentDescription = null)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
