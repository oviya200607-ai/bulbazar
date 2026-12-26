package org.itantra.app.ui.map

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.itantra.app.transport.EnhancedLocation
import org.itantra.app.transport.RescueLocation
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * 100% Offline Tactical GIS Map Renderer for Jetpack Compose.
 *
 * Uses Spherical Web Mercator (EPSG:3857) to project geographic coordinates
 * directly into viewport pixels without any network requests.
 *
 * Renders:
 * - 🔴 RED MARKER: SOS Sender position, pulsing distress halo, accuracy radius
 * - 🔵 BLUE MARKER: Receiver position, accuracy radius
 * - ━━ Emergency vector / polyline connecting sender and receiver
 * - 📏 Midpoint straight-line distance badge (Haversine/WGS84)
 * - Offline geographic graticule coordinates and tactical grid
 * - Metric scale bar and cardinal compass rose
 */
@Composable
fun OfflineMapView(
    senderLocation: EnhancedLocation?,
    receiverLocation: EnhancedLocation?,
    modifier: Modifier = Modifier,
    isPreview: Boolean = false,
    zoomFactor: Float = 1.0f,
    onRecenterTrigger: Int = 0,
) {
    val density = LocalDensity.current

    // Pulsing halo animation for SOS distress marker
    val pulseTransition = rememberInfiniteTransition(label = "sos_pulse")
    val pulseRadiusFactor by pulseTransition.animateFloat(
        initialValue = 0.8f,
        targetValue = 2.2f,
        animationSpec = infiniteRepeatable(tween(1300), RepeatMode.Restart),
        label = "pulse_radius"
    )
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.7f,
        targetValue = 0.0f,
        animationSpec = infiniteRepeatable(tween(1300), RepeatMode.Restart),
        label = "pulse_alpha"
    )

    // Pan offset and interactive zoom
    var userPan by remember { mutableStateOf(Offset.Zero) }
    var userZoom by remember { mutableFloatStateOf(1f) }

    // Reset view when auto-recenter is triggered or locations change
    LaunchedEffect(onRecenterTrigger, senderLocation, receiverLocation) {
        userPan = Offset.Zero
        userZoom = 1f
    }

    val gestureModifier = if (!isPreview) {
        Modifier.pointerInput(Unit) {
            detectTransformGestures { _, pan, zoom, _ ->
                userPan += pan
                userZoom = (userZoom * zoom).coerceIn(0.2f, 15f)
            }
        }
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .clipToBounds()
            .then(gestureModifier)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val width = size.width
            val height = size.height
            if (width <= 0 || height <= 0) return@Canvas

            // 1. Draw base tactical offline map background (Slate / Charcoal GIS palette)
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color(0xFF0F172A), Color(0xFF0A0F1D))
                )
            )

            if (senderLocation == null && receiverLocation == null) {
                // No coordinates available
                drawTacticalGrid(width, height)
                return@Canvas
            }

            // 2. Geographic Mercator Projection math
            val sLat = senderLocation?.latitude
            val sLon = senderLocation?.longitude
            val rLat = receiverLocation?.latitude
            val rLon = receiverLocation?.longitude

            // Bounding box calculation
            val minLat = min(sLat ?: (rLat ?: 0.0), rLat ?: (sLat ?: 0.0))
            val maxLat = max(sLat ?: (rLat ?: 0.0), rLat ?: (sLat ?: 0.0))
            val minLon = min(sLon ?: (rLon ?: 0.0), rLon ?: (sLon ?: 0.0))
            val maxLon = max(sLon ?: (rLon ?: 0.0), rLon ?: (sLon ?: 0.0))

            val centerLat = (minLat + maxLat) / 2.0
            val centerLon = (minLon + maxLon) / 2.0

            // Base scale to fit both locations with padding
            val latDiff = max(abs(maxLat - minLat), 0.0006) // at least ~60m span
            val lonDiff = max(abs(maxLon - minLon), 0.0006)

            val baseMercatorCenter = projectLatLon(centerLat, centerLon)
            val pMin = projectLatLon(minLat, minLon)
            val pMax = projectLatLon(maxLat, maxLon)

            val mercatorSpanX = max(abs(pMax.x - pMin.x), 0.00002f)
            val mercatorSpanY = max(abs(pMax.y - pMin.y), 0.00002f)

            val paddingPx = if (isPreview) min(width, height) * 0.22f else min(width, height) * 0.28f
            val usableWidth = max(width - (paddingPx * 2), 50f)
            val usableHeight = max(height - (paddingPx * 2), 50f)

            val fitScale = min(usableWidth / mercatorSpanX, usableHeight / mercatorSpanY)
            val currentScale = fitScale * zoomFactor * userZoom

            fun toScreen(lat: Double, lon: Double): Offset {
                val p = projectLatLon(lat, lon)
                val screenX = (width / 2f) + (p.x - baseMercatorCenter.x) * currentScale + userPan.x
                val screenY = (height / 2f) + (p.y - baseMercatorCenter.y) * currentScale + userPan.y
                return Offset(screenX, screenY)
            }

            // 3. Draw offline tactical graticule grid lines & coordinate marks
            drawTacticalGrid(width, height, centerLat, centerLon, currentScale)

            val senderScreen = if (sLat != null && sLon != null) toScreen(sLat, sLon) else null
            val receiverScreen = if (rLat != null && rLon != null) toScreen(rLat, rLon) else null

            // 4. Draw connecting polyline between Sender and Receiver
            if (senderScreen != null && receiverScreen != null) {
                // Glow line
                drawLine(
                    color = Color(0x40F97316),
                    start = receiverScreen,
                    end = senderScreen,
                    strokeWidth = 9f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(25f, 15f), 0f)
                )
                // Solid connecting line
                drawLine(
                    color = Color(0xFFF59E0B),
                    start = receiverScreen,
                    end = senderScreen,
                    strokeWidth = 3.5f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(18f, 10f), 0f)
                )

                // Midpoint distance badge
                val midX = (senderScreen.x + receiverScreen.x) / 2f
                val midY = (senderScreen.y + receiverScreen.y) / 2f
                val distMeters = RescueLocation.calculateDistanceMeters(sLat!!, sLon!!, rLat!!, rLon!!)
                val distText = RescueLocation.formatDistance(distMeters)

                drawDistanceBadge(midX, midY, distText, isPreview)
            }

            // 5. Draw 🔴 SENDER MARKER (RED)
            if (senderScreen != null) {
                // Accuracy circle
                val accuracyMeters = senderLocation?.accuracy ?: 15f
                val metersPerPixel = (40075016.686 * cos(Math.toRadians(sLat!!)) / (currentScale)).toFloat()
                val radiusPx = if (metersPerPixel > 0f) (accuracyMeters / metersPerPixel).coerceIn(12f, 180f) else 24f

                // Outer accuracy boundary
                drawCircle(
                    color = Color(0x28EF4444),
                    radius = radiusPx,
                    center = senderScreen
                )
                drawCircle(
                    color = Color(0x60EF4444),
                    radius = radiusPx,
                    center = senderScreen,
                    style = Stroke(width = 1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f))
                )

                // Animated pulsing distress wave
                drawCircle(
                    color = Color(0xFFEF4444).copy(alpha = (pulseAlpha * 0.6f).coerceIn(0f, 1f)),
                    radius = 16f * pulseRadiusFactor,
                    center = senderScreen
                )

                // Marker pin body
                drawCircle(
                    color = Color(0xFFDC2626),
                    radius = if (isPreview) 11f else 14f,
                    center = senderScreen
                )
                drawCircle(
                    color = Color.White,
                    radius = if (isPreview) 4.5f else 5.5f,
                    center = senderScreen
                )
                drawCircle(
                    color = Color.White,
                    radius = if (isPreview) 11f else 14f,
                    center = senderScreen,
                    style = Stroke(width = 2f)
                )

                // Label
                drawMarkerLabel(
                    center = senderScreen,
                    text = if (senderLocation?.isLastKnown == true) "🔴 SENDER (Cached)" else "🔴 SENDER",
                    isTop = true,
                    isPreview = isPreview
                )
            }

            // 6. Draw 🔵 RECEIVER / YOU MARKER (BLUE)
            if (receiverScreen != null) {
                val accuracyMeters = receiverLocation?.accuracy ?: 10f
                val metersPerPixel = (40075016.686 * cos(Math.toRadians(rLat!!)) / (currentScale)).toFloat()
                val radiusPx = if (metersPerPixel > 0f) (accuracyMeters / metersPerPixel).coerceIn(10f, 150f) else 20f

                drawCircle(
                    color = Color(0x243B82F6),
                    radius = radiusPx,
                    center = receiverScreen
                )
                drawCircle(
                    color = Color(0x553B82F6),
                    radius = radiusPx,
                    center = receiverScreen,
                    style = Stroke(width = 1.5f)
                )

                // Blue pin body
                drawCircle(
                    color = Color(0xFF2563EB),
                    radius = if (isPreview) 10f else 13f,
                    center = receiverScreen
                )
                drawCircle(
                    color = Color.White,
                    radius = if (isPreview) 4f else 5f,
                    center = receiverScreen
                )
                drawCircle(
                    color = Color(0xFF93C5FD),
                    radius = if (isPreview) 10f else 13f,
                    center = receiverScreen,
                    style = Stroke(width = 2f)
                )

                drawMarkerLabel(
                    center = receiverScreen,
                    text = "🔵 YOU",
                    isTop = false,
                    isPreview = isPreview
                )
            }

            // 7. Tactical Overlays (Compass rose & metric scale bar)
            if (!isPreview) {
                drawCompassRose(width - 40f, 45f)
                val currentMetersPerPx = (40075016.686 * cos(Math.toRadians(centerLat)) / currentScale).toFloat()
                drawScaleBar(30f, height - 35f, currentMetersPerPx)
            }
        }

        // Top-left offline guarantee pill
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(8.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0x990F172A))
                .border(0.8.dp, Color(0x30FFFFFF), RoundedCornerShape(8.dp))
                .padding(horizontal = 7.dp, vertical = 3.dp)
        ) {
            Text(
                "OFFLINE GIS",
                color = Color(0xFF94A3B8),
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.6.sp
            )
        }
    }
}

