package com.goingdark.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Everything Going Dark must remember across reboot / force-close / Shizuku death. */
data class SavedSnapshot(
    val wifi: Boolean,
    val data: Boolean,
    /** Radio power per subscription id at the moment we went offline. */
    val radio: Map<Int, Boolean>,
) {
    fun describe(): String {
        val radioText = if (radio.isEmpty()) {
            "unknown"
        } else {
            radio.entries.sortedBy { it.key }
                .joinToString(", ") { (sub, on) -> "SIM $sub ${if (on) "on" else "off"}" }
        }
        return "Wi-Fi ${onOff(wifi)}, mobile data ${onOff(data)}, radio $radioText"
    }

    private fun onOff(v: Boolean) = if (v) "on" else "off"
}

data class PersistedState(
    /** True only after a fully verified offline transition. Drives the switch. */
    val intendedOffline: Boolean = false,
    /** Snapshot taken before going offline; null once a restore fully succeeded. */
    val snapshot: SavedSnapshot? = null,
    val logLines: List<String> = emptyList(),
    /** Last radio signature that verifiably worked, for the debug screen. */
    val lastRadioSignature: String? = null,
    /** Epoch millis of the last update check (24h auto-check throttle). */
    val lastUpdateCheckAt: Long = 0L,
    /** Update key (versionCode or versionName) the user chose to skip. */
    val dismissedUpdateKey: String? = null,
    /** Epoch millis when Going Dark should automatically restore online, or 0 for manual. */
    val offlineUntilMillis: Long = 0L,
    /** True after the user has confirmed the Go Offline warning sheet at least once. */
    val offlineWarningAcknowledged: Boolean = false,
) {
    /** A failed or interrupted transition still has restorable settings. */
    val recoveryPending: Boolean get() = snapshot != null && !intendedOffline
}

class StateStore(private val appContext: Context) {

