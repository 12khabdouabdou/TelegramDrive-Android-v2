package com.tgdrive.feature.browser

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Public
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
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.designsystem.theme.TgShapes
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
private const val MIN_MAP_ZOOM = 2f
private const val MAX_MAP_ZOOM = 16f
private const val CLUSTER_BUCKET_PX = 72.0

private data class MapPinGroup(
    val id: String,
    val places: List<PlaceCluster>,
    val avgLat: Double,
    val avgLng: Double,
    val totalItems: Int,
) {
    val lead: PlaceCluster get() = places.first()
}

private fun lonToWorldX(lon: Double, zoom: Double): Double =
    ((lon + 180.0) / 360.0) * (TILE_SIZE_PX * 2.0.pow(zoom))

private fun latToWorldY(lat: Double, zoom: Double): Double {
    val clipped = lat.coerceIn(-85.05112878, 85.05112878)
    val rad = Math.toRadians(clipped)
    val mercN = ln(tan(rad) + 1.0 / cos(rad))
    return (1.0 - mercN / PI) / 2.0 * (TILE_SIZE_PX * 2.0.pow(zoom))
}

private fun worldXToLon(wx: Double, zoom: Double): Double =
    (wx / (TILE_SIZE_PX * 2.0.pow(zoom))) * 360.0 - 180.0

private fun worldYToLat(wy: Double, zoom: Double): Double {
    val n = PI - (2.0 * PI * wy) / (TILE_SIZE_PX * 2.0.pow(zoom))
    return Math.toDegrees(atan(sinh(n)))
}

private fun clusterPlacesForZoom(places: List<PlaceCluster>, tileZoom: Int): List<MapPinGroup> {
    if (places.isEmpty()) return emptyList()
    if (tileZoom >= 14) {
        return places.map {
            MapPinGroup(
                id = it.id,
                places = listOf(it),
                avgLat = it.lat,
                avgLng = it.lng,
                totalItems = it.items.size,
            )
        }
    }
    val zoomD = tileZoom.toDouble()
    val buckets = LinkedHashMap<Pair<Int, Int>, MutableList<PlaceCluster>>()
    places.forEach { cluster ->
        val bx = floor(lonToWorldX(cluster.lng, zoomD) / CLUSTER_BUCKET_PX).toInt()
        val by = floor(latToWorldY(cluster.lat, zoomD) / CLUSTER_BUCKET_PX).toInt()
        buckets.getOrPut(bx to by) { ArrayList() }.add(cluster)
    }
    return buckets.entries.map { (cell, grouped) ->
        val avgLat = grouped.map { it.lat }.average()
        val avgLng = grouped.map { it.lng }.average()
        MapPinGroup(
            id = if (grouped.size == 1) grouped.first().id else "cell_${cell.first}_${cell.second}_$tileZoom",
            places = grouped,
            avgLat = avgLat,
            avgLng = avgLng,
            totalItems = grouped.sumOf { it.items.size },
        )
    }
}

