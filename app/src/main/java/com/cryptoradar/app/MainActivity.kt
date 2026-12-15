package com.cryptoradar.app

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import com.cryptoradar.app.data.local.SettingsSanitizer
import com.cryptoradar.app.ui.CryptoRadarApp
import com.cryptoradar.app.ui.RadarViewModel
import com.cryptoradar.app.ui.theme.CryptoRadarTheme
import com.cryptoradar.app.worker.BottomMonitorScheduler

class MainActivity : ComponentActivity() {

    private val requestedSymbol = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        requestedSymbol.value = intent.symbolFromNotification()

        val container = (application as CryptoRadarApplication).container
        setContent {
            CryptoRadarTheme {
                val viewModel: RadarViewModel = viewModel(
                    factory = RadarViewModel.factory(
                        settingsRepository = container.settingsRepository,
                        repository = container.repository,
                        deepSeekRepository = container.deepSeekRepository,
                        webSocketClient = container.webSocketClient,
                        messages = container.messageProvider,
                        signalSnapshotRepository = container.signalSnapshotRepository,
                        accountRepository = container.accountRepository,
                        accountAnalysisHistoryStore = container.accountAnalysisHistoryStore,
                    ),
                )
                val context = LocalContext.current

                LaunchedEffect(viewModel) {
                    viewModel.flashCrashEvents.collect {
                        triggerCrashVibration(context)
                    }
                }

                CryptoRadarApp(
                    viewModel = viewModel,
                    requestedSymbol = requestedSymbol.value,
                    onRequestedSymbolHandled = {
                        requestedSymbol.value = null
                        // Drop the extra so a configuration change does not re-expand the card.
                        intent?.removeExtra(EXTRA_SYMBOL)
                    },
                    onRunTestAlert = { BottomMonitorScheduler.runTestNow(applicationContext) },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        requestedSymbol.value = intent.symbolFromNotification()
    }

    private fun Intent.symbolFromNotification(): String? {
        return getStringExtra(EXTRA_SYMBOL)
            ?.let(SettingsSanitizer::normalizeSymbol)
            ?.takeIf { it.isNotEmpty() }
    }

    private fun triggerCrashVibration(context: Context) {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Vibrator::class.java)
        } ?: return
        if (vibrator.hasVibrator()) {
            vibrator.vibrate(
                VibrationEffect.createWaveform(
                    longArrayOf(0L, 140L, 70L, 180L),
                    intArrayOf(0, VibrationEffect.DEFAULT_AMPLITUDE, 0, VibrationEffect.DEFAULT_AMPLITUDE),
                    -1,
                ),
            )
        }
    }

    companion object {
        const val EXTRA_SYMBOL: String = "com.cryptoradar.app.extra.SYMBOL"
    }
}
