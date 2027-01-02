package app.rafeeq

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings as SystemSettings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import app.rafeeq.core.Adhkar
import app.rafeeq.core.Cities
import app.rafeeq.core.EventKind
import app.rafeeq.core.GeoPoint
import app.rafeeq.core.Settings
import app.rafeeq.data.Locator
import app.rafeeq.data.Store
import app.rafeeq.notify.HomeWatch
import app.rafeeq.notify.Notifier
import app.rafeeq.notify.Scheduler
import app.rafeeq.ui.DeckScreen
import app.rafeeq.ui.Glyph
import app.rafeeq.ui.LibraryScreen
import app.rafeeq.ui.OnboardingScreen
import app.rafeeq.ui.RafeeqTheme
import app.rafeeq.ui.SettingsActions
import app.rafeeq.ui.SettingsScreen
import app.rafeeq.ui.TasbihScreen
import app.rafeeq.ui.TodayScreen
import app.rafeeq.ui.Warning
import app.rafeeq.ui.at
import app.rafeeq.ui.isMoment
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity(), SettingsActions {
    private val store by lazy { Store.get(this) }

    /** المجموعة المفتوحة، ومعها معرّف التذكير الذي فتحها إن وُجد. */
    private var openDeck by mutableStateOf<String?>(null)
    private var openEvent by mutableStateOf<String?>(null)
    private var resumed by mutableIntStateOf(0)

    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { resumed++ }
    private val askLocation = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { locateNow() }
    private val askHomeLocation = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r[Manifest.permission.ACCESS_FINE_LOCATION] == true) setHome() else toast("أحتاج الموقع الدقيق لأعرف متى تطلع من البيت.")
    }
    private val askBackground = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) setHome() else toast("اختر «السماح طوال الوقت» حتى أنبّهك والتطبيق مقفل.")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) readIntent(intent) else {
            openDeck = savedInstanceState.getString(EXTRA_DECK)
            openEvent = savedInstanceState.getString(EXTRA_EVENT)
        }
        setContent { RafeeqTheme { Root() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(EXTRA_DECK, openDeck)
        outState.putString(EXTRA_EVENT, openEvent)
    }

    override fun onResume() {
        super.onResume()
        resumed++
    }

    private fun readIntent(i: Intent) {
        openDeck = i.getStringExtra(EXTRA_DECK) ?: return
        openEvent = i.getStringExtra(EXTRA_EVENT)
    }

    @Composable
    private fun Root() {
        val settings by store.settings.collectAsState()
        val done by store.done.collectAsState()
        val duas by store.duas.collectAsState()
        val home by store.home.collectAsState()
        val scale by store.textScale.collectAsState()
        var now by rememberSaveable { mutableStateOf(ZonedDateTime.now()) }
        LaunchedEffect(resumed) { while (true) { now = ZonedDateTime.now(); delay(60_000L - System.currentTimeMillis() % 60_000) } }

        if (!settings.onboarded) {
            OnboardingScreen(settings, this) {
                update { it.copy(onboarded = true) }
                // قبل أندرويد 13 التنبيهات مسموحة من التثبيت
                if (!Notifier.allowed(this)) requestNotifications()
            }
            return
        }

        val local = now.withZoneSameInstant(ZoneId.of(settings.zone))
        val momentsDay = remember(settings, local) { store.planner().dayFromFajr(local) }
        val moments by store.moments.collectAsState()
        // فوق شاشة الأذكار، حتى ترجع منها إلى موضعك نفسه
        val page = rememberLazyListState()
        val momentsRow = rememberLazyListState()

        val deck = openDeck?.let(Adhkar::deck)
        if (deck != null) {
            val close = { openDeck = null; openEvent = null }
            BackHandler(onBack = close)
            DeckScreen(deck, duas, scale, store::setTextScale, store::setDuas, close) {
                // إنهاء أذكار الصلاة لا يعني أن الصلاة نفسها صُلّيت؛ تلك يعلّمها صاحبها.
                openEvent?.takeIf { "|${EventKind.ADHAN}" !in it }?.let { mark(it, true) }
                if (isMoment(deck.id)) {
                    store.finishMoment(momentsDay, deck.id)
                    momentsRow.requestScrollToItem(0)
                }
                close()
            }
            return
        }

        var tab by rememberSaveable { mutableIntStateOf(0) }
        BackHandler(tab != 0) { tab = 0 }
        Scaffold(
            contentWindowInsets = WindowInsets(0),
            bottomBar = {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                    TABS.forEachIndexed { i, (label, icon) ->
                        NavigationBarItem(i == tab, { tab = i }, { Glyph(icon) }, label = { Text(label) })
                    }
                }
            },
        ) { p ->
            Box(Modifier.fillMaxSize().padding(p)) {
                when (tab) {
                    0 -> TodayScreen(
                        settings, local, done, store.prayerStreak(local.toLocalDate(), done), remember(resumed) { warning() }, ::fix,
                        finishedMoments = moments.takeIf { it.first == momentsDay }?.second.orEmpty(), page = page, momentsRow = momentsRow,
                        onOpen = { d, e -> openDeck = d; openEvent = e?.id },
                        onToggle = { mark(it.id, it.id !in done) },
                    )
                    1 -> LibraryScreen { openDeck = it; openEvent = null }
                    2 -> TasbihScreen({ store.tasbihToday(local.toLocalDate()) }) { store.addTasbih(local.toLocalDate()) }
                    3 -> SettingsScreen(settings, home != null, this@MainActivity)
                }
            }
        }
    }

    private fun warning(): Warning? = when {
        !Notifier.allowed(this) -> Warning.NOTIFICATIONS
        !Scheduler.exactAllowed(this) -> Warning.EXACT_ALARMS
        else -> null
    }

    private fun mark(id: String, value: Boolean) {
        store.setDone(id, value)
        Scheduler.reschedule(this)
    }

    private fun fix(w: Warning) = when (w) {
        Warning.NOTIFICATIONS -> requestNotifications()
        Warning.EXACT_ALARMS -> if (Build.VERSION.SDK_INT >= 31) open(SystemSettings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")) else Unit
    }

    private fun requestNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && (!shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS) || !asked)) {
            asked = true
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else open(SystemSettings.ACTION_APP_NOTIFICATION_SETTINGS)
    }
    private var asked = false

    private fun open(action: String, data: Uri? = null) {
        runCatching { startActivity(Intent(action, data).putExtra(SystemSettings.EXTRA_APP_PACKAGE, packageName)) }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    // ─── SettingsActions ───

    override fun update(change: (Settings) -> Settings) {
        store.update(change)
        if (store.settings.value.onboarded) Scheduler.reschedule(this)
    }

    override fun locate() {
        if (Locator.permitted(this)) locateNow() else askLocation.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    private fun locateNow() = Locator.once(this) { p ->
        if (p == null) return@once toast("ما قدرت أحدد موقعك. شغّل الموقع أو اختر المدينة.")
        val city = Cities.nearest(p)
        // الحساب على إحداثياتك الفعلية، ومن أقرب مدينة الاسم وطريقة التقويم المعتمدة عندهم.
        update { (if (city != null) it.at(city) else it.copy(placeName = "موقعك")).copy(point = p, zone = ZoneId.systemDefault().id) }
        toast(if (city != null) "تم، أنت قريب من ${city.name}." else "تم. راجع طريقة حساب المواقيت في الإعدادات.")
    }

    override fun setHome() {
        val fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        when {
            !fine -> askHomeLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            !HomeWatch.permitted(this) -> askBackground.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            else -> Locator.once(this) { p: GeoPoint? ->
                if (p == null) toast("ما قدرت أحدد موقعك. شغّل الموقع وجرّب مرة ثانية.")
                else HomeWatch.start(this, p) { ok -> toast(if (ok) "حفظت مكان بيتك." else "جوالك ما يدعم هذه الميزة. استخدم «طلعتك للدوام» بدلها.") }
            }
        }
    }

    override fun clearHome() = HomeWatch.stop(this)

    override fun openAdhanSound() {
        runCatching {
            startActivity(
                Intent(SystemSettings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(SystemSettings.EXTRA_APP_PACKAGE, packageName)
                    .putExtra(SystemSettings.EXTRA_CHANNEL_ID, Notifier.CHANNEL_ADHAN),
            )
        }
    }

    override fun testReminder() {
        if (!Notifier.allowed(this)) return requestNotifications()
        val now = ZonedDateTime.now()
        val planner = store.planner()
        val e = planner.now(now) ?: planner.fullDay(now.toLocalDate()).first { it.kind == EventKind.DUHA }
        Notifier.show(this, e, store.settings.value.name, now)
    }

    companion object {
        const val EXTRA_DECK = "deck"
        const val EXTRA_EVENT = "event"
        private val TABS = listOf(
            "يومي" to R.drawable.ic_today, "الأذكار" to R.drawable.ic_book,
            "المسبحة" to R.drawable.ic_beads, "الإعدادات" to R.drawable.ic_settings,
        )
    }
}
