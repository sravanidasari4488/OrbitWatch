package com.orbitwatch.app.ui.passes

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.orbitwatch.app.data.PassRepository
import com.orbitwatch.app.data.remote.PassDto
import com.orbitwatch.app.ui.formatClock
import com.orbitwatch.app.ui.formatCompass
import com.orbitwatch.app.ui.formatDayLabel
import com.orbitwatch.app.ui.formatDuration
import com.orbitwatch.app.ui.scoreColor
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject
import kotlin.math.roundToInt

@HiltViewModel
class PassDetailViewModel @Inject constructor(savedState: SavedStateHandle, repo: PassRepository) : ViewModel() {
    private val id: String = checkNotNull(savedState["id"]) { "pass id missing" }

    /** The pass, or null while loading / if it has aged out of the cache. */
    val pass: StateFlow<PassDto?> = flow { emit(repo.byId(id)) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PassDetailScreen(onBack: () -> Unit, onOpenSky: (String) -> Unit, vm: PassDetailViewModel = hiltViewModel()) {
    val pass by vm.pass.collectAsStateWithLifecycle()
    val nowSec = System.currentTimeMillis() / 1000

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(pass?.satelliteName ?: "Pass") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
            )
        },
    ) { padding ->
        val p = pass
        if (p == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Scaffold
        }
        Column(
            Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ScoreHeader(p)
            SkyChartCard(p)
            TimesCard(p, nowSec)
            BreakdownCard(p)
            Button(onClick = { onOpenSky(p.id) }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Explore, contentDescription = null)
                Text("  Open live sky view")
            }
        }
    }
}

@Composable
private fun ScoreHeader(p: PassDto) {
    val color = scoreColor(p.score)
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(20.dp)) {
        Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(96.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val stroke = 12f
                    val arcSize = Size(size.width - stroke, size.height - stroke)
                    val topLeft = Offset(stroke / 2, stroke / 2)
                    drawArc(color.copy(alpha = 0.2f), 135f, 270f, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
                    drawArc(color, 135f, 270f * (p.score / 100f), false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
                }
                Text("${p.score}", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = color)
            }
            Column(Modifier.padding(start = 20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(p.rating, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = color)
                val summary = when {
                    p.score == 0 && p.reason.isNotBlank() -> p.reason
                    p.visibleSeconds > 0 -> "About ${formatDuration(p.visibleSeconds.toLong())} of naked-eye visibility"
                    else -> ""
                }
                if (summary.isNotBlank()) Text(summary, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (p.score > 0 && p.reason.isNotBlank()) Text(p.reason, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun SkyChartCard(p: PassDto) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Path across the sky", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (p.track.size >= 2) {
                SkyChart(p.track)
                Text(
                    "Green = rises · red = sets · ring = highest point · gold = sunlit, grey = in Earth's shadow",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text("No path data cached for this pass.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun TimesCard(p: PassDto, nowSec: Long) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(formatDayLabel(p.aosEpochSec, nowSec), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            DetailRow("Rises", "${formatClock(p.aosEpochSec)} · ${formatCompass(p.aosAzimuthDeg)} (${p.aosAzimuthDeg.roundToInt()}°)")
            DetailRow("Highest", "${formatClock(p.tcaEpochSec)} · ${p.maxElevationDeg.roundToInt()}° up, ${formatCompass(p.tcaAzimuthDeg)}")
            DetailRow("Sets", "${formatClock(p.losEpochSec)} · ${formatCompass(p.losAzimuthDeg)} (${p.losAzimuthDeg.roundToInt()}°)")
            DetailRow("Duration", formatDuration(p.durationSec))
            p.magnitude?.let { DetailRow("Brightness", "magnitude %.1f (lower is brighter)".format(it)) }
            DetailRow("Sun at peak", "${p.sunElevationDeg.roundToInt()}° ${if (p.sunElevationDeg < -6) "(dark enough)" else "(too bright)"}")
            p.cloudCoverPercent?.let { DetailRow("Cloud cover", "$it%") }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun BreakdownCard(p: PassDto) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Why this score", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            BarRow("Brightness", p.breakdown.brightness)
            BarRow("Height in sky", p.breakdown.elevation)
            BarRow("Time visible", p.breakdown.duration)
            BarRow("Sky darkness", p.breakdown.darkness)
            BarRow("Clear sky", p.breakdown.cloud)
            Spacer(Modifier.height(2.dp))
        }
    }
}

@Composable
private fun BarRow(label: String, value: Double) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text("${(value * 100).roundToInt()}%", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LinearProgressIndicator(
            progress = { value.toFloat().coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().height(6.dp),
            color = Color(0xFF5EEAD4),
            trackColor = Color(0x33FFFFFF),
        )
    }
}
