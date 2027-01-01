package app.rafeeq.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.rafeeq.core.ReminderGroup
import app.rafeeq.data.Store
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingEvent
import java.time.LocalDate
import java.time.ZonedDateTime

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val store = Store.get(context)
        when (intent.action) {
            ACTION_DUE -> Scheduler.deliverDue(context)
            ACTION_DONE -> {
                store.setDone(intent.getStringExtra(EXTRA_DONE) ?: return, true)
                Notifier.cancel(context, intent.getIntExtra(EXTRA_SLOT, 0))
                Scheduler.reschedule(context)
            }
            ACTION_SNOOZE -> {
                Notifier.cancel(context, intent.getIntExtra(EXTRA_SLOT, 0))
                Scheduler.snooze(context, intent.getStringExtra(EXTRA_EVENT) ?: return, intent.getStringExtra(EXTRA_DAY) ?: return)
            }
            ACTION_AGAIN -> {
                val id = intent.getStringExtra(EXTRA_EVENT) ?: return
                val day = LocalDate.parse(intent.getStringExtra(EXTRA_DAY) ?: return)
                store.planner().fullDay(day).firstOrNull { it.id == id && it.until > ZonedDateTime.now() }
                    ?.let { Notifier.show(context, it, store.settings.value.name) }
            }
        }
    }

    companion object {
        const val ACTION_DUE = "app.rafeeq.DUE"
        const val ACTION_DONE = "app.rafeeq.DONE"
        const val ACTION_SNOOZE = "app.rafeeq.SNOOZE"
        const val ACTION_AGAIN = "app.rafeeq.AGAIN"
        const val EXTRA_EVENT = "event"
        const val EXTRA_DAY = "day"
        const val EXTRA_DONE = "done"
        const val EXTRA_SLOT = "slot"
    }
}

/** إعادة تشغيل الجهاز وتغيّر الساعة أو المنطقة الزمنية تمحو المنبّهات أو تُفسد مواعيدها. */
class SystemReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!Store.get(context).settings.value.onboarded) return
        Scheduler.deliverDue(context)
        HomeWatch.restore(context)
    }
}

class HomeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val event = GeofencingEvent.fromIntent(intent)?.takeUnless { it.hasError() } ?: return
        val store = Store.get(context)
        if (ReminderGroup.HOME !in store.settings.value.enabled) return
        when (event.geofenceTransition) {
            Geofence.GEOFENCE_TRANSITION_EXIT -> Notifier.showHome(context, left = true, store.settings.value.name)
            Geofence.GEOFENCE_TRANSITION_ENTER -> Notifier.showHome(context, left = false, store.settings.value.name)
        }
    }
}
