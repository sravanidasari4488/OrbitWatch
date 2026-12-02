package com.orbitwatch.app.ui.passes

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import com.orbitwatch.app.data.remote.SkyPointDto
import com.orbitwatch.app.ui.theme.OrbitColors
import kotlin.math.cos
import kotlin.math.sin

/**
 * Polar plot of a pass as seen looking straight up: centre = zenith, edge = horizon, north at the top.
 * Sunlit parts of the track are drawn bright; parts inside Earth's shadow are dim.
 */
@Composable
fun SkyChart(track: List<SkyPointDto>, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val grid = Color(0x33FFFFFF)
    val labelStyle = TextStyle(color = Color(0xFF9AA6C7), fontSize = 12.sp)

    Canvas(modifier.fillMaxWidth().aspectRatio(1f)) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val radius = size.minDimension / 2f - 24f

        fun polar(az: Double, el: Double): Offset {
            val r = radius * ((90.0 - el.coerceIn(0.0, 90.0)) / 90.0).toFloat()
            val a = Math.toRadians(az)
            return Offset(center.x + r * sin(a).toFloat(), center.y - r * cos(a).toFloat())
        }

        // Elevation rings (horizon, 30, 60) and the N-S / E-W cross.
        listOf(0.0, 30.0, 60.0).forEach { el ->
            drawCircle(grid, radius = radius * ((90.0 - el) / 90.0).toFloat(), center = center, style = Stroke(width = 1.5f))
        }
        drawLine(grid, polar(0.0, 0.0), polar(180.0, 0.0), strokeWidth = 1f)
        drawLine(grid, polar(90.0, 0.0), polar(270.0, 0.0), strokeWidth = 1f)

        listOf("N" to 0.0, "E" to 90.0, "S" to 180.0, "W" to 270.0).forEach { (label, az) ->
            val p = polar(az, -6.0) // slightly outside the horizon ring
            val out = Offset(center.x + (p.x - center.x) * 1.0f, center.y + (p.y - center.y) * 1.0f)
            drawText(measurer, label, topLeft = Offset(out.x - 6f, out.y - 8f), style = labelStyle)
        }

        for (i in 0 until track.size - 1) {
            val a = track[i]
            val b = track[i + 1]
            val color = if (a.sunlit && b.sunlit) OrbitColors.Amber else OrbitColors.Shadow
            drawLine(color, polar(a.az, a.el), polar(b.az, b.el), strokeWidth = 7f)
        }
        track.firstOrNull()?.let { drawCircle(OrbitColors.Excellent, 9f, polar(it.az, it.el)) }
        track.lastOrNull()?.let { drawCircle(Color(0xFFF87171), 9f, polar(it.az, it.el)) }
        track.maxByOrNull { it.el }?.let {
            drawCircle(Color.White, 8f, polar(it.az, it.el), style = Stroke(width = 3f))
        }
    }
}
