package com.ivy.cards.engine

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.ivy.data.model.Account
import com.ivy.domain.CaptureStartExtra
import com.ivy.ui.R
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/** One notification on a card's cut-off day, so nobody has to remember their statement dates. */
@Singleton
class CardNotifier @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    fun notifyStatementClosed(card: Account, bill: Double) {
        ensureChannel()

        val launchIntent = context.packageManager
            .getLaunchIntentForPackage(context.packageName)
            ?.apply {
                putExtra(CaptureStartExtra.EXTRA_CREDIT_CARDS, true)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            ?: return

        val notificationId = card.id.value.hashCode()
        val contentIntent = PendingIntent.getActivity(
            context,
            notificationId,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val amount = "${card.asset.code} " + String.format(Locale.US, "%.2f", bill)

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("${card.name.value} statement closed")
            .setContentText("Bill $amount · tap to review and pay")
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
        }
    }

    private fun ensureChannel() {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return

        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "Card statements",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "Reminds you when a credit-card statement closes."
            }
        )
    }

    private companion object {
        const val CHANNEL_ID = "ivy_card_statements"
    }
}
