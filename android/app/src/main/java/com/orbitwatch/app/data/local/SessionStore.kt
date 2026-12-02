package com.orbitwatch.app.data.local

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dataStore by preferencesDataStore(name = "orbitwatch_session")

data class Tokens(val access: String, val refresh: String)

data class SavedLocation(val lat: Double, val lon: Double, val isManual: Boolean)

/** Persisted session + user settings (tokens, onboarding choice, location, alert preference). */
@Singleton
class SessionStore @Inject constructor(@ApplicationContext private val context: Context) {
    private object Keys {
        val ACCESS = stringPreferencesKey("access_token")
        val REFRESH = stringPreferencesKey("refresh_token")
        val EMAIL = stringPreferencesKey("email")
        val ONBOARDED = booleanPreferencesKey("onboarded")
        val LAT = doublePreferencesKey("lat")
        val LON = doublePreferencesKey("lon")
        val MANUAL_LOCATION = booleanPreferencesKey("manual_location")
        val ALERTS = booleanPreferencesKey("alerts_enabled")
        val LAST_REFRESH = longPreferencesKey("last_refresh")
    }

    private val store get() = context.dataStore

    val email: Flow<String?> = store.data.map { it[Keys.EMAIL] }
    val isLoggedIn: Flow<Boolean> = store.data.map { it[Keys.ACCESS] != null }
    val onboarded: Flow<Boolean> = store.data.map { it[Keys.ONBOARDED] ?: false }
    val alertsEnabled: Flow<Boolean> = store.data.map { it[Keys.ALERTS] ?: false }
    val lastRefreshEpochSec: Flow<Long?> = store.data.map { it[Keys.LAST_REFRESH] }
    val location: Flow<SavedLocation?> = store.data.map { it.toLocation() }

    suspend fun tokens(): Tokens? {
        val p = store.data.first()
        val a = p[Keys.ACCESS]
        val r = p[Keys.REFRESH]
        return if (a != null && r != null) Tokens(a, r) else null
    }

    suspend fun currentLocation(): SavedLocation? = store.data.first().toLocation()

    suspend fun saveSession(tokens: Tokens, email: String) = store.edit {
        it[Keys.ACCESS] = tokens.access
        it[Keys.REFRESH] = tokens.refresh
        it[Keys.EMAIL] = email
        it[Keys.ONBOARDED] = true
    }

    suspend fun updateTokens(tokens: Tokens) = store.edit {
        it[Keys.ACCESS] = tokens.access
        it[Keys.REFRESH] = tokens.refresh
    }

    /** Signs out but remembers that onboarding is done, so the user lands in guest mode rather than the login form. */
    suspend fun clearSession() = store.edit {
        it.remove(Keys.ACCESS)
        it.remove(Keys.REFRESH)
        it.remove(Keys.EMAIL)
    }

    suspend fun continueAsGuest() = store.edit { it[Keys.ONBOARDED] = true }

    suspend fun saveLocation(lat: Double, lon: Double, manual: Boolean) = store.edit {
        it[Keys.LAT] = lat
        it[Keys.LON] = lon
        it[Keys.MANUAL_LOCATION] = manual
    }

    suspend fun useAutomaticLocation() = store.edit { it[Keys.MANUAL_LOCATION] = false }

    suspend fun setAlertsEnabled(enabled: Boolean) = store.edit { it[Keys.ALERTS] = enabled }

    suspend fun markRefreshed(epochSec: Long) = store.edit { it[Keys.LAST_REFRESH] = epochSec }

    private fun Preferences.toLocation(): SavedLocation? {
        val lat = this[Keys.LAT] ?: return null
        val lon = this[Keys.LON] ?: return null
        return SavedLocation(lat, lon, this[Keys.MANUAL_LOCATION] ?: false)
    }
}
