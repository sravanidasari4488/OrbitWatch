package com.orbitwatch.app.ui.weather

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil.compose.AsyncImage
import com.orbitwatch.app.data.SpaceWeatherRepository
import com.orbitwatch.app.data.local.SessionStore
import com.orbitwatch.app.data.remote.ApodDto
import com.orbitwatch.app.data.remote.SpaceWeatherResponse
import com.orbitwatch.app.data.toUserMessage
import com.orbitwatch.app.ui.formatClock
import com.orbitwatch.app.ui.formatDayLabel
import com.orbitwatch.app.ui.theme.OrbitColors
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class WeatherUiState(
    val summary: SpaceWeatherResponse? = null,
    val apod: ApodDto? = null,
    val loading: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class SpaceWeatherViewModel @Inject constructor(
    private val repo: SpaceWeatherRepository,
    private val session: SessionStore,
) : ViewModel() {
    private val _state = MutableStateFlow(WeatherUiState())
    val state: StateFlow<WeatherUiState> = _state.asStateFlow()

    init {
        load()
    }

    fun load() {
        if (_state.value.loading) return
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            val lat = session.currentLocation()?.lat
            try {
                // The two calls are independent, so run them in parallel; the APOD is a nice-to-have.
                coroutineScope {
                    val summary = async { repo.summary(lat) }
                    val apod = async { runCatching { repo.apod() }.getOrNull() }
                    _state.update { it.copy(summary = summary.await(), apod = apod.await(), loading = false) }
                }
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, error = e.toUserMessage()) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpaceWeatherScreen(vm: SpaceWeatherViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val now = System.currentTimeMillis() / 1000

    PullToRefreshBox(isRefreshing = state.loading, onRefresh = vm::load, modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { Text("Space weather", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold) }
            state.error?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
            val s = state.summary
            if (s == null) {
                if (state.loading) item { CircularProgressIndicator() }
                return@LazyColumn
            }
            item {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = if (s.auroraLikely) Color3(0xFF0F3D2E) else MaterialTheme.colorScheme.surface,
                    ),
                    shape = RoundedCornerShape(20.dp),
                ) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            if (s.auroraLikely) "🌌 Aurora possible tonight" else "Aurora outlook",
                            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                            color = if (s.auroraLikely) OrbitColors.Excellent else MaterialTheme.colorScheme.onSurface,
                        )
                        Text(s.auroraNote, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        s.minKpForAurora?.let {
                            if (it <= 9.0) Text("Typically needs about Kp ${"%.0f".format(it)} at your latitude.", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            item { Text("Geomagnetic storms (last 3 days)", style = MaterialTheme.typography.titleMedium) }
            if (s.storms.isEmpty()) item { Text("None recorded.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(s.storms, key = { it.id }) { storm ->
                InfoRow(
                    title = "${storm.gScale} · Kp ${"%.1f".format(storm.maxKp)}",
                    subtitle = "${formatDayLabel(storm.startTimeEpochSec, now)} ${formatClock(storm.startTimeEpochSec)}",
                )
            }
            item { Text("Solar flares", style = MaterialTheme.typography.titleMedium) }
            if (s.flares.isEmpty()) item { Text("None recorded.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(s.flares, key = { it.id }) { flare ->
                InfoRow(
                    title = "Class ${flare.classType}",
                    subtitle = "${formatDayLabel(flare.beginTimeEpochSec, now)} ${formatClock(flare.beginTimeEpochSec)}" +
                        (flare.sourceLocation?.let { " · region $it" } ?: ""),
                )
            }
            state.apod?.let { apod ->
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(20.dp)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("NASA picture of the day", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(apod.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            if (apod.mediaType == "image") {
                                AsyncImage(
                                    model = apod.url, contentDescription = apod.title, contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxWidth().height(200.dp).clip(RoundedCornerShape(12.dp)),
                                )
                            }
                            Text(apod.explanation, maxLines = 6, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            apod.copyright?.let { Text("© $it", style = MaterialTheme.typography.labelSmall) }
                        }
                    }
                }
            }
        }
    }
}

private fun Color3(argb: Long) = androidx.compose.ui.graphics.Color(argb)

@Composable
private fun InfoRow(title: String, subtitle: String) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(14.dp)) {
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
    }
}
