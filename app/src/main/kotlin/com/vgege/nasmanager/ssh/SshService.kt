package com.vgege.nasmanager.ssh

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import com.vgege.nasmanager.App
import com.vgege.nasmanager.MainActivity
import com.vgege.nasmanager.R
import com.vgege.nasmanager.tr

/** Keeps the process alive while there are open consoles, which belong to [SshManager], or files being copied. */
class SshService : Service() {
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // startForegroundService() obliges us to do this first, even when about to stop.
        val notification = notification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, notification)
        }
        val app = application as App
        if (intent?.action == CLOSE_ALL) {
            // Each notification offers to end what it talks of.
            if (app.ssh.sessions.value.isEmpty()) app.files.cancel() else app.ssh.closeAll()
        }
        if (app.ssh.sessions.value.isEmpty() && !app.files.copying) stopSelf(startId)
        return START_NOT_STICKY
    }

    private fun notification(): Notification {
        val consoles = (application as App).ssh.sessions.value.isNotEmpty()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, tr(R.string.open_consoles), NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val close = PendingIntent.getService(
            this, 1, Intent(this, SshService::class.java).setAction(CLOSE_ALL), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_terminal)
            .setContentTitle(if (consoles) tr(R.string.console_open) else tr(R.string.copying_files))
            .setContentText(if (consoles) tr(R.string.the_session_is_still_active_in) else tr(R.string.it_goes_on_even_if_you))
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, if (consoles) tr(R.string.close_all) else tr(R.string.cancel), close).build())
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL = "ssh"
        private const val CLOSE_ALL = "close_all"

        fun start(context: Context) {
            context.startForegroundService(Intent(context, SshService::class.java))
        }

        /**
         * Asks the service to notice there is nothing left. Stopping it from here instead would crash the app
         * if a start were still on its way, because that start has to reach startForeground().
         */
        fun stopIfIdle(context: Context) {
            runCatching { context.startService(Intent(context, SshService::class.java)) }
        }
    }
}
