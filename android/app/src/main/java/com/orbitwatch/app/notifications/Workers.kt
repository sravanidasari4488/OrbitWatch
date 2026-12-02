package com.orbitwatch.app.notifications

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.orbitwatch.app.data.LocationProvider
import com.orbitwatch.app.data.PassRepository
import com.orbitwatch.app.data.local.SessionStore
import com.orbitwatch.app.data.remote.PassDto
import com.orbitwatch.app.ui.formatCompass
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

private const val PERIODIC_NAME = "pass-refresh"
private const val ALERT_TAG = "pass-alert"
const val ALERT_MIN_SCORE = 60
const val ALERT_LEAD_SECONDS = 10 * 60L

/** Pure scheduling rule, kept separate from WorkManager so it is unit-testable. */
fun alertDelaySeconds(pass: PassDto, nowSec: Long, minScore: Int = ALERT_MIN_SCORE): Long? {
    if (pass.score < minScore) return null
    val fireAt = pass.aosEpochSec - ALERT_LEAD_SECONDS
    if (pass.aosEpochSec - nowSec < 120) return null // too late to be useful
    return (fireAt - nowSec).coerceAtLeast(0)
}

/** Every few hours: refresh predictions, then schedule a one-shot alert shortly before each good pass. */
@HiltWorker
class PassRefreshWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val passes: PassRepository,
    private val location: LocationProvider,
    private val session: SessionStore,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!session.alertsEnabled.first()) return Result.success()
        location.resolve()
        try {
            passes.refresh()
        } catch (e: IOException) {
            return Result.retry()
        } catch (e: retrofit2.HttpException) {
            return if (e.code() >= 500) Result.retry() else Result.failure()
        } catch (e: Exception) {
            // e.g. no location yet: nothing to do until the user sets one.
            return Result.success()
        }

        val now = System.currentTimeMillis() / 1000
        val workManager = WorkManager.getInstance(applicationContext)
        for (pass in passes.upcoming(now)) {
            val delay = alertDelaySeconds(pass, now) ?: continue
            val request = OneTimeWorkRequestBuilder<PassAlertWorker>()
                .setInitialDelay(delay, TimeUnit.SECONDS)
                .addTag(ALERT_TAG)
                .setInputData(workDataOf(PassAlertWorker.KEY_PASS_ID to pass.id))
                .build()
            // KEEP: re-running the refresh never duplicates an alert that is already scheduled.
            workManager.enqueueUniqueWork("alert-${pass.id}", ExistingWorkPolicy.KEEP, request)
        }
        return Result.success()
    }
}

@HiltWorker
class PassAlertWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val passes: PassRepository,
    private val session: SessionStore,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!session.alertsEnabled.first()) return Result.success()
        val id = inputData.getString(KEY_PASS_ID) ?: return Result.failure()
        val pass = passes.byId(id) ?: return Result.success()
        val minutes = ((pass.aosEpochSec - System.currentTimeMillis() / 1000) / 60.0).roundToInt().coerceAtLeast(1)
        val mag = pass.magnitude?.let { " · mag %.1f".format(it) } ?: ""
        Notifications.show(
            context = applicationContext,
            notificationId = id.hashCode(),
            channel = Notifications.CHANNEL_PASSES,
            title = "🛰️ ${pass.satelliteName} rises in ~$minutes min",
            text = "${pass.rating} pass (score ${pass.score}) · max ${pass.maxElevationDeg.roundToInt()}° · " +
                "${formatCompass(pass.aosAzimuthDeg)} → ${formatCompass(pass.losAzimuthDeg)}$mag",
            passId = id,
        )
        return Result.success()
    }

    companion object {
        const val KEY_PASS_ID = "passId"
    }
}

/** Turns on-device pass alerts on or off. */
@Singleton
class AlertsManager @Inject constructor(@ApplicationContext private val context: Context) {
    fun enable() {
        val wm = WorkManager.getInstance(context)
        val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        wm.enqueueUniquePeriodicWork(
            PERIODIC_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<PassRefreshWorker>(3, TimeUnit.HOURS).setConstraints(constraints).build(),
        )
        // Also run once right away so the first alerts are scheduled without waiting three hours.
        wm.enqueueUniqueWork(
            "$PERIODIC_NAME-now", ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<PassRefreshWorker>().setConstraints(constraints).build(),
        )
    }

    fun disable() {
        val wm = WorkManager.getInstance(context)
        wm.cancelUniqueWork(PERIODIC_NAME)
        wm.cancelUniqueWork("$PERIODIC_NAME-now")
        wm.cancelAllWorkByTag(ALERT_TAG)
    }
}