/**
 * Pure Compose interactive slippy OpenStreetMap map with continuous pinch/double-tap zoom,
 * zoom-aware pin clustering, density heatmap overlay, 2-way tile toggle, and OSM attribution.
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

    var zoomFloat by remember { mutableFloatStateOf(if (places.isNotEmpty()) 5f else 3f) }
    var centerLat by remember(initialCenter) { mutableDoubleStateOf(initialCenter.first) }
    var centerLng by remember(initialCenter) { mutableDoubleStateOf(initialCenter.second) }
    var mapSize by remember { mutableStateOf(IntSize(800, 600)) }
    var showHeatmap by remember { mutableStateOf(true) }

    val zoomD = zoomFloat.toDouble()
    val tileZoom = zoomFloat.roundToInt().coerceIn(MIN_MAP_ZOOM.toInt(), MAX_MAP_ZOOM.toInt())
    val tileScaledPx = TILE_SIZE_PX * 2.0.pow(zoomD - tileZoom)

    val worldCenterX = lonToWorldX(centerLng, zoomD)
    val worldCenterY = latToWorldY(centerLat, zoomD)
    val leftWorld = worldCenterX - mapSize.width / 2.0
    val topWorld = worldCenterY - mapSize.height / 2.0
    val rightWorld = worldCenterX + mapSize.width / 2.0
    val bottomWorld = worldCenterY + mapSize.height / 2.0

    val minVisibleLat = worldYToLat(bottomWorld, zoomD)
    val maxVisibleLat = worldYToLat(topWorld, zoomD)
    val minVisibleLng = worldXToLon(leftWorld, zoomD)
    val maxVisibleLng = worldXToLon(rightWorld, zoomD)

    val viewportPhotos = remember(allGeotaggedMedia, minVisibleLat, maxVisibleLat, minVisibleLng, maxVisibleLng) {
        allGeotaggedMedia.filter { item ->
            val lat = item.exifLat ?: return@filter false
            val lng = item.exifLng ?: return@filter false
            lat in minVisibleLat..maxVisibleLat && lng in minVisibleLng..maxVisibleLng
        }
    }
    val pinGroups = remember(places, tileZoom) { clusterPlacesForZoom(places, tileZoom) }

    val tileCount = 1 shl tileZoom
    val minTileX = floor(leftWorld / tileScaledPx).toInt()
    val maxTileX = floor(rightWorld / tileScaledPx).toInt()
    val minTileY = floor(topWorld / tileScaledPx).toInt().coerceIn(0, tileCount - 1)
    val maxTileY = floor(bottomWorld / tileScaledPx).toInt().coerceIn(0, tileCount - 1)

    Column(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds()
                .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                .onSizeChanged { mapSize = it }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = { tapOffset ->
                            val prevZoom = zoomFloat.toDouble()
                            val nextZoom = (zoomFloat + 1.5f).coerceIn(MIN_MAP_ZOOM, MAX_MAP_ZOOM)
                            if (nextZoom != zoomFloat) {
                                val tapWorldX = lonToWorldX(centerLng, prevZoom) - mapSize.width / 2.0 + tapOffset.x
                                val tapWorldY = latToWorldY(centerLat, prevZoom) - mapSize.height / 2.0 + tapOffset.y
                                val targetLng = worldXToLon(tapWorldX, prevZoom)
                                val targetLat = worldYToLat(tapWorldY, prevZoom)
                                zoomFloat = nextZoom
                                val newWorldX = lonToWorldX(targetLng, nextZoom.toDouble())
                                val newWorldY = latToWorldY(targetLat, nextZoom.toDouble())
                                val centeredX = newWorldX - (tapOffset.x - mapSize.width / 2.0)
                                val centeredY = newWorldY - (tapOffset.y - mapSize.height / 2.0)
                                centerLng = worldXToLon(centeredX, nextZoom.toDouble()).coerceIn(-180.0, 180.0)
                                centerLat = worldYToLat(centeredY, nextZoom.toDouble()).coerceIn(-82.0, 82.0)
                            }
                        },
                    )
                }
                .pointerInput(Unit) {
                    detectTransformGestures { centroid, pan, zoomChange, _ ->
                        val prevZoomD = zoomFloat.toDouble()
                        val panWorldX = lonToWorldX(centerLng, prevZoomD) - pan.x
                        val panWorldY = latToWorldY(centerLat, prevZoomD) - pan.y
                        val pannedLng = worldXToLon(panWorldX, prevZoomD).coerceIn(-180.0, 180.0)
                        val pannedLat = worldYToLat(panWorldY, prevZoomD).coerceIn(-82.0, 82.0)

                        if (zoomChange != 1f) {
                            val nextZoom = (zoomFloat + ln(zoomChange.toDouble()).toFloat() / ln(2f))
                                .coerceIn(MIN_MAP_ZOOM, MAX_MAP_ZOOM)
                            val anchorWX = lonToWorldX(pannedLng, prevZoomD) + (centroid.x - mapSize.width / 2.0)
                            val anchorWY = latToWorldY(pannedLat, prevZoomD) + (centroid.y - mapSize.height / 2.0)
                            val anchorLng = worldXToLon(anchorWX, prevZoomD)
                            val anchorLat = worldYToLat(anchorWY, prevZoomD)
                            zoomFloat = nextZoom
                            val nextZoomD = nextZoom.toDouble()
                            val newCenterWX = lonToWorldX(anchorLng, nextZoomD) - (centroid.x - mapSize.width / 2.0)
                            val newCenterWY = latToWorldY(anchorLat, nextZoomD) - (centroid.y - mapSize.height / 2.0)
                            centerLng = worldXToLon(newCenterWX, nextZoomD).coerceIn(-180.0, 180.0)
                            centerLat = worldYToLat(newCenterWY, nextZoomD).coerceIn(-82.0, 82.0)
                        } else {
                            centerLng = pannedLng
                            centerLat = pannedLat
                        }
                    }
                },
        ) {
            val tileDp = with(density) { tileScaledPx.toFloat().toDp() }
            if (allowExternalMapTiles) {
                for (ty in minTileY..maxTileY) {
                    for (rawTx in minTileX..maxTileX) {
                        val tx = ((rawTx % tileCount) + tileCount) % tileCount
                        val px = (rawTx * tileScaledPx - leftWorld).roundToInt()
                        val py = (ty * tileScaledPx - topWorld).roundToInt()
                        key(tileZoom, rawTx, ty) {
                            val tileReq = remember(context, tileZoom, tx, ty) {
                                ImageRequest.Builder(context)
                                    .data("https://tile.openstreetmap.org/$tileZoom/$tx/$ty.png")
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
                    val step = tileScaledPx.toFloat().coerceAtLeast(64f)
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
                val heatColor = MaterialTheme.colorScheme.primary
                Canvas(modifier = Modifier.fillMaxSize()) {
                    for (cluster in places) {
                        val cx = (lonToWorldX(cluster.lng, zoomD) - leftWorld).toFloat()
                        val cy = (latToWorldY(cluster.lat, zoomD) - topWorld).toFloat()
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
                                    heatColor.copy(alpha = 0.72f),
                                    heatColor.copy(alpha = 0.30f),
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
            for (group in pinGroups) {
                val cx = (lonToWorldX(group.avgLng, zoomD) - leftWorld).roundToInt()
                val cy = (latToWorldY(group.avgLat, zoomD) - topWorld).roundToInt()
                if (
                    cx in -pinMarginPx..(mapSize.width + pinMarginPx) &&
                    cy in -pinMarginPx..(mapSize.height + pinMarginPx)
                ) {
                    key(group.id) {
                        val isMergedGroup = group.places.size > 1
                        val leadThumbPath = group.lead.items.firstOrNull()?.thumbnailPath
                        val leadThumb = remember(leadThumbPath) {
                            leadThumbPath?.let(::File)?.takeIf { it.isFile && it.length() > 0L }
                        }
                        Surface(
                            shape = TgShapes.Pill,
                            color = if (isMergedGroup) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            shadowElevation = 4.dp,
                            modifier = Modifier
                                .offset { IntOffset(cx - pinHalfPx, cy - pinHalfPx) }
                                .clickable {
                                    if (isMergedGroup) {
                                        centerLat = group.avgLat.coerceIn(-82.0, 82.0)
                                        centerLng = group.avgLng.coerceIn(-180.0, 180.0)
                                        zoomFloat = (zoomFloat + 2f).coerceAtMost(MAX_MAP_ZOOM)
                                    } else {
                                        onOpenPlace(group.lead.id)
                                    }
                                },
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
                                            contentDescription = group.lead.title,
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
                                    text = if (isMergedGroup) {
                                        stringResource(
                                            R.string.places_cluster_badge,
                                            group.places.size,
                                            group.totalItems,
                                        )
                                    } else {
                                        "${group.totalItems}"
                                    },
                                    style = TgTypography.Tabular,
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
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = TgShapes.Pill,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    shadowElevation = 2.dp,
                    modifier = Modifier.weight(1f, fill = false),
                ) {
                    Row(
                        modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.places_in_view_zoom, viewportPhotos.size, tileZoom),
                            style = TgTypography.Tabular,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        TextButton(
                            onClick = { showHeatmap = !showHeatmap },
                            shape = TgShapes.Pill,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.heightIn(min = 48.dp),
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
                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        shadowElevation = 2.dp,
                    ) {
                        IconButton(
                            onClick = { onSetAllowExternalMapTiles(!allowExternalMapTiles) },
                            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                        ) {
                            Icon(
                                imageVector = if (allowExternalMapTiles) Icons.Filled.Public else Icons.Filled.CloudOff,
                                contentDescription = stringResource(
                                    if (allowExternalMapTiles) {
                                        R.string.places_tiles_toggle_on
                                    } else {
                                        R.string.places_tiles_toggle_off
                                    },
                                ),
                                tint = if (allowExternalMapTiles) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    }
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        shadowElevation = 2.dp,
                    ) {
                        IconButton(
                            onClick = onScanExif,
                            enabled = !scanningExif,
                            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                        ) {
                            Icon(
                                Icons.Filled.MyLocation,
                                contentDescription = stringResource(R.string.places_scan_exif_gps),
                            )
                        }
                    }
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        shadowElevation = 2.dp,
                    ) {
                        IconButton(
                            onClick = onSwitchToList,
                            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                        ) {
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
                    shape = TgShapes.Large,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    shadowElevation = 3.dp,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 12.dp, bottom = 12.dp, end = 76.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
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
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(stringResource(R.string.places_map_enable_tiles))
                        }
                    }
                }
            } else {
                Surface(
                    shape = TgShapes.Medium,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.88f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 10.dp, bottom = 10.dp),
                ) {
                    Text(
                        text = stringResource(R.string.places_osm_attribution),
                        style = TgTypography.Caption,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }

            // Zoom +/- Controls
            Column(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    shadowElevation = 3.dp,
                ) {
                    IconButton(
                        onClick = { zoomFloat = (zoomFloat + 1f).coerceAtMost(MAX_MAP_ZOOM) },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.places_zoom_in))
                    }
                }
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    shadowElevation = 3.dp,
                ) {
                    IconButton(
                        onClick = { zoomFloat = (zoomFloat - 1f).coerceAtLeast(MIN_MAP_ZOOM) },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(Icons.Filled.Remove, contentDescription = stringResource(R.string.places_zoom_out))
                    }
                }
            }
        }

        // Live Viewport Sheet
        Surface(
            shape = TgShapes.BottomSheet,
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            tonalElevation = 2.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .navigationBarsPadding()
                    .padding(vertical = 12.dp),
            ) {
                Text(
                    text = if (viewportPhotos.isEmpty()) {
                        stringResource(R.string.photos_places_empty_title)
                    } else {
                        stringResource(R.string.places_in_this_area, viewportPhotos.size)
                    },
                    style = TgTypography.Display.labelLarge.copy(fontFeatureSettings = "tnum"),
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
                                    .clip(TgShapes.Medium)
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, TgShapes.Medium)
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
