package app.rafeeq

import android.app.Application
import app.rafeeq.data.Store
import app.rafeeq.notify.Notifier
import app.rafeeq.notify.Scheduler

class RafeeqApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Notifier.createChannels(this)
        // فتح التطبيق يكفي لإحياء الجدول لو أوقف النظام المنبّه.
        if (Store.get(this).settings.value.onboarded) Scheduler.reschedule(this)
    }
}
