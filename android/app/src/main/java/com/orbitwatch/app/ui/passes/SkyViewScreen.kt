package com.orbitwatch.app.ui.passes

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.orbitwatch.app.data.PassRepository
import com.orbitwatch.app.data.local.SessionStore
import com.orbitwatch.app.data.remote.PassDto
import com.orbitwatch.app.sky.SkyMath
import com.orbitwatch.app.sky.SkySensor
import com.orbitwatch.app.ui.formatCompass
import com.orbitwatch.app.ui.formatCountdown
import com.orbitwatch.app.ui.theme.OrbitColors
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.roundToInt

@HiltViewModel
class SkyViewModel @Inject constructor(
    savedState: SavedStateHandle,
    repo: PassRepository,
    private val sensor: SkySensor,
    session: SessionStore,
) : ViewModel() {
    private val id: String = checkNotNull(savedState["id"]) { "pass id missing" }

    val pass: StateFlow<PassDto?> = flow { emit(repo.byId(id)) }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Live device orientation; the sensor is only registered while the screen is collecting. */
    val rotation: StateFlow<FloatArray?> = sensor.rotationMatrices()
        .map<FloatArray, FloatArray?> { it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(2_000), null)

    val sensorAvailable: Boolean get() = sensor.isAvailable

    private val _declination = MutableStateFlow(0.0)
    val declination: StateFlow<Double> = _declination.asStateFlow()

    init {
        viewModelScope.launch {
            session.currentLocation()?.let { _declination.value = sensor.declinationDeg(it.lat, it.lon) }
        }
    }
}

private const val H_FOV_DEG = 62.0

/**
 * "Point your phone at the sky": a pinhole-projected star-chart overlay driven by the rotation sensor.
 * It shows the horizon, the pass track and the satellite's current position, plus a hint on where to turn.
 * (It draws on a dark background rather than the camera feed, so it needs no camera permission.)
 */
@Composable
fun SkyViewScreen(onBack: () -> Unit, vm: SkyViewModel = hiltViewModel()) {
    val pass by vm.pass.collectAsStateWithLifecycle()
    val rotation by vm.rotation.collectAsStateWithLifecycle()
    val declination by vm.declination.collectAsStateWithLifecycle()

    var nowSec by remember { mutableLongStateOf(System.currentTimeMillis() / 1000) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000)
            nowSec = System.currentTimeMillis() / 1000
        }
    }

    val measurer = rememberTextMeasurer()
    val p = pass
    val basis = rotation?.let { SkyMath.basisFromRotationMatrix(it) }
    val target = p?.let { SkyMath.interpolate(it.track, nowSec) }

    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Brush.verticalGradient(listOf(Color(0xFF02030A), Color(0xFF0B1026), Color(0xFF16204A))))
            if (basis == null) return@Canvas
            val w = size.width
            val h = size.height

            // Compass azimuths are magnetic in the sensor frame; subtract declination to place true-azimuth targets.
            fun project(az: Double, el: Double): Offset? =
                SkyMath.project(SkyMath.direction(az - declination, el), basis, w, h, H_FOV_DEG)?.let { Offset(it.x, it.y) }

            val grid = Color(0x44FFFFFF)
            for (ring in listOf(0.0, 30.0, 60.0)) {
                var prev: Offset? = null
                for (az in 0..360 step 3) {
                    val pt = project(az.toDouble(), ring)
                    if (pt != null && prev != null) drawLine(if (ring == 0.0) Color(0x99FFFFFF) else grid, prev, pt, strokeWidth = if (ring == 0.0) 3f else 1.5f)
                    prev = pt
                }
            }
            val labelStyle = TextStyle(color = Color(0xFFCBD5E1), fontSize = 16.sp, fontWeight = FontWeight.Bold)
            for ((label, az) in listOf("N" to 0.0, "NE" to 45.0, "E" to 90.0, "SE" to 135.0, "S" to 180.0, "SW" to 225.0, "W" to 270.0, "NW" to 315.0)) {
                project(az, 3.0)?.let { drawText(measurer, label, topLeft = Offset(it.x - 8f, it.y - 22f), style = labelStyle) }
            }

            if (p != null) {
                for (i in 0 until p.track.size - 1) {
                    val a = p.track[i]
                    val b = p.track[i + 1]
                    val pa = project(a.az, a.el)
                    val pb = project(b.az, b.el)
                    if (pa != null && pb != null) {
                        drawLine(if (a.sunlit && b.sunlit) OrbitColors.Amber else OrbitColors.Shadow, pa, pb, strokeWidth = 6f)
                    }
                }
                p.track.firstOrNull()?.let { s -> project(s.az, s.el)?.let { drawCircle(OrbitColors.Excellent, 12f, it) } }
                p.track.lastOrNull()?.let { s -> project(s.az, s.el)?.let { drawCircle(Color(0xFFF87171), 12f, it) } }
            }
            target?.let { t ->
                project(t.az, t.el)?.let { pos ->
                    drawCircle(Color.White, 16f, pos, style = Stroke(width = 4f))
                    drawCircle(OrbitColors.Amber, 8f, pos)
                }
            }
            // Crosshair
            val c = Offset(w / 2f, h / 2f)
            drawLine(Color(0x88FFFFFF), Offset(c.x - 20f, c.y), Offset(c.x + 20f, c.y), strokeWidth = 2f)
            drawLine(Color(0x88FFFFFF), Offset(c.x, c.y - 20f), Offset(c.x, c.y + 20f), strokeWidth = 2f)
        }

        Column(Modifier.fillMaxSize().statusBarsPadding().padding(12.dp)) {
            Surface(shape = RoundedCornerShape(16.dp), color = Color(0xCC0B1026), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                        Text(p?.satelliteName ?: "Sky view", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                    when {
                        !vm.sensorAvailable -> Text("This device has no rotation sensor, so the live view is unavailable.", color = MaterialTheme.colorScheme.error)
                        basis == null -> Text("Reading sensors… hold the phone up to the sky.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        target == null || p == null -> Text("No track data for this pass.")
                        else -> {
                            val (camAz, camEl) = SkyMath.cameraAzEl(basis)
                            val trueCamAz = (camAz + declination + 360.0) % 360.0
                            val hint = SkyMath.pointingHint(trueCamAz, camEl, target.az, target.el)
                            Text(hint, style = MaterialTheme.typography.titleLarge, color = OrbitColors.Accent, fontWeight = FontWeight.Bold)
                            val status = when {
                                nowSec < p.aosEpochSec -> "Rises ${formatCountdown(p.aosEpochSec - nowSec)} in the ${formatCompass(p.aosAzimuthDeg)}"
                                nowSec <= p.losEpochSec -> "Overhead now · az ${target.az.roundToInt()}° el ${target.el.roundToInt()}°"
                                else -> "Pass finished"
                            }
                            Text(status, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}
