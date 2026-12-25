package vn.chrelay.dexbpersonal2.feature.wirelessadb.service

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import com.flipafk.hub.data.AppRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import vn.chrelay.dexbpersonal2.Dexb2Container

/** Sau khi khởi động máy hoặc cập nhật Pixdesk: chờ có Wi-Fi rồi nối lại bộ điều khiển, không cần mở app. */
class AdbReconnectJobService : JobService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartJob(params: JobParameters): Boolean {
        scope.launch {
            val enabled = runCatching { AppRepository(applicationContext).loadPixdeskSettings().pixdeskEnabled }.getOrDefault(false)
            val connected = !enabled || Dexb2Container.get(applicationContext).connectPreferredBackend()
            jobFinished(params, !connected)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        scope.cancel()
        return true
    }

    companion object {
        private const val JOB_ID = 41_001

        fun schedule(context: Context) {
            val builder = JobInfo.Builder(JOB_ID, ComponentName(context, AdbReconnectJobService::class.java))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                builder.setRequiredNetwork(
                    NetworkRequest.Builder()
                        .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                        .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        .removeCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                        .build()
                )
            }
            builder.setBackoffCriteria(60_000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
            runCatching { context.getSystemService(JobScheduler::class.java).schedule(builder.build()) }
        }
    }
}
