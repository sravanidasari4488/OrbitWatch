package com.orbitwatch.app.ui.settings

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.orbitwatch.app.data.AuthRepository
import com.orbitwatch.app.data.LocationProvider
import com.orbitwatch.app.data.PassRepository
import com.orbitwatch.app.data.local.SavedLocation
import com.orbitwatch.app.data.local.SessionStore
import com.orbitwatch.app.notifications.AlertsManager
import com.orbitwatch.app.notifications.PushRegistrar
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SettingsUiState(
    val email: String? = null,
    val loggedIn: Boolean = false,
    val location: SavedLocation? = null,
    val alertsEnabled: Boolean = false,
)

/** Validates user-entered coordinates. Returns (lat, lon) or an error message. */
fun parseCoordinates(latText: String, lonText: String): Result<Pair<Double, Double>> {
    val lat = latText.trim().toDoubleOrNull() ?: return Result.failure(IllegalArgumentException("Latitude must be a number"))
    val lon = lonText.trim().toDoubleOrNull() ?: return Result.failure(IllegalArgumentException("Longitude must be a number"))
    if (lat !in -90.0..90.0) return Result.failure(IllegalArgumentException("Latitude must be between -90 and 90"))
    if (lon !in -180.0..180.0) return Result.failure(IllegalArgumentException("Longitude must be between -180 and 180"))
    return Result.success(lat to lon)
}

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val session: SessionStore,
    private val auth: AuthRepository,
    private val locationProvider: LocationProvider,
    private val alerts: AlertsManager,
    private val push: PushRegistrar,
    private val passes: PassRepository,
) : ViewModel() {
    val state: StateFlow<SettingsUiState> = combine(
        session.email, session.isLoggedIn, session.location, session.alertsEnabled,
    ) { email, loggedIn, location, alertsOn ->
        SettingsUiState(email, loggedIn, location, alertsOn)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState())

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    fun logout() {
        viewModelScope.launch { auth.logout() }
    }

    fun saveManualLocation(latText: String, lonText: String) {
        parseCoordinates(latText, lonText).fold(
            onSuccess = { (lat, lon) ->
                viewModelScope.launch {
                    session.saveLocation(lat, lon, manual = true)
                    _message.value = "Location saved"
                    runCatching { passes.refresh() }
                }
            },
            onFailure = { _message.value = it.message },
        )
    }

    fun useDeviceLocation() {
        viewModelScope.launch {
            session.useAutomaticLocation()
            val loc = locationProvider.resolve()
            _message.value = if (loc != null && !loc.isManual) "Using your device location" else "Could not get a GPS fix - check location permission"
            runCatching { passes.refresh() }
        }
    }

    fun setAlerts(enabled: Boolean) {
        viewModelScope.launch {
            session.setAlertsEnabled(enabled)
            if (enabled) {
                alerts.enable()
                // Server-side push is optional (needs Firebase + an account); failures never block on-device alerts.
                runCatching { push.sync() }
            } else {
                alerts.disable()
            }
        }
    }

    fun notificationsBlocked() {
        _message.value = "Notifications are blocked for OrbitWatch. Allow them in system settings to get pass alerts."
    }

    fun clearMessage() {
        _message.value = null
    }
}

@Composable
fun SettingsScreen(onSignIn: () -> Unit, vm: SettingsViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()

    var latText by remember(state.location) { mutableStateOf(state.location?.lat?.let { "%.4f".format(it) } ?: "") }
    var lonText by remember(state.location) { mutableStateOf(state.location?.lon?.let { "%.4f".format(it) } ?: "") }

    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.setAlerts(true) else vm.notificationsBlocked()
    }
    val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        vm.useDeviceLocation()
    }

    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Settings", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)

        SectionCard("Account") {
            if (state.loggedIn) {
                Text("Signed in as ${state.email ?: "your account"}")
                OutlinedButton(onClick = vm::logout) { Text("Sign out") }
            } else {
                Text("You're using OrbitWatch as a guest.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = onSignIn) { Text("Sign in or create account") }
            }
        }

        SectionCard("Location") {
            val loc = state.location
            Text(
                if (loc == null) "No location yet" else "%.4f, %.4f (%s)".format(loc.lat, loc.lon, if (loc.isManual) "manual" else "device"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = latText, onValueChange = { latText = it }, label = { Text("Latitude") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = lonText, onValueChange = { lonText = it }, label = { Text("Longitude") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.saveManualLocation(latText, lonText) }) { Text("Use these") }
                OutlinedButton(onClick = {
                    locationPermission.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
                }) { Text("Use GPS") }
            }
        }

        SectionCard("Pass alerts") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f)) {
                    Text("Notify me before good passes", fontWeight = FontWeight.Medium)
                    Text(
                        "A heads-up ~10 minutes before a pass scoring 60 or more.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = state.alertsEnabled,
                    onCheckedChange = { enable ->
                        if (enable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            vm.setAlerts(enable)
                        }
                    },
                )
            }
            if (state.loggedIn) {
                Text(
                    "Signed-in devices also receive server-sent alerts (including aurora) when push is configured.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        message?.let { msg ->
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant), shape = RoundedCornerShape(12.dp)) {
                Row(Modifier.padding(12.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(msg, Modifier.weight(1f))
                    OutlinedButton(onClick = vm::clearMessage) { Text("OK") }
                }
            }
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}
