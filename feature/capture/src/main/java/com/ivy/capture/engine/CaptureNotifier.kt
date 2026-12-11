package com.ivy.capture.engine

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.ivy.domain.CaptureStartExtra
import com.ivy.ui.R
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Nags about alerts that need a decision. Silent when the queue is empty. */
@Singleton
class CaptureNotifier @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    fun notifyPending(pendingCount: Int) {
        if (pendingCount <= 0) {
            dismiss()
            return
        }
        ensureChannel()

        val launchIntent = context.packageManager
            .getLaunchIntentForPackage(context.packageName)
            ?.apply {
                putExtra(CaptureStartExtra.EXTRA_CAPTURE_REVIEW, true)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            ?: return

        val contentIntent = PendingIntent.getActivity(
            context,
            REQUEST_CODE,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(
                if (pendingCount == 1) "1 bank alert to review" else "$pendingCount bank alerts to review"
            )
            .setContentText("Confirm the amount and account to add them to Ivy.")
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()

        // Throws only if the app lacks POST_NOTIFICATIONS; captures are already persisted by then.
        runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        }
    }

    fun dismiss() {
        runCatching {
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
        }
    }

    private fun ensureChannel() {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "SMS capture",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "Bank alerts waiting to be added to Ivy."
            }
        )
    }

    private companion object {
        const val CHANNEL_ID = "sms_capture"
        const val NOTIFICATION_ID = 4242
        const val REQUEST_CODE = 4242
    }
}
