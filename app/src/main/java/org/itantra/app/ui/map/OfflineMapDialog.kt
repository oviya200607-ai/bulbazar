package org.itantra.app.ui.map

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.itantra.app.transport.EnhancedLocation
import org.itantra.app.transport.RescueLocation
import org.itantra.app.ui.UiStrings
import java.util.Locale

@Composable
fun OfflineMapDialog(
    senderLocation: EnhancedLocation?,
    receiverLocation: EnhancedLocation?,
    senderBattery: Int?,
    senderName: String,
    onDismiss: () -> Unit,
    onRefreshReceiverLocation: () -> Unit,
    uiLanguage: String = "en",
) {
    var zoomFactor by remember { mutableFloatStateOf(1.0f) }
    var recenterTrigger by remember { mutableIntStateOf(0) }

    val distanceMeters = if (senderLocation != null && receiverLocation != null) {
        RescueLocation.calculateDistanceMeters(
            senderLocation.latitude,
            senderLocation.longitude,
            receiverLocation.latitude,
            receiverLocation.longitude
        )
    } else null

    val distanceText = distanceMeters?.let { RescueLocation.formatDistance(it) } ?: "Locating..."

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF0B132B))
        ) {
            // Main Map Viewport
            OfflineMapView(
                senderLocation = senderLocation,
                receiverLocation = receiverLocation,
                modifier = Modifier.fillMaxSize(),
                isPreview = false,
                zoomFactor = zoomFactor,
                onRecenterTrigger = recenterTrigger,
            )

            // Top Header Bar
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .padding(12.dp),
                shape = RoundedCornerShape(20.dp),
                color = Color(0xF00F172A),
                border = BorderStroke(1.dp, Color(0x33EF4444)),
                shadowElevation = 8.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("🚨 SOS RESCUE MAP", color = Color(0xFFEF4444), fontWeight = FontWeight.Black, fontSize = 13.sp)
                            Spacer(Modifier.width(8.dp))
                            Text("• $senderName", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Spacer(Modifier.height(3.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("📏 $distanceText", color = Color(0xFFF59E0B), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            if (senderBattery != null && senderBattery >= 0) {
                                Text("🔋 $senderBattery%", color = Color(0xFF10B981), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                            if (senderLocation != null) {
                                Text("📍 ±${senderLocation.accuracy.toInt()}m", color = Color(0xFF94A3B8), fontSize = 11.sp)
                            }
                        }
                    }

                    // Close Button
                    Surface(
                        onClick = onDismiss,
                        shape = CircleShape,
                        color = Color(0x22FFFFFF),
                        modifier = Modifier.size(36.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text("✕", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // Map Controls (Right Side: Zoom in, Zoom out, Recenter)
            Column(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Zoom In (+)
                Surface(
                    onClick = { zoomFactor = (zoomFactor * 1.35f).coerceAtMost(10f) },
                    shape = CircleShape,
                    color = Color(0xDD0F172A),
                    border = BorderStroke(1.dp, Color(0x33FFFFFF)),
                    shadowElevation = 6.dp,
                    modifier = Modifier.size(46.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text("+", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    }
                }

                // Zoom Out (-)
                Surface(
                    onClick = { zoomFactor = (zoomFactor / 1.35f).coerceAtLeast(0.3f) },
                    shape = CircleShape,
                    color = Color(0xDD0F172A),
                    border = BorderStroke(1.dp, Color(0x33FFFFFF)),
                    shadowElevation = 6.dp,
                    modifier = Modifier.size(46.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text("−", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    }
                }

                // Recenter / Fit Bounds
                Surface(
                    onClick = {
                        zoomFactor = 1.0f
                        recenterTrigger++
                    },
                    shape = CircleShape,
                    color = Color(0xDD0F172A),
                    border = BorderStroke(1.dp, Color(0xFF38BDF8)),
                    shadowElevation = 6.dp,
                    modifier = Modifier.size(46.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text("⌖", color = Color(0xFF38BDF8), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            // Bottom Action Bar: Refresh My Location + Telemetry Footer
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .padding(12.dp),
                shape = RoundedCornerShape(20.dp),
                color = Color(0xF00F172A),
                border = BorderStroke(1.dp, Color(0x25FFFFFF)),
                shadowElevation = 8.dp
            ) {
                Column(Modifier.padding(14.dp)) {
                    // Coordinate details
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("🔴 ${UiStrings.get(UiStrings.SENDER_LOCATION, uiLanguage).uppercase()}", color = Color(0xFFFCA5A5), fontSize = 9.sp, fontWeight = FontWeight.Bold)
                            if (senderLocation != null) {
                                Text(
                                    String.format(Locale.US, "%.5f, %.5f (±%dm)", senderLocation.latitude, senderLocation.longitude, senderLocation.accuracy.toInt()),
                                    color = Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            } else {
                                Text(UiStrings.get(UiStrings.LOCATION_UNAVAILABLE, uiLanguage), color = Color(0xFF94A3B8), fontSize = 11.sp)
                            }
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("🔵 ${UiStrings.get(UiStrings.YOU, uiLanguage).uppercase()}", color = Color(0xFF93C5FD), fontSize = 9.sp, fontWeight = FontWeight.Bold)
                            if (receiverLocation != null) {
                                Text(
                                    String.format(Locale.US, "%.5f, %.5f (±%dm)", receiverLocation.latitude, receiverLocation.longitude, receiverLocation.accuracy.toInt()),
                                    color = Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            } else {
                                Text("Acquiring GNSS fix…", color = Color(0xFF94A3B8), fontSize = 11.sp)
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    // Refresh Button
                    Button(
                        onClick = onRefreshReceiverLocation,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF2563EB),
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("⟳ Refresh My Location", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}
