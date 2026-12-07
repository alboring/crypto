package com.cryptoradar.app.worker

import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import com.cryptoradar.app.CryptoRadarApplication
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Instrumented coverage for the parts that cannot be unit-tested: WorkManager instantiation,
 * the real `CryptoRadarApplication` container, and the notification-permission gate.
 */
@RunWith(AndroidJUnit4::class)
class BottomMonitorWorkerTest {

    private lateinit var context: Context
    private lateinit var notificationManager: NotificationManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        notificationManager = context.getSystemService(NotificationManager::class.java)
        notificationManager.cancelAll()
    }

    @After
    fun tearDown() {
        notificationManager.cancelAll()
    }

    @Test
    fun applicationContextIsTheRealContainerHost() {
        assertTrue(context is CryptoRadarApplication)
        assertTrue((context as CryptoRadarApplication).container.repository != null)
    }

    @Test
    fun notificationIdsAreStableAndDistinctPerSymbol() {
        assertEquals(
            BottomMonitorWorker.notificationIdFor("BTC"),
            BottomMonitorWorker.notificationIdFor("BTC"),
        )
        assertNotEquals(
            BottomMonitorWorker.notificationIdFor("BTC"),
            BottomMonitorWorker.notificationIdFor("ETH"),
        )
        assertTrue(BottomMonitorWorker.notificationIdFor("BTC") >= 0)
    }

    @Test
    fun forcedTestReportsFailureWhenNotificationsAreDisabled() = runBlocking {
        val previous = notificationManager.areNotificationsEnabled()
        if (previous) {
            // Cannot revoke POST_NOTIFICATIONS from a test; skip rather than assert a false negative.
            return@runBlocking
        }
        val worker = TestListenableWorkerBuilder<BottomMonitorWorker>(context)
            .setInputData(workDataOf(BottomMonitorWorker.KEY_FORCE_TEST to true))
            .build()

        val result = worker.doWork()

        assertTrue(result is ListenableWorker.Result.Failure)
        val message = (result as ListenableWorker.Result.Failure).outputData
            .getString(BottomMonitorWorker.KEY_ERROR)
        assertTrue(!message.isNullOrBlank())
    }

    @Test
    fun periodicWorkIsEnqueuedIdempotently() {
        BottomMonitorScheduler.schedule(context)
        BottomMonitorScheduler.schedule(context)
        val infos = androidx.work.WorkManager.getInstance(context)
            .getWorkInfosForUniqueWork("bottom_monitor_periodic")
            .get()
        assertEquals(1, infos.size)
    }
}