/** Converts WGS84 (lat, lon) to Web Mercator normalized [0..1] range. */
private fun projectLatLon(lat: Double, lon: Double): Offset {
    val x = (lon + 180.0) / 360.0
    val sinLat = sin(Math.toRadians(lat)).coerceIn(-0.9999, 0.9999)
    val y = 0.5 - ln((1.0 + sinLat) / (1.0 - sinLat)) / (4.0 * PI)
    return Offset(x.toFloat(), y.toFloat())
}

/** Draws subtle tactical topographical grid lines for offline orientation. */
private fun DrawScope.drawTacticalGrid(
    width: Float,
    height: Float,
    centerLat: Double = 0.0,
    centerLon: Double = 0.0,
    scale: Float = 1f
) {
    val gridStep = 45f
    val gridColor = Color(0x1538BDF8)
    val strongGridColor = Color(0x2838BDF8)

    var x = 0f
    var countX = 0
    while (x < width) {
        val stroke = if (countX % 4 == 0) 1.2f else 0.6f
        drawLine(
            color = if (countX % 4 == 0) strongGridColor else gridColor,
            start = Offset(x, 0f),
            end = Offset(x, height),
            strokeWidth = stroke
        )
        x += gridStep
        countX++
    }

    var y = 0f
    var countY = 0
    while (y < height) {
        val stroke = if (countY % 4 == 0) 1.2f else 0.6f
        drawLine(
            color = if (countY % 4 == 0) strongGridColor else gridColor,
            start = Offset(0f, y),
            end = Offset(width, y),
            strokeWidth = stroke
        )
        y += gridStep
        countY++
    }
}

