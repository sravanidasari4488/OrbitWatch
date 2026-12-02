package com.orbitwatch.app.ui.watchlist

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.orbitwatch.app.data.PassRepository
import com.orbitwatch.app.data.WatchlistRepository
import com.orbitwatch.app.data.local.SessionStore
import com.orbitwatch.app.data.remote.SatelliteDto
import com.orbitwatch.app.data.toUserMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class WatchlistUiState(
    val watched: List<SatelliteDto> = emptyList(),
    val results: List<SatelliteDto> = emptyList(),
    val query: String = "",
    val loading: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class WatchlistViewModel @Inject constructor(
    private val repo: WatchlistRepository,
    private val passes: PassRepository,
    session: SessionStore,
) : ViewModel() {
    private val sessionStore = session
    val loggedIn: StateFlow<Boolean> = session.isLoggedIn.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val _state = MutableStateFlow(WatchlistUiState())
    val state: StateFlow<WatchlistUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            // Re-load whenever the user signs in or out.
            sessionStore.isLoggedIn.collect { if (it) load() else _state.update { s -> s.copy(watched = emptyList()) } }
        }
        search()
    }

    private fun load() = viewModelScope.launch {
        _state.update { it.copy(loading = true, error = null) }
        try {
            _state.update { it.copy(watched = repo.load(), loading = false) }
        } catch (e: Exception) {
            _state.update { it.copy(loading = false, error = e.toUserMessage()) }
        }
    }

    fun onQuery(q: String) = _state.update { it.copy(query = q) }

    fun search() = viewModelScope.launch {
        try {
            _state.update { it.copy(results = repo.search(it.query), error = null) }
        } catch (e: Exception) {
            _state.update { it.copy(error = e.toUserMessage()) }
        }
    }

    fun add(sat: SatelliteDto) = viewModelScope.launch {
        try {
            _state.update { it.copy(watched = repo.add(sat.noradId), error = null) }
            refreshPasses()
        } catch (e: Exception) {
            _state.update { it.copy(error = e.toUserMessage()) }
        }
    }

    fun remove(sat: SatelliteDto) = viewModelScope.launch {
        try {
            repo.remove(sat.noradId)
            _state.update { s -> s.copy(watched = s.watched.filterNot { it.noradId == sat.noradId }, error = null) }
            refreshPasses()
        } catch (e: Exception) {
            _state.update { it.copy(error = e.toUserMessage()) }
        }
    }

    /** The server builds the pass list from the watchlist, so re-fetch after any change. */
    private suspend fun refreshPasses() {
        runCatching { passes.refresh() }
    }
}

@Composable
fun WatchlistScreen(onSignIn: () -> Unit, vm: WatchlistViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val loggedIn by vm.loggedIn.collectAsStateWithLifecycle()
    val watchedIds = state.watched.map { it.noradId }.toSet()

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { Text("Watchlist", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold) }

        if (!loggedIn) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Sign in to follow satellites", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Your watchlist decides which satellites show up in Passes and trigger alerts. Until then you'll see the ISS, Tiangong and Hubble.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(onClick = onSignIn) { Text("Sign in or create account") }
                    }
                }
            }
        } else {
            item { Text("Following", style = MaterialTheme.typography.titleMedium) }
            if (state.watched.isEmpty() && !state.loading) {
                item { Text("Nothing yet - search below and tap + to follow a satellite.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            items(state.watched, key = { "w${it.noradId}" }) { sat ->
                SatelliteRow(sat, trailing = {
                    IconButton(onClick = { vm.remove(sat) }) { Icon(Icons.Default.Delete, contentDescription = "Remove ${sat.name}") }
                })
            }
        }

        item {
            OutlinedTextField(
                value = state.query,
                onValueChange = vm::onQuery,
                label = { Text("Find a satellite (e.g. ISS, Hubble)") },
                singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { vm.search() }),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        state.error?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
        if (state.loading) item { CircularProgressIndicator() }
        items(state.results, key = { "r${it.noradId}" }) { sat ->
            SatelliteRow(sat, trailing = {
                if (loggedIn && sat.noradId !in watchedIds) {
                    IconButton(onClick = { vm.add(sat) }) { Icon(Icons.Default.Add, contentDescription = "Follow ${sat.name}") }
                }
            })
        }
    }
}

@Composable
private fun SatelliteRow(sat: SatelliteDto, trailing: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(14.dp)) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(sat.name, fontWeight = FontWeight.SemiBold)
                Text("NORAD ${sat.noradId} · ${sat.category}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            trailing()
        }
    }
}
