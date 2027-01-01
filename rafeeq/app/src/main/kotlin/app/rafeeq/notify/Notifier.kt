package app.rafeeq.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.rafeeq.MainActivity
import app.rafeeq.R
import app.rafeeq.core.DayEvent
import app.rafeeq.core.EventKind
import app.rafeeq.core.Phrases
import app.rafeeq.core.Tone
import app.rafeeq.data.doneId
import app.rafeeq.ui.arabicDigits
import java.time.Duration
import java.time.ZonedDateTime

object Notifier {
    const val CHANNEL_ADHAN = "adhan"
    private const val CHANNEL_COMPANION = "companion"
    private const val CHANNEL_SILENT = "silent"

    /** مراحل الصلاة الواحدة تتناوب على إشعار واحد: أذان، ثم دعاء، ثم أذكار. فلا تتكدّس. */
    private const val PRAYER_SLOT = 1
    private const val HOME_SLOT = 2

    fun createChannels(context: Context) {
        val m = context.getSystemService(NotificationManager::class.java)
        fun channel(id: String, name: String, about: String, importance: Int) =
            m.createNotificationChannel(NotificationChannel(id, name, importance).apply { description = about })
        channel(CHANNEL_ADHAN, "الأذان", "عند دخول وقت الصلاة", NotificationManager.IMPORTANCE_HIGH)
        channel(CHANNEL_COMPANION, "تذكيرات رفيق", "الضحى والأذكار والورد وغيرها", NotificationManager.IMPORTANCE_HIGH)
        channel(CHANNEL_SILENT, "وقت الصلاة (صامت)", "ما يصلك وأنت في المسجد", NotificationManager.IMPORTANCE_LOW)
    }

    fun allowed(context: Context): Boolean =
        NotificationManagerCompat.from(context).areNotificationsEnabled() &&
            (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)

    fun slot(e: DayEvent): Int = if (e.prayer != null) PRAYER_SLOT else 100 + e.kind.ordinal

    fun show(context: Context, e: DayEvent, name: String, now: ZonedDateTime = ZonedDateTime.now()) {
        val line = Phrases.of(e, name)
        val channel = when (e.kind.tone) {
            Tone.CALL -> CHANNEL_ADHAN
            Tone.NUDGE -> CHANNEL_COMPANION
            Tone.SILENT -> CHANNEL_SILENT
        }
        val b = base(context, channel, line, e.deck, e.id, slot(e))
            .setTimeoutAfter(Duration.between(now, e.until).toMillis().coerceAtLeast(60_000))
            .setCategory(if (e.kind.tone == Tone.CALL) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_REMINDER)
        when (e.kind) {
            EventKind.ADHAN, EventKind.PRAYER_CHECK -> {
                b.addAction(0, "صلّيت", action(context, ReminderReceiver.ACTION_DONE, e))
                b.addAction(0, "ذكّرني بعد ١٠ دقائق", action(context, ReminderReceiver.ACTION_SNOOZE, e))
            }
            else -> {
                if (e.kind.tracked) b.addAction(0, "تم", action(context, ReminderReceiver.ACTION_DONE, e))
                if (e.kind.tone == Tone.NUDGE) b.addAction(0, "بعد ١٠ دقائق", action(context, ReminderReceiver.ACTION_SNOOZE, e))
            }
        }
        post(context, slot(e), b)
    }

    fun showHome(context: Context, left: Boolean, name: String) {
        val line = if (left) Phrases.leftHome(name) else Phrases.cameHome(name)
        post(context, HOME_SLOT, base(context, CHANNEL_COMPANION, line, if (left) "leave_home" else "enter_home", null, HOME_SLOT).setTimeoutAfter(30 * 60_000))
    }

    fun cancel(context: Context, slot: Int) = NotificationManagerCompat.from(context).cancel(slot)

    private fun base(context: Context, channel: String, line: Phrases.Line, deck: String, event: String?, request: Int): NotificationCompat.Builder {
        val open = Intent(context, MainActivity::class.java)
            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(MainActivity.EXTRA_DECK, deck)
            .putExtra(MainActivity.EXTRA_EVENT, event)
        val title = line.title.arabicDigits()
        val body = line.body.arabicDigits()
        return NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_stat)
            .setColor(0xFF2F6690.toInt())
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(if (channel == CHANNEL_SILENT) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(context, request, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
    }

    private fun action(context: Context, name: String, e: DayEvent): PendingIntent {
        val i = Intent(context, ReminderReceiver::class.java).setAction(name)
            .putExtra(ReminderReceiver.EXTRA_EVENT, e.id)
            .putExtra(ReminderReceiver.EXTRA_DAY, e.day.toString())
            .putExtra(ReminderReceiver.EXTRA_DONE, e.doneId)
            .putExtra(ReminderReceiver.EXTRA_SLOT, slot(e))
        return PendingIntent.getBroadcast(context, slot(e), i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun post(context: Context, id: Int, b: NotificationCompat.Builder) {
        if (!allowed(context)) return
        try {
            NotificationManagerCompat.from(context).notify(id, b.build())
        } catch (_: SecurityException) {
            // سُحب الإذن بين الفحص والإرسال؛ تظهر بطاقة طلبه عند فتح التطبيق.
        }
    }
}
