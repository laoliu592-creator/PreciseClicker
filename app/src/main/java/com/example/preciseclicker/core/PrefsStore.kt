package com.example.preciseclicker.core

import android.content.Context
import android.graphics.PointF
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first

private val Context.dataStore by preferencesDataStore(name = "rush_prefs")

object PrefsStore {
    private val KEY_LEAD_MS = longPreferencesKey("lead_ms")
    private val KEY_S1_X = floatPreferencesKey("s1_x")
    private val KEY_S1_Y = floatPreferencesKey("s1_y")
    private val KEY_S2_X = floatPreferencesKey("s2_x")
    private val KEY_S2_Y = floatPreferencesKey("s2_y")

    suspend fun saveConfig(context: Context, state: RushUiState) {
        context.dataStore.edit { p ->
            p[KEY_LEAD_MS] = state.leadTimeMs
            state.step1.point?.let {
                p[KEY_S1_X] = it.x
                p[KEY_S1_Y] = it.y
            }
            state.step2.point?.let {
                p[KEY_S2_X] = it.x
                p[KEY_S2_Y] = it.y
            }
        }
    }

    suspend fun loadConfig(context: Context) {
        val p = context.dataStore.data.first()
        val lead = p[KEY_LEAD_MS] ?: -200L
        val s1x = p[KEY_S1_X]
        val s1y = p[KEY_S1_Y]
        val s2x = p[KEY_S2_X]
        val s2y = p[KEY_S2_Y]

        RushController.update { cur ->
            cur.copy(
                leadTimeMs = lead,
                step1 = cur.step1.copy(
                    point = if (s1x != null && s1y != null) PointF(s1x, s1y) else cur.step1.point
                ),
                step2 = cur.step2.copy(
                    point = if (s2x != null && s2y != null) PointF(s2x, s2y) else cur.step2.point
                )
            )
        }
    }
}
