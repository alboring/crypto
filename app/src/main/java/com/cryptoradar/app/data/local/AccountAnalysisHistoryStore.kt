package com.cryptoradar.app.data.local

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.cryptoradar.app.domain.model.AccountHistoryData
import com.cryptoradar.app.domain.model.CompactAccountSnapshot
import com.cryptoradar.app.domain.model.StoredAccountAnalysis
import java.io.IOException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.accountHistoryDataStore by preferencesDataStore(name = "cryptoradar_account_history")

interface AccountAnalysisHistoryStore {
    suspend fun load(): AccountHistoryData
    /** Returns updated history after bounded persistence (or current history when skipped). */
    suspend fun recordSnapshot(snapshot: CompactAccountSnapshot): AccountHistoryData
    suspend fun recordAnalysis(analysis: StoredAccountAnalysis): AccountHistoryData
    /** Removes this device's account trajectory and analysis history. Never touches credentials/settings. */
    suspend fun clear(): AccountHistoryData
}

/** Local-only bounded account snapshot & analysis history (excluded from backup with datastore/). */
class DataStoreAccountAnalysisHistoryStore(
    private val appContext: Context,
) : AccountAnalysisHistoryStore {

    private val dataStore get() = appContext.accountHistoryDataStore

    override suspend fun load(): AccountHistoryData {
        val raw = dataStore.data.catch { e ->
            if (e is IOException) emit(emptyPreferences()) else throw e
        }.map { it[KEY] }.first()
        return AccountAnalysisHistoryCodec.decode(raw)
    }

    override suspend fun recordSnapshot(snapshot: CompactAccountSnapshot): AccountHistoryData {
        var updated = AccountHistoryData()
        dataStore.edit { prefs ->
            val current = AccountAnalysisHistoryCodec.decode(prefs[KEY])
            if (!AccountHistoryPolicy.shouldRecordSnapshot(current.snapshots, snapshot)) {
                updated = current
                return@edit
            }
            val next = current.copy(snapshots = AccountHistoryPolicy.appendSnapshot(current.snapshots, snapshot))
            prefs[KEY] = AccountAnalysisHistoryCodec.encode(next)
            updated = next
        }
        return updated
    }

    override suspend fun recordAnalysis(analysis: StoredAccountAnalysis): AccountHistoryData {
        var updated = AccountHistoryData()
        dataStore.edit { prefs ->
            val current = AccountAnalysisHistoryCodec.decode(prefs[KEY])
            val next = current.copy(analyses = AccountHistoryPolicy.appendAnalysis(current.analyses, analysis))
            prefs[KEY] = AccountAnalysisHistoryCodec.encode(next)
            updated = next
        }
        return updated
    }

    override suspend fun clear(): AccountHistoryData {
        dataStore.edit { prefs -> prefs.remove(KEY) }
        return AccountHistoryData()
    }

    companion object {
        private val KEY = stringPreferencesKey("account_analysis_history_json")
    }
}
