package com.securedoc.scanner.ui.components

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.RotateLeft
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.securedoc.scanner.R
import com.securedoc.scanner.data.model.ScanProfile
import com.securedoc.scanner.imaging.BitmapIO
import com.securedoc.scanner.imaging.Perspective
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Placement de l'image dans la zone d'affichage (ajustée, centrée). */
private data class Fit(val scale: Float, val dx: Float, val dy: Float) {
    fun toScreen(p: Offset) = Offset(dx + p.x * scale, dy + p.y * scale)
}

private fun fit(area: Size, image: IntSize, padding: Float): Fit {
    val w = area.width - 2 * padding
    val h = area.height - 2 * padding
    val scale = min(w / image.width, h / image.height)
    return Fit(scale, (area.width - image.width * scale) / 2f, (area.height - image.height * scale) / 2f)
}

/**
 * Éditeur de recadrage plein écran : 4 coins déplaçables, loupe pendant le déplacement,
 * rotation, et redressement aux proportions exactes du type de document.
 *
 * @param load charge l'image à recadrer (orientation déjà corrigée)
 * @param onConfirm reçoit l'image recadrée et redressée
 * @param onSkip si non nul, affiche « Garder la photo entière »
 */
@Composable
fun CropEditor(
    profile: ScanProfile,
    load: suspend () -> Bitmap,
    onConfirm: (Bitmap) -> Unit,
    onCancel: () -> Unit,
    onSkip: (() -> Unit)? = null,
    progress: String? = null,
) {
    BackHandler(onBack = onCancel)
    val scope = rememberCoroutineScope()
    var source by remember { mutableStateOf<Bitmap?>(null) }
    var image by remember { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    val corners = remember { mutableStateListOf<Offset>() }
    var active by remember { mutableIntStateOf(-1) }

    val profileRatio: Float? = if (profile.widthMm > 0f && profile.heightMm > 0f) {
        max(profile.widthMm, profile.heightMm) / min(profile.widthMm, profile.heightMm)
    } else null
    var useProfileRatio by remember { mutableStateOf(profileRatio != null) }

    fun resetCorners(b: Bitmap) {
        val ix = b.width * 0.04f
        val iy = b.height * 0.04f
        corners.clear()
        corners.addAll(
            listOf(
                Offset(ix, iy), Offset(b.width - ix, iy),
                Offset(b.width - ix, b.height - iy), Offset(ix, b.height - iy),
            )
        )
    }

    fun setSource(b: Bitmap) {
        source = b
        image = b.asImageBitmap()
        resetCorners(b)
    }

    LaunchedEffect(Unit) {
        runCatching { load() }.onSuccess(::setSource).onFailure { failed = true }
    }

    val density = LocalDensity.current
    val padPx = with(density) { 24.dp.toPx() }
    val touchPx = with(density) { 48.dp.toPx() }
    val handlePx = with(density) { 11.dp.toPx() }
    val loupePx = with(density) { 60.dp.toPx() }
    val primary = MaterialTheme.colorScheme.primary

    Column(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF111316))
            .systemBarsPadding(),
    ) {
        // En-tête
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onCancel) { Icon(Icons.Filled.Close, stringResource(R.string.action_cancel), tint = Color.White) }
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.crop_title), color = Color.White, style = MaterialTheme.typography.titleMedium)
                Text(
                    progress ?: stringResource(R.string.crop_help),
                    color = Color.White.copy(alpha = 0.75f),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        // Zone de recadrage : le dessin et les gestes ne suivent pas le sens de lecture (pas de miroir en arabe)
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            val img = image
            when {
                failed -> Text(stringResource(R.string.error_image_unreadable), color = Color.White, textAlign = TextAlign.Center, modifier = Modifier.padding(24.dp))
                img == null || corners.size < 4 -> CircularProgressIndicator()
                else -> Canvas(
                    Modifier
                        .fillMaxSize()
                        .pointerInput(img) {
                            detectDragGestures(
                                onDragStart = { pos ->
                                    val f = fit(Size(size.width.toFloat(), size.height.toFloat()), IntSize(img.width, img.height), padPx)
                                    active = corners.indices.minByOrNull { (f.toScreen(corners[it]) - pos).getDistance() }
                                        ?.takeIf { (f.toScreen(corners[it]) - pos).getDistance() <= touchPx } ?: -1
                                },
                                onDrag = { change, drag ->
                                    if (active >= 0) {
                                        change.consume()
                                        val f = fit(Size(size.width.toFloat(), size.height.toFloat()), IntSize(img.width, img.height), padPx)
                                        val p = corners[active] + drag / f.scale
                                        corners[active] = Offset(
                                            p.x.coerceIn(0f, img.width.toFloat()),
                                            p.y.coerceIn(0f, img.height.toFloat()),
                                        )
                                    }
                                },
                                onDragEnd = { active = -1 },
                                onDragCancel = { active = -1 },
                            )
                        },
                ) {
                    val f = fit(size, IntSize(img.width, img.height), padPx)
                    drawImage(
                        img,
                        dstOffset = IntOffset(f.dx.roundToInt(), f.dy.roundToInt()),
                        dstSize = IntSize((img.width * f.scale).roundToInt(), (img.height * f.scale).roundToInt()),
                    )
                    val pts = corners.map(f::toScreen)
                    val quad = Path().apply {
                        moveTo(pts[0].x, pts[0].y); pts.drop(1).forEach { lineTo(it.x, it.y) }; close()
                    }
                    // Assombrit ce qui sera coupé
                    val shade = Path().apply {
                        fillType = PathFillType.EvenOdd
                        addRect(Rect(Offset.Zero, size))
                        addPath(quad)
                    }
                    drawPath(shade, Color.Black.copy(alpha = 0.55f))
                    drawPath(quad, primary, style = Stroke(width = 2.dp.toPx()))
                    pts.forEachIndexed { i, p ->
                        drawCircle(Color.White, radius = handlePx * if (i == active) 1.3f else 1f, center = p)
                        drawCircle(primary, radius = handlePx * if (i == active) 1.3f else 1f, center = p, style = Stroke(3.dp.toPx()))
                    }
                    if (active >= 0) drawLoupe(img, corners[active], pts[active], f, loupePx, primary)
                }
            }
        }

        // Proportions
        if (profileRatio != null) {
            LazyRow(
                Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            ) {
                val chipColors = FilterChipDefaults.filterChipColors(labelColor = Color.White)
                items(listOf(true, false)) { exact ->
                    FilterChip(
                        selected = useProfileRatio == exact,
                        onClick = { useProfileRatio = exact },
                        colors = chipColors,
                        label = {
                            Text(
                                if (exact) stringResource(R.string.crop_ratio_exact, mm(profile.widthMm), mm(profile.heightMm))
                                else stringResource(R.string.crop_ratio_free)
                            )
                        },
                    )
                }
            }
        }

        // Actions
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val enabled = source != null && !working
            IconButton(enabled = enabled, onClick = { source?.let { setSource(BitmapIO.rotate(it, -90)) } }) {
                Icon(Icons.AutoMirrored.Filled.RotateLeft, stringResource(R.string.edit_rotate_left), tint = Color.White)
            }
            IconButton(enabled = enabled, onClick = { source?.let { setSource(BitmapIO.rotate(it, 90)) } }) {
                Icon(Icons.AutoMirrored.Filled.RotateRight, stringResource(R.string.edit_rotate_right), tint = Color.White)
            }
            IconButton(enabled = enabled, onClick = { source?.let(::resetCorners) }) {
                Icon(Icons.Filled.FitScreen, stringResource(R.string.crop_reset), tint = Color.White)
            }
            Spacer(Modifier.weight(1f))
            if (onSkip != null) {
                TextButton(onClick = onSkip, enabled = !working) { Text(stringResource(R.string.crop_skip), color = Color.White) }
            }
            Button(
                enabled = enabled,
                onClick = {
                    val b = source ?: return@Button
                    val pts = FloatArray(8) { i -> if (i % 2 == 0) corners[i / 2].x else corners[i / 2].y }
                    val ratio = if (useProfileRatio) profileRatio else null
                    working = true
                    scope.launch {
                        val result = runCatching { withContext(Dispatchers.Default) { Perspective.warp(b, pts, ratio) } }
                        working = false
                        result.onSuccess(onConfirm).onFailure { failed = true }
                    }
                },
            ) {
                if (working) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else Text(stringResource(R.string.crop_apply))
            }
        }
    }
}

