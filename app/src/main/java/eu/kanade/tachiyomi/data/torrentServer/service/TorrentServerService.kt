package eu.kanade.tachiyomi.data.torrentServer.service

import android.app.Application
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.data.torrentServer.TorrentServer
import eu.kanade.tachiyomi.data.torrentServer.TorrentServerPreferences
import eu.kanade.tachiyomi.util.system.buildNotificationChannel
import eu.kanade.tachiyomi.util.system.notificationBuilder
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import logcat.LogPriority
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.i18n.ank.ANKMR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class TorrentServerService : Service() {
    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(
        Dispatchers.Main.immediate + serviceJob + CoroutineExceptionHandler { _, error ->
            logcat(LogPriority.ERROR, error) { "Torrent service failed" }
            stopSelf()
        },
    )

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                showNotification()
                serviceScope.launch {
                    server.value.start(filesDir.absolutePath, trackers())
                    if (!server.value.awaitReady(10)) {
                        logcat(LogPriority.ERROR) { "Torrent server did not respond" }
                        stopSelfResult(startId)
                    }
                }
            }
            ACTION_STOP -> stopSelfResult(startId)
            else -> stopSelfResult(startId)
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf()
    }

    override fun onDestroy() {
        serviceJob.cancelChildren()
        // Queue cleanup before another service instance can start. The process-wide mutex
        // also covers native startup calls still finishing on the IO dispatcher.
        if (server.isInitialized()) serviceScope.launch { server.value.stop() }
        serviceJob.complete()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun showNotification() {
        val channel = buildNotificationChannel(
            Notifications.CHANNEL_TORRENT_SERVER,
            NotificationManagerCompat.IMPORTANCE_LOW,
        ) {
            setName(stringResource(ANKMR.strings.ext_torrent_short))
            setShowBadge(false)
        }
        NotificationManagerCompat.from(this).createNotificationChannel(channel)

        val stopIntent = PendingIntent.getService(
            this,
            0,
            Intent(this, TorrentServerService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = notificationBuilder(Notifications.CHANNEL_TORRENT_SERVER) {
            setSmallIcon(R.drawable.ic_magnet_24dp)
            setContentTitle(stringResource(MR.strings.app_name))
            setContentText(stringResource(ANKMR.strings.torrentserver_is_running))
            setOngoing(true)
            setUsesChronometer(true)
            addAction(R.drawable.ic_close_24dp, stringResource(AYMR.strings.action_stop), stopIntent)
        }
        ServiceCompat.startForeground(
            this,
            Notifications.ID_TORRENT_SERVER,
            notification.build(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
    }

    companion object {
        const val ACTION_START = "start_torrent_server"
        const val ACTION_STOP = "stop_torrent_server"

        private val server = lazy { TorrentServer() }

        private fun trackers() = Injekt.get<TorrentServerPreferences>().trackers().get()

        fun start(context: Context = Injekt.get<Application>()): Boolean {
            val intent = Intent(context, TorrentServerService::class.java).setAction(ACTION_START)
            return try {
                ContextCompat.startForegroundService(context, intent)
                true
            } catch (error: IllegalStateException) {
                logcat(LogPriority.ERROR, error) { "Cannot start torrent service in the background" }
                false
            } catch (error: SecurityException) {
                logcat(LogPriority.ERROR, error) { "Cannot start torrent service" }
                false
            }
        }

        fun stop(context: Context = Injekt.get<Application>()) =
            context.stopService(Intent(context, TorrentServerService::class.java))

        suspend fun wait(timeout: Int = 20) = server.value.awaitReady(timeout)

        suspend fun setTrackersAndWait(timeout: Int): Boolean {
            server.value.updateTrackers(trackers())
            return wait(timeout)
        }
    }
}
