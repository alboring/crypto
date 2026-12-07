package com.cryptoradar.app

import android.app.Application
import android.content.Context
import com.cryptoradar.app.data.local.DataStoreSettingsRepository
import com.cryptoradar.app.data.local.SettingsRepository
import com.cryptoradar.app.data.local.cryptoRadarSettingsDataStore
import com.cryptoradar.app.data.local.room.CryptoRadarDatabase
import com.cryptoradar.app.data.local.room.MIGRATION_1_2
import com.cryptoradar.app.data.local.room.MIGRATION_2_3
import com.cryptoradar.app.data.local.room.RoomSignalSnapshotRepository
import com.cryptoradar.app.data.remote.NetworkModule
import com.cryptoradar.app.data.remote.OkxApiProvider
import com.cryptoradar.app.data.remote.OkxWebSocketClient
import com.cryptoradar.app.data.remote.RetryInterceptor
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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import androidx.room.Room
import java.util.concurrent.TimeUnit

/**
 * Lightweight manual dependency container for CryptoRadar.
 */
class AppContainer(context: Context) {

    val json: Json = NetworkModule.createJson()

    val okHttpClient: OkHttpClient = NetworkModule.createOkHttpClient(
        isDebug = BuildConfig.DEBUG,
    )

    // Reuse the app's connection pool and dispatcher while keeping API keys and prompts out of
    // the inherited debug BODY logger. Paid chat POSTs also must not be replayed by the OKX retry.
    val deepSeekHttpClient: OkHttpClient = okHttpClient.newBuilder()
        .readTimeout(45, TimeUnit.SECONDS)
        .apply {
            interceptors().removeAll { it is HttpLoggingInterceptor || it is RetryInterceptor }
        }
        .build()

    val messageProvider: MessageProvider = AndroidMessageProvider(context)

    val settingsRepository: SettingsRepository = DataStoreSettingsRepository(
        dataStore = context.cryptoRadarSettingsDataStore,
        json = json,
    )

    val database: CryptoRadarDatabase = Room.databaseBuilder(
        context,
        CryptoRadarDatabase::class.java,
        "cryptoradar.db",
    ).addMigrations(MIGRATION_1_2, MIGRATION_2_3).build()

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
            container.signalSnapshotRepository.importLegacyAlertHistory()
            container.settingsRepository.settingsFlow
                .map { it.backgroundScanIntervalMinutes }
                .distinctUntilChanged()
                .collect { minutes -> BottomMonitorScheduler.schedule(applicationContext, minutes) }
        }
    }
}