/** Loupe ronde (zoom ×3) au-dessus du coin déplacé, avec un réticule. */
private fun DrawScope.drawLoupe(img: ImageBitmap, corner: Offset, screen: Offset, f: Fit, radius: Float, accent: Color) {
    val zoom = 3f * f.scale
    val half = (radius / zoom).roundToInt().coerceAtLeast(4)
    // Loupe placée en haut, du côté opposé au doigt
    val cx = if (screen.x < size.width / 2) size.width - radius - 16f else radius + 16f
    val center = Offset(cx, radius + 16f)
    val circle = Path().apply { addOval(Rect(center, radius)) }
    clipPath(circle) {
        drawRect(Color.Black, topLeft = center - Offset(radius, radius), size = Size(radius * 2, radius * 2))
        val sx = (corner.x - half).roundToInt()
        val sy = (corner.y - half).roundToInt()
        val srcX = sx.coerceIn(0, max(0, img.width - 1))
        val srcY = sy.coerceIn(0, max(0, img.height - 1))
        val srcW = min(half * 2, img.width - srcX).coerceAtLeast(1)
        val srcH = min(half * 2, img.height - srcY).coerceAtLeast(1)
        val k = radius / half
        drawImage(
            img,
            srcOffset = IntOffset(srcX, srcY),
            srcSize = IntSize(srcW, srcH),
            dstOffset = IntOffset(
                (center.x - radius + (srcX - sx) * k).roundToInt(),
                (center.y - radius + (srcY - sy) * k).roundToInt(),
            ),
            dstSize = IntSize((srcW * k).roundToInt(), (srcH * k).roundToInt()),
        )
    }
    drawCircle(Color.White, radius, center, style = Stroke(3f))
    drawLine(accent, center - Offset(12f, 0f), center + Offset(12f, 0f), strokeWidth = 2f)
    drawLine(accent, center - Offset(0f, 12f), center + Offset(0f, 12f), strokeWidth = 2f)
}

private fun mm(v: Float): String = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }.format(v)