    private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = PREFS_NAME)

    private val store: DataStore<Preferences> get() = appContext.dataStore

    val state: Flow<PersistedState> = store.data
        .catch { e ->
            if (e is IOException) emit(androidx.datastore.preferences.core.emptyPreferences())
            else throw e
        }
        .map { prefs ->
            PersistedState(
                intendedOffline = prefs[KEY_INTENDED_OFFLINE] ?: false,
                snapshot = parseSnapshot(
                    has = prefs[KEY_HAS_SNAPSHOT] ?: false,
                    wifi = prefs[KEY_SAVED_WIFI],
                    data = prefs[KEY_SAVED_DATA],
                    radio = prefs[KEY_SAVED_RADIO],
                ),
                logLines = (prefs[KEY_LOG] ?: "").lineSequence().filter { it.isNotEmpty() }.toList(),
                lastRadioSignature = prefs[KEY_LAST_RADIO_SIGNATURE],
                lastUpdateCheckAt = prefs[KEY_LAST_UPDATE_CHECK_AT] ?: 0L,
                dismissedUpdateKey = prefs[KEY_DISMISSED_UPDATE],
                offlineUntilMillis = prefs[KEY_OFFLINE_UNTIL] ?: 0L,
                offlineWarningAcknowledged = prefs[KEY_OFFLINE_WARNING_ACK] ?: false,
            )
        }

    suspend fun setIntendedOffline(value: Boolean) {
        store.edit { it[KEY_INTENDED_OFFLINE] = value }
    }

    suspend fun saveSnapshot(snapshot: SavedSnapshot) {
        store.edit { prefs ->
            prefs[KEY_HAS_SNAPSHOT] = true
            prefs[KEY_SAVED_WIFI] = snapshot.wifi
            prefs[KEY_SAVED_DATA] = snapshot.data
            prefs[KEY_SAVED_RADIO] = snapshot.radio.entries
                .sortedBy { it.key }
                .joinToString(",") { "${it.key}=${it.value}" }
        }
    }

    suspend fun clearSnapshot() {
        store.edit { prefs ->
            prefs[KEY_INTENDED_OFFLINE] = false
            prefs[KEY_HAS_SNAPSHOT] = false
            prefs.remove(KEY_SAVED_WIFI)
            prefs.remove(KEY_SAVED_DATA)
            prefs.remove(KEY_SAVED_RADIO)
            prefs.remove(KEY_OFFLINE_UNTIL)
        }
    }

    suspend fun setOfflineUntil(epochMillis: Long) {
        store.edit { prefs ->
            if (epochMillis > 0L) {
                prefs[KEY_OFFLINE_UNTIL] = epochMillis
            } else {
                prefs.remove(KEY_OFFLINE_UNTIL)
            }
        }
    }

    suspend fun acknowledgeOfflineWarning() {
        store.edit { it[KEY_OFFLINE_WARNING_ACK] = true }
    }

    suspend fun appendLog(message: String) {
        val stamp = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date())
        store.edit { prefs ->
            val existing = prefs[KEY_LOG] ?: ""
            val lines = existing.lineSequence().filter { it.isNotEmpty() }.toMutableList()
            lines.add("[$stamp] $message")
            // Keep the log bounded so DataStore never grows without limit.
            val trimmed = if (lines.size > MAX_LOG_LINES) {
                lines.subList(lines.size - MAX_LOG_LINES, lines.size)
            } else {
                lines
            }
            prefs[KEY_LOG] = trimmed.joinToString("\n")
        }
    }

    suspend fun clearLog() {
        store.edit { it[KEY_LOG] = "" }
    }

    suspend fun setLastRadioSignature(signature: String) {
        store.edit { it[KEY_LAST_RADIO_SIGNATURE] = signature }
    }

    suspend fun setLastUpdateCheckAt(epochMillis: Long) {
        store.edit { it[KEY_LAST_UPDATE_CHECK_AT] = epochMillis }
    }

    suspend fun setDismissedUpdate(key: String) {
        store.edit { it[KEY_DISMISSED_UPDATE] = key }
    }

    private fun parseSnapshot(
        has: Boolean,
        wifi: Boolean?,
        data: Boolean?,
        radio: String?,
    ): SavedSnapshot? {
        if (!has || wifi == null || data == null) return null
        val radioMap = mutableMapOf<Int, Boolean>()
        radio?.split(",")?.forEach { part ->
            val bits = part.trim().split("=")
            val sub = bits.getOrNull(0)?.trim()?.toIntOrNull()
            val on = bits.getOrNull(1)?.trim()?.toBooleanStrictOrNull()
            if (sub != null && on != null) radioMap[sub] = on
        }
        return SavedSnapshot(wifi = wifi, data = data, radio = radioMap)
    }

    private companion object {
        const val PREFS_NAME = "going_dark"
        const val MAX_LOG_LINES = 400

        val KEY_INTENDED_OFFLINE = booleanPreferencesKey("intended_offline")
        val KEY_HAS_SNAPSHOT = booleanPreferencesKey("has_snapshot")
        val KEY_SAVED_WIFI = booleanPreferencesKey("saved_wifi")
        val KEY_SAVED_DATA = booleanPreferencesKey("saved_data")
        val KEY_SAVED_RADIO = stringPreferencesKey("saved_radio")
        val KEY_LOG = stringPreferencesKey("log_text")
        val KEY_LAST_RADIO_SIGNATURE = stringPreferencesKey("last_radio_signature")
        val KEY_LAST_UPDATE_CHECK_AT = longPreferencesKey("last_update_check_at")
        val KEY_DISMISSED_UPDATE = stringPreferencesKey("dismissed_update_key")
        val KEY_OFFLINE_UNTIL = longPreferencesKey("offline_until_millis")
        val KEY_OFFLINE_WARNING_ACK = booleanPreferencesKey("offline_warning_ack")
    }
}
