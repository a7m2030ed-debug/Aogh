package app.rafeeq

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import app.rafeeq.core.CompanionLevel
import app.rafeeq.core.DayEvent
import app.rafeeq.core.EventKind
import app.rafeeq.core.Prayer
import app.rafeeq.core.ReminderGroup
import app.rafeeq.data.Store
import app.rafeeq.data.doneId
import app.rafeeq.notify.Notifier
import app.rafeeq.notify.ReminderReceiver
import app.rafeeq.notify.Scheduler
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlarmManager

/** ينفّذ سلسلة المنبّهات والإشعارات كما ينفّذها الجهاز. */
@RunWith(RobolectricTestRunner::class)
class RemindersTest {
    private val context: Application = RuntimeEnvironment.getApplication()
    private val alarms = shadowOf(context.getSystemService(AlarmManager::class.java))
    private val notifications = shadowOf(context.getSystemService(NotificationManager::class.java))
    private val day = LocalDate.of(2027, 1, 3)
    private lateinit var store: Store

    @Before
    fun setUp() {
        resetStore()
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        store = Store.get(context)
        store.update { it.copy(name = "أحمد", onboarded = true) }
    }

    private fun event(kind: EventKind, prayer: Prayer? = null, on: LocalDate = day): DayEvent =
        store.planner().fullDay(on).first { it.kind == kind && it.prayer == prayer }

    private fun nextAlarm(): Long? = alarms.scheduledAlarms.minByOrNull { it.triggerAtMs }?.triggerAtMs
    private fun ms(z: ZonedDateTime) = z.toInstant().toEpochMilli()
    private val Notification.title get() = extras.getString(Notification.EXTRA_TITLE)

    @Test
    fun eachAlarmDeliversItsReminderAndArmsTheNext() {
        val start = event(EventKind.ADHAN, Prayer.FAJR).at.minusMinutes(1)
        Scheduler.reschedule(context, start)
        val expected = store.planner().upcoming(start).filter { it.at.toLocalDate() == day }
        assertTrue(expected.size > 20)
        for (e in expected.distinctBy { it.at }) {
            assertEquals(ms(e.at), nextAlarm(), "المنبّه التالي يجب أن يكون ${e.id}")
            Scheduler.deliverDue(context, e.at.plusSeconds(1))
            assertNotNull(notifications.getNotification(Notifier.slot(e)), e.id)
            assertEquals(1, alarms.scheduledAlarms.size)
        }
    }

    @Test
    fun prayerStagesShareOneNotificationAndStayQuietInTheMosque() {
        val channels = listOf(EventKind.ADHAN to "adhan", EventKind.BETWEEN to "silent", EventKind.AFTER_PRAYER to "silent")
        for ((kind, channel) in channels) {
            Scheduler.deliverDue(context, event(kind, Prayer.DHUHR).at)
            assertEquals(1, notifications.size())
            assertEquals(channel, notifications.allNotifications.single().channelId)
        }
        val m = context.getSystemService(NotificationManager::class.java)
        assertEquals(NotificationManager.IMPORTANCE_LOW, m.getNotificationChannel("silent").importance)
    }

    @Test
    fun theFriendUsesTheName() {
        Scheduler.deliverDue(context, event(EventKind.DUHA).at)
        assertTrue(notifications.allNotifications.single().run { title!! + extras.getString(Notification.EXTRA_TEXT) }.isNotBlank())
        val named = (0L..2).map { app.rafeeq.core.Phrases.of(event(EventKind.DUHA, on = day.plusDays(it)), "أحمد").title }
        assertTrue(named.any { "أحمد" in it })
    }

    @Test
    fun markingPrayerFromTheNotificationSilencesItsCheck() {
        val adhan = event(EventKind.ADHAN, Prayer.ASR)
        Notifier.show(context, adhan, "أحمد", adhan.at)
        val done = notifications.allNotifications.single().actions.first()
        assertEquals("صلّيت", done.title)
        ReminderReceiver().onReceive(context, shadowOf(done.actionIntent).savedIntent)
        assertTrue(adhan.id in store.done.value)
        assertEquals(0, notifications.size())

        Scheduler.deliverDue(context, event(EventKind.PRAYER_CHECK, Prayer.ASR).at)
        assertEquals(0, notifications.size())
        // وصلاة لم تُعلَّم يصل تنبيهها.
        Scheduler.deliverDue(context, event(EventKind.PRAYER_CHECK, Prayer.MAGHRIB).at)
        assertEquals(1, notifications.size())
    }

    @Test
    fun snoozeArmsAnExtraAlarm() {
        val duha = event(EventKind.DUHA)
        Notifier.show(context, duha, "", duha.at)
        val snooze = notifications.allNotifications.single().actions.last()
        ReminderReceiver().onReceive(context, shadowOf(snooze.actionIntent).savedIntent)
        assertEquals(0, notifications.size())
        val again = alarms.scheduledAlarms.map { shadowOf(it.operation).savedIntent }.single { it.action == ReminderReceiver.ACTION_AGAIN }
        assertEquals(duha.id, again.getStringExtra(ReminderReceiver.EXTRA_EVENT))
    }

    @Test
    fun staleRemindersAreNotShownAfterThePhoneWasOff() {
        val duha = event(EventKind.DUHA)
        Scheduler.deliverDue(context, duha.at.plusMinutes(25))
        assertNull(notifications.getNotification(Notifier.slot(duha)))
    }

    @Test
    fun turnedOffGroupsStaySilent() {
        store.update { it.copy(enabled = CompanionLevel.CALM.groups) }
        Scheduler.deliverDue(context, event(EventKind.DUHA).at)
        assertEquals(0, notifications.size())
    }

    @Test
    fun withoutExactAlarmPermissionItStillSchedules() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        Scheduler.reschedule(context, day.atStartOfDay(java.time.ZoneId.of("Asia/Riyadh")))
        assertNotNull(nextAlarm())
    }

    @Test
    fun settingsSurviveARestart() {
        store.update { it.copy(enabled = setOf(ReminderGroup.DUHA), leaveHomeTime = java.time.LocalTime.of(6, 45), iqamaMinutes = it.iqamaMinutes + (Prayer.ISHA to 30)) }
        store.setDuas(listOf("اللهم اشفِ أمي"))
        store.setDone(event(EventKind.DUHA).doneId, true)
        val before = store.settings.value
        resetStore()
        val again = Store.get(context)
        assertEquals(before, again.settings.value)
        assertEquals(listOf("اللهم اشفِ أمي"), again.duas.value)
    }

    @Test
    fun streakCountsOnlyFullDays() {
        fun pray(d: LocalDate, n: Int = 5) = Prayer.entries.take(n).map { "$d|ADHAN|$it" }
        val done = (pray(day.minusDays(1)) + pray(day.minusDays(2)) + pray(day.minusDays(3), 4) + pray(day, 2)).toSet()
        assertEquals(2, store.prayerStreak(day, done))
        assertEquals(3, store.prayerStreak(day, done + pray(day)))
        assertEquals(0, store.prayerStreak(day, emptySet()))
    }
}

/** المخزن مفرد على مستوى العملية، والاختبارات تتشارك العملية. */
fun resetStore() {
    val field = Store::class.java.getDeclaredField("instance").apply { isAccessible = true }
    field.set(null, null)
}
