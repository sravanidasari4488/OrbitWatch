package com.orbitwatch.app.ui.passes

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.orbitwatch.app.data.LocationProvider
import com.orbitwatch.app.data.PassRepository
import com.orbitwatch.app.data.local.SessionStore
import com.orbitwatch.app.data.remote.PassDto
import com.orbitwatch.app.data.toUserMessage
import com.orbitwatch.app.ui.formatClock
import com.orbitwatch.app.ui.formatCompass
import com.orbitwatch.app.ui.formatCountdown
import com.orbitwatch.app.ui.formatDayLabel
import com.orbitwatch.app.ui.scoreColor
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.roundToInt

data class PassesUiState(
    val refreshing: Boolean = false,
    val error: String? = null,
    val onlyVisible: Boolean = false,
    val needsLocation: Boolean = false,
)

@HiltViewModel
class PassesViewModel @Inject constructor(
    private val repository: PassRepository,
    private val location: LocationProvider,
    session: SessionStore,
) : ViewModel() {
    private val _ui = MutableStateFlow(PassesUiState())
    val ui: StateFlow<PassesUiState> = _ui.asStateFlow()

    val passes: StateFlow<List<PassDto>> = repository.observeUpcoming()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val lastRefresh: StateFlow<Long?> = session.lastRefreshEpochSec
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        refresh()
    }

    fun setOnlyVisible(value: Boolean) = _ui.update { it.copy(onlyVisible = value) }

    fun refresh() {
        if (_ui.value.refreshing) return
        _ui.update { it.copy(refreshing = true, error = null) }
        viewModelScope.launch {
            val loc = location.resolve()
            if (loc == null) {
                _ui.update { it.copy(refreshing = false, needsLocation = true) }
                return@launch
            }
            try {
                repository.refresh()
                _ui.update { it.copy(refreshing = false, needsLocation = false) }
            } catch (e: Exception) {
                // The cached passes stay on screen; we only add a banner.
                _ui.update { it.copy(refreshing = false, needsLocation = false, error = e.toUserMessage()) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PassesScreen(onOpenPass: (String) -> Unit, vm: PassesViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val all by vm.passes.collectAsStateWithLifecycle()
    val lastRefresh by vm.lastRefresh.collectAsStateWithLifecycle()

    // Re-evaluate "upcoming" and countdowns every 30 s without hitting the network.
    var now by androidx.compose.runtime.remember { androidx.compose.runtime.mutableLongStateOf(System.currentTimeMillis() / 1000) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            now = System.currentTimeMillis() / 1000
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { vm.refresh() }
    LaunchedEffect(ui.needsLocation) {
        if (ui.needsLocation) {
            permission.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
        }
    }

    val shown = all.filter { it.losEpochSec > now && (!ui.onlyVisible || it.score > 0) }

    PullToRefreshBox(isRefreshing = ui.refreshing, onRefresh = vm::refresh, modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text("Upcoming passes", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                val sub = lastRefresh?.let { "Updated ${formatClock(it)} · pull down to refresh" } ?: "Pull down to refresh"
                Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !ui.onlyVisible, onClick = { vm.setOnlyVisible(false) }, label = { Text("All passes") })
                    FilterChip(selected = ui.onlyVisible, onClick = { vm.setOnlyVisible(true) }, label = { Text("Visible only") })
                }
            }
            ui.error?.let { msg ->
                item {
                    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.error.copy(alpha = 0.15f)) {
                        Text(
                            if (all.isNotEmpty()) "$msg. Showing saved predictions." else msg,
                            modifier = Modifier.padding(12.dp), color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
            if (ui.needsLocation) {
                item {
                    EmptyState(
                        "We need your location",
                        "Pass times depend on where you are. Allow location access, or enter coordinates in Settings.",
                        action = "Allow location",
                        onAction = {
                            permission.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
                        },
                    )
                }
            } else if (shown.isEmpty() && !ui.refreshing) {
                item {
                    EmptyState(
                        if (ui.onlyVisible) "No visible passes yet" else "No passes in the next 3 days",
                        if (ui.onlyVisible) "Try \"All passes\" - satellites also cross in daylight or Earth's shadow, when they can't be seen."
                        else "Pull down to refresh, or add satellites to your watchlist.",
                    )
                }
            }
            items(shown, key = { it.id }) { pass -> PassCard(pass, now) { onOpenPass(pass.id) } }
        }
    }
}

@Composable
private fun EmptyState(title: String, body: String, action: String? = null, onAction: () -> Unit = {}) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(body, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (action != null) TextButton(onClick = onAction) { Text(action) }
        }
    }
}

@Composable
fun ScoreBadge(score: Int, modifier: Modifier = Modifier) {
    val color = scoreColor(score)
    Box(
        modifier
            .size(52.dp)
            .clip(CircleShape)
            .then(Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Surface(shape = CircleShape, color = color.copy(alpha = 0.18f), border = BorderStroke(2.dp, color), modifier = Modifier.fillMaxSize()) {
            Box(contentAlignment = Alignment.Center) {
                Text(if (score > 0) "$score" else "-", color = color, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            }
        }
    }
}

@Composable
private fun PassCard(pass: PassDto, nowSec: Long, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            ScoreBadge(pass.score)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(pass.satelliteName, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
                Text(
                    "${formatDayLabel(pass.aosEpochSec, nowSec)} · ${formatClock(pass.aosEpochSec)} - ${formatClock(pass.losEpochSec)}" +
                        "  (${formatCountdown(pass.aosEpochSec - nowSec)})",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val mag = pass.magnitude?.let { " · mag %.1f".format(it) } ?: ""
                Text(
                    "Max ${pass.maxElevationDeg.roundToInt()}° · ${formatCompass(pass.aosAzimuthDeg)} → ${formatCompass(pass.losAzimuthDeg)}$mag",
                    style = MaterialTheme.typography.bodySmall,
                )
                if (pass.score > 0) {
                    val cloud = pass.cloudCoverPercent?.let { " · $it% cloud" } ?: ""
                    Text("${pass.rating}$cloud", style = MaterialTheme.typography.labelMedium, color = scoreColor(pass.score))
                } else if (pass.reason.isNotBlank()) {
                    Text(pass.reason, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
