package com.example.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.model.AppLocaleOption
import com.example.domain.model.CapabilityMode
import com.example.domain.model.RescueOutcomeType
import com.example.domain.model.RescueRunRecord
import com.example.domain.model.UserSymptom
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.tvRescueDataStore by preferencesDataStore(name = "tv_rescue_prefs")

data class StoredPreferences(
    val locale: AppLocaleOption = AppLocaleOption.SYSTEM,
    val reduceMotion: Boolean = false,
    val largeTextMode: Boolean = false,
    val soundMuted: Boolean = false,
    val history: List<RescueRunRecord> = emptyList(),
    val accessibilityDisclosureAccepted: Boolean = false,
    val allowedAppPackages: Set<String> = emptySet(),
)

class LocalPreferencesRepository(private val context: Context) {

    private object Keys {
        val LOCALE = stringPreferencesKey("locale_option")
        val REDUCE_MOTION = booleanPreferencesKey("reduce_motion")
        val LARGE_TEXT_MODE = booleanPreferencesKey("large_text_mode")
        val SOUND_MUTED = booleanPreferencesKey("sound_muted")
        val HISTORY_BLOB = stringPreferencesKey("rescue_history_records")
        val ACCESSIBILITY_DISCLOSURE_ACCEPTED = booleanPreferencesKey("accessibility_disclosure_accepted")
        val ALLOWED_APP_PACKAGES = stringSetPreferencesKey("allowed_app_packages")
    }

    val preferencesFlow: Flow<StoredPreferences> = context.tvRescueDataStore.data.map { prefs ->
        val locale = prefs[Keys.LOCALE]?.let { runCatching { AppLocaleOption.valueOf(it) }.getOrNull() }
            ?: AppLocaleOption.SYSTEM
        val reduceMotion = prefs[Keys.REDUCE_MOTION] ?: false
        val largeTextMode = prefs[Keys.LARGE_TEXT_MODE] ?: false
        val soundMuted = prefs[Keys.SOUND_MUTED] ?: false
        val history = decodeHistory(prefs[Keys.HISTORY_BLOB].orEmpty())
        val disclosureAccepted = prefs[Keys.ACCESSIBILITY_DISCLOSURE_ACCEPTED] ?: false
        val allowedPackages = prefs[Keys.ALLOWED_APP_PACKAGES] ?: emptySet()
        StoredPreferences(
            locale = locale,
            reduceMotion = reduceMotion,
            largeTextMode = largeTextMode,
            soundMuted = soundMuted,
            history = history,
            accessibilityDisclosureAccepted = disclosureAccepted,
            allowedAppPackages = allowedPackages,
        )
    }

    suspend fun setLocale(locale: AppLocaleOption) {
        context.tvRescueDataStore.edit { prefs ->
            prefs[Keys.LOCALE] = locale.name
        }
    }

    suspend fun setReduceMotion(enabled: Boolean) {
        context.tvRescueDataStore.edit { prefs ->
            prefs[Keys.REDUCE_MOTION] = enabled
        }
    }

    suspend fun setLargeTextMode(enabled: Boolean) {
        context.tvRescueDataStore.edit { prefs ->
            prefs[Keys.LARGE_TEXT_MODE] = enabled
        }
    }

    suspend fun setSoundMuted(muted: Boolean) {
        context.tvRescueDataStore.edit { prefs ->
            prefs[Keys.SOUND_MUTED] = muted
        }
    }

    suspend fun setAccessibilityDisclosureAccepted(accepted: Boolean) {
        context.tvRescueDataStore.edit { prefs ->
            prefs[Keys.ACCESSIBILITY_DISCLOSURE_ACCEPTED] = accepted
        }
    }

    suspend fun setAppAllowed(packageName: String, allowed: Boolean) {
        context.tvRescueDataStore.edit { prefs ->
            val current = prefs[Keys.ALLOWED_APP_PACKAGES]?.toMutableSet() ?: mutableSetOf()
            if (allowed) {
                current.add(packageName)
            } else {
                current.remove(packageName)
            }
            prefs[Keys.ALLOWED_APP_PACKAGES] = current
        }
    }

    internal suspend fun resetForTesting() {
        context.tvRescueDataStore.edit { it.clear() }
    }

    suspend fun recordRescueRun(record: RescueRunRecord) {
        context.tvRescueDataStore.edit { prefs ->
            val current = decodeHistory(prefs[Keys.HISTORY_BLOB].orEmpty())
                .filterNot { it.id == record.id }
            val updated = (listOf(record) + current).take(20)
            prefs[Keys.HISTORY_BLOB] = encodeHistory(updated)
        }
    }

    suspend fun clearHistory() {
        context.tvRescueDataStore.edit { prefs ->
            prefs[Keys.HISTORY_BLOB] = ""
        }
    }

    private fun encodeHistory(records: List<RescueRunRecord>): String {
        return records.joinToString("\n") { r ->
            listOf(
                r.id,
                r.timestampMillis.toString(),
                r.symptom.name,
                r.outcomeType.name,
                r.cleanedBytes.toString(),
                "null",
                r.capabilityMode.name,
                r.appsClosedCount.toString(),
            ).joinToString("|")
        }
    }

    private fun decodeHistory(raw: String): List<RescueRunRecord> {
        if (raw.isBlank()) return emptyList()
        return raw.lines().mapNotNull { line ->
            val parts = line.split("|")
            if (parts.size < 7) return@mapNotNull null
            runCatching {
                if (parts.size >= 9) {
                    val wasDemo = parts[7].toBooleanStrictOrNull() == true
                    if (wasDemo) return@runCatching null
                    RescueRunRecord(
                        id = parts[0],
                        timestampMillis = parts[1].toLong(),
                        symptom = UserSymptom.valueOf(parts[2]),
                        outcomeType = RescueOutcomeType.valueOf(parts[3]),
                        cleanedBytes = parts[4].toLong(),
                        memoryDeltaBytes = parts[5].takeIf { it != "null" }?.toLong(),
                        capabilityMode = CapabilityMode.valueOf(parts[6]),
                        appsClosedCount = parts[8].toIntOrNull() ?: 0,
                    )
                } else {
                    RescueRunRecord(
                        id = parts[0],
                        timestampMillis = parts[1].toLong(),
                        symptom = UserSymptom.valueOf(parts[2]),
                        outcomeType = RescueOutcomeType.valueOf(parts[3]),
                        cleanedBytes = parts[4].toLong(),
                        memoryDeltaBytes = parts[5].takeIf { it != "null" }?.toLong(),
                        capabilityMode = CapabilityMode.valueOf(parts[6]),
                        appsClosedCount = parts.getOrNull(7)?.toIntOrNull() ?: 0,
                    )
                }
            }.getOrNull()
        }
    }
}
