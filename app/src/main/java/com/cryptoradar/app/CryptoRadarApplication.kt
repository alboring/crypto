package com.cryptoradar.app

import android.app.Application
import android.content.Context
import com.cryptoradar.app.data.local.DataStoreSettingsRepository
import com.cryptoradar.app.data.local.SettingsRepository
import com.cryptoradar.app.data.local.cryptoRadarSettingsDataStore
import com.cryptoradar.app.data.local.room.CryptoRadarDatabase
import com.cryptoradar.app.data.local.room.MIGRATION_1_2
import com.cryptoradar.app.data.local.room.MIGRATION_2_3
import com.cryptoradar.app.data.local.room.MIGRATION_3_4
import com.cryptoradar.app.data.local.room.MIGRATION_4_5
import com.cryptoradar.app.data.local.room.RoomSignalSnapshotRepository
import com.cryptoradar.app.data.exchange.okx.OkxAccountApi
import com.cryptoradar.app.data.local.AccountAnalysisHistoryStore
import com.cryptoradar.app.data.local.DataStoreAccountAnalysisHistoryStore
import com.cryptoradar.app.data.repository.AccountRepository
import com.cryptoradar.app.data.secure.DataStoreExchangeCredentialStore
import com.cryptoradar.app.data.remote.NetworkModule
import com.cryptoradar.app.data.remote.OkxApiProvider
import com.cryptoradar.app.data.remote.OkxWebSocketClient
import com.cryptoradar.app.data.remote.api.FearGreedApiService
import com.cryptoradar.app.data.repository.AndroidMessageProvider
import com.cryptoradar.app.data.repository.CryptoRadarRepository
import com.cryptoradar.app.data.repository.DeepSeekRepository
import com.cryptoradar.app.data.repository.MessageProvider
import com.cryptoradar.app.worker.BottomMonitorScheduler
import kotlinx.serialization.json.Json
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import androidx.room.Room

/**
 * Lightweight manual dependency container for CryptoRadar.
 */
class AppContainer(context: Context) {

    val json: Json = NetworkModule.createJson()

    /**
     * One connection pool for the whole process. The public OKX client adds debug
     * logging and retry on top of this base; the optional DeepSeek client never
     * inherits them (prompts and the API key must not be logged, paid POSTs must
     * not be replayed), it only widens the read timeout.
     */
    private val baseHttpClient: OkHttpClient = NetworkModule.createBaseOkHttpClient()

    val okHttpClient: OkHttpClient = NetworkModule.createOkHttpClient(
        isDebug = BuildConfig.DEBUG,
        base = baseHttpClient,
    )

    val deepSeekHttpClient: OkHttpClient = NetworkModule.createDeepSeekOkHttpClient(baseHttpClient)

    val messageProvider: MessageProvider = AndroidMessageProvider(context)

    val settingsRepository: SettingsRepository = DataStoreSettingsRepository(
        dataStore = context.cryptoRadarSettingsDataStore,
        json = json,
    )

    val database: CryptoRadarDatabase = Room.databaseBuilder(
        context,
        CryptoRadarDatabase::class.java,
        "cryptoradar.db",
    ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5).build()

    val signalSnapshotRepository = RoomSignalSnapshotRepository(database, settingsRepository)

    val okxApiProvider: OkxApiProvider = OkxApiProvider(
        okHttpClient = okHttpClient,
        json = json,
        settingsRepository = settingsRepository,
    )

    val fearGreedApiService: FearGreedApiService = NetworkModule.createFearGreedApiService(
        okHttpClient = okHttpClient,
        json = json,
    )

    val repository: CryptoRadarRepository = CryptoRadarRepository(
        settingsRepository = settingsRepository,
        okxApiProvider = okxApiProvider,
        fearGreedApiService = fearGreedApiService,
        messages = messageProvider,
    )

    val deepSeekRepository: DeepSeekRepository = DeepSeekRepository(
        okHttpClient = deepSeekHttpClient,
    )

    /**
     * App 2.3: read-only OKX account client derives from the bare base client so
     * it carries no debug BODY logger and no automatic retry interceptor.
     */
    private val okxAccountApi: OkxAccountApi = OkxAccountApi(
        baseHttpClient = baseHttpClient,
    )

    private val credentialStore: DataStoreExchangeCredentialStore =
        DataStoreExchangeCredentialStore(context)

    val accountAnalysisHistoryStore: AccountAnalysisHistoryStore =
        DataStoreAccountAnalysisHistoryStore(context)

    val accountRepository: AccountRepository = AccountRepository(
        credentialStore = credentialStore,
        adapter = okxAccountApi,
        quoteFetcher = { assets -> repository.fetchSpotQuotesForAssets(assets) },
    )

    val webSocketClient: OkxWebSocketClient = OkxWebSocketClient(
        context = context,
        settingsRepository = settingsRepository,
        okHttpClient = okHttpClient,
    )
}

class CryptoRadarApplication : Application() {
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(applicationContext)
        container.webSocketClient.start()
        applicationScope.launch {
            try {
                container.signalSnapshotRepository.importLegacyAlertHistory()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Do not let an optional legacy-history import prevent scan scheduling.
            }
            container.settingsRepository.settingsFlow
                .map { it.backgroundScanIntervalMinutes }
                .distinctUntilChanged()
                .collect { minutes -> BottomMonitorScheduler.schedule(applicationContext, minutes) }
        }
    }
}
