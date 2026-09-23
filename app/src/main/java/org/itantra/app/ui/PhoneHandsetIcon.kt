package org.itantra.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp

/** Theme-tinted vector handset: no platform-dependent emoji or bitmap asset. */
@Composable
internal fun PhoneHandsetIcon(tint: Color, modifier: Modifier = Modifier.size(24.dp), hangUp: Boolean = false) {
    val handset = remember {
        Path().apply {
            moveTo(6.6f, 10.8f)
            cubicTo(8.1f, 13.8f, 10.2f, 15.9f, 13.2f, 17.4f)
            lineTo(15.4f, 15.2f)
            cubicTo(15.7f, 14.9f, 16.1f, 14.8f, 16.5f, 14.9f)
            cubicTo(17.6f, 15.3f, 18.8f, 15.5f, 20f, 15.5f)
            cubicTo(20.6f, 15.5f, 21f, 15.9f, 21f, 16.5f)
            lineTo(21f, 20f)
            cubicTo(21f, 20.6f, 20.6f, 21f, 20f, 21f)
            cubicTo(10.6f, 21f, 3f, 13.4f, 3f, 4f)
            cubicTo(3f, 3.4f, 3.4f, 3f, 4f, 3f)
            lineTo(7.5f, 3f)
            cubicTo(8.1f, 3f, 8.5f, 3.4f, 8.5f, 4f)
            cubicTo(8.5f, 5.2f, 8.7f, 6.4f, 9.1f, 7.5f)
            cubicTo(9.2f, 7.9f, 9.1f, 8.3f, 8.8f, 8.6f)
            lineTo(6.6f, 10.8f)
            close()
        }
    }
    Canvas(modifier) {
        rotate(if (hangUp) 135f else 0f) {
            scale(size.width / 24f, size.height / 24f, pivot = Offset.Zero) { drawPath(handset, tint) }
        }
    }
}