/** Draws midpoint distance badge. */
private fun DrawScope.drawDistanceBadge(
    x: Float,
    y: Float,
    text: String,
    isPreview: Boolean
) {
    val badgeWidth = if (isPreview) 90f else 115f
    val badgeHeight = if (isPreview) 28f else 34f
    val rect = androidx.compose.ui.geometry.Rect(
        x - badgeWidth / 2f,
        y - badgeHeight / 2f,
        x + badgeWidth / 2f,
        y + badgeHeight / 2f
    )

    // Pill background
    drawRoundRect(
        color = Color(0xEE0F172A),
        topLeft = Offset(rect.left, rect.top),
        size = Size(rect.width, rect.height),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(12f, 12f)
    )
    drawRoundRect(
        color = Color(0xFFF59E0B),
        topLeft = Offset(rect.left, rect.top),
        size = Size(rect.width, rect.height),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(12f, 12f),
        style = Stroke(width = 1.4f)
    )

    // Text rendering via Android nativeCanvas
    drawContext.canvas.nativeCanvas.apply {
        val paint = android.graphics.Paint().apply {
            color = android.graphics.Color.WHITE
            textSize = if (isPreview) 28f else 34f
            isAntiAlias = true
            textAlign = android.graphics.Paint.Align.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        drawText(text, x, y + (paint.textSize / 3f), paint)
    }
}

/** Draws marker label above or below the pin. */
private fun DrawScope.drawMarkerLabel(
    center: Offset,
    text: String,
    isTop: Boolean,
    isPreview: Boolean
) {
    val yOffset = if (isTop) (if (isPreview) -22f else -26f) else (if (isPreview) 26f else 30f)
    val textY = center.y + yOffset

    drawContext.canvas.nativeCanvas.apply {
        val paint = android.graphics.Paint().apply {
            color = if (isTop) android.graphics.Color.parseColor("#FCA5A5") else android.graphics.Color.parseColor("#93C5FD")
            textSize = if (isPreview) 22f else 27f
            isAntiAlias = true
            textAlign = android.graphics.Paint.Align.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setShadowLayer(4f, 0f, 0f, android.graphics.Color.BLACK)
        }
        drawText(text, center.x, textY, paint)
    }
}

/** Draws a cardinal Compass Rose showing True North. */
private fun DrawScope.drawCompassRose(x: Float, y: Float) {
    val radius = 18f
    drawCircle(
        color = Color(0x990F172A),
        radius = radius,
        center = Offset(x, y)
    )
    drawCircle(
        color = Color(0x4038BDF8),
        radius = radius,
        center = Offset(x, y),
        style = Stroke(1.2f)
    )

    // North arrow triangle
    val path = Path().apply {
        moveTo(x, y - radius + 3f)
        lineTo(x - 5f, y + 2f)
        lineTo(x + 5f, y + 2f)
        close()
    }
    drawPath(path, color = Color(0xFFEF4444))

    drawContext.canvas.nativeCanvas.apply {
        val paint = android.graphics.Paint().apply {
            color = android.graphics.Color.WHITE
            textSize = 18f
            isAntiAlias = true
            textAlign = android.graphics.Paint.Align.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        drawText("N", x, y - radius - 4f, paint)
    }
}

/** Draws a metric scale bar (e.g., 100m, 500m, 1km). */
private fun DrawScope.drawScaleBar(x: Float, y: Float, metersPerPixel: Float) {
    if (metersPerPixel <= 0f) return

    val targetPixelWidth = 110f
    val targetMeters = targetPixelWidth * metersPerPixel

    // Choose neat rounded metric step
    val steps = listOf(10f, 25f, 50f, 100f, 200f, 500f, 1000f, 2000f, 5000f, 10000f, 25000f, 50000f)
    val chosenMeters = steps.minByOrNull { abs(it - targetMeters) } ?: targetMeters
    val actualWidth = (chosenMeters / metersPerPixel).coerceIn(30f, 200f)

    val label = if (chosenMeters < 1000f) "${chosenMeters.toInt()} m" else "${(chosenMeters / 1000f).toInt()} km"

    // Horizontal bar
    drawLine(
        color = Color.White,
        start = Offset(x, y),
        end = Offset(x + actualWidth, y),
        strokeWidth = 2.5f
    )
    // Left end-tick
    drawLine(
        color = Color.White,
        start = Offset(x, y - 5f),
        end = Offset(x, y + 5f),
        strokeWidth = 2.5f
    )
    // Right end-tick
    drawLine(
        color = Color.White,
        start = Offset(x + actualWidth, y - 5f),
        end = Offset(x + actualWidth, y + 5f),
        strokeWidth = 2.5f
    )

    drawContext.canvas.nativeCanvas.apply {
        val paint = android.graphics.Paint().apply {
            color = android.graphics.Color.WHITE
            textSize = 21f
            isAntiAlias = true
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        drawText(label, x + (actualWidth / 2f) - (paint.measureText(label) / 2f), y - 8f, paint)
    }
}
