package app.rafeeq.notify

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import app.rafeeq.core.DayEvent
import app.rafeeq.core.EventKind
import app.rafeeq.data.Store
import app.rafeeq.data.doneId
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * منبّه واحد في كل مرة: أقرب تذكير قادم. إذا رنّ سلّم ما حان وقته وضبط الذي بعده،
 * فأي تغيير في الإعدادات أو الموقع يكفيه إعادة ضبط منبّه واحد.
 */
object Scheduler {
    private const val REQUEST_NEXT = 1
    private const val REQUEST_SNOOZE = 1000

    /** ما فات بأكثر من هذا (جهاز مطفأ مثلًا) لا يُعرض متأخرًا. */
    private const val GRACE_MS = 20 * 60_000L

    fun exactAllowed(context: Context): Boolean =
        Build.VERSION.SDK_INT < 31 || context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    fun reschedule(context: Context, now: ZonedDateTime = ZonedDateTime.now()) {
        val store = Store.get(context)
        val next = store.planner().upcoming(now).firstOrNull { wanted(it, store) }
        val pending = PendingIntent.getBroadcast(
            context, REQUEST_NEXT,
            Intent(context, ReminderReceiver::class.java).setAction(ReminderReceiver.ACTION_DUE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val alarms = context.getSystemService(AlarmManager::class.java)
        if (next == null) alarms.cancel(pending) else alarms.at(context, next.at.toInstant().toEpochMilli(), pending)
    }

    fun deliverDue(context: Context, now: ZonedDateTime = ZonedDateTime.now()) {
        val store = Store.get(context)
        val nowMs = now.toInstant().toEpochMilli()
        val from = maxOf(store.lastDelivered, nowMs - GRACE_MS).coerceAtMost(nowMs)
        store.lastDelivered = nowMs
        // المنبّه التالي أولًا، حتى لا تنقطع السلسلة إن تعثّر عرض هذا.
        reschedule(context, now)
        store.planner().upcoming(Instant.ofEpochMilli(from).atZone(ZoneId.systemDefault()))
            .filter { it.at <= now && it.until > now && wanted(it, store) }
            .groupBy(Notifier::slot).values.map { it.last() }
            .forEach { Notifier.show(context, it, store.settings.value.name, now) }
    }

    fun snooze(context: Context, eventId: String, day: String, minutes: Long = 10) {
        val i = Intent(context, ReminderReceiver::class.java).setAction(ReminderReceiver.ACTION_AGAIN)
            .putExtra(ReminderReceiver.EXTRA_EVENT, eventId).putExtra(ReminderReceiver.EXTRA_DAY, day)
        val pending = PendingIntent.getBroadcast(
            context, REQUEST_SNOOZE + (eventId.hashCode() and 0xFFFF), i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        context.getSystemService(AlarmManager::class.java).at(context, System.currentTimeMillis() + minutes * 60_000, pending)
    }

    /** أذكار الصلاة تبقى مطلوبة بعد تعليم الصلاة؛ أما غيرها فيسقط إذا عُلّم «تم». */
    private fun wanted(e: DayEvent, store: Store): Boolean = when (e.kind) {
        EventKind.BETWEEN, EventKind.AFTER_PRAYER -> true
        else -> e.doneId !in store.done.value
    }

    private fun AlarmManager.at(context: Context, ms: Long, pending: PendingIntent) {
        if (exactAllowed(context)) setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, pending)
        else setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, pending)
    }
}
