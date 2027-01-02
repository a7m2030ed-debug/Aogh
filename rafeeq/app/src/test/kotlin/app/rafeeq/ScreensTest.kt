package app.rafeeq

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import app.rafeeq.core.Adhkar
import app.rafeeq.core.Cities
import app.rafeeq.core.EventKind
import app.rafeeq.core.Prayer
import app.rafeeq.core.DayPlanner
import app.rafeeq.core.Settings
import app.rafeeq.ui.DeckScreen
import app.rafeeq.ui.LibraryScreen
import app.rafeeq.ui.MOMENTS
import app.rafeeq.ui.Moments
import app.rafeeq.ui.OnboardingScreen
import app.rafeeq.ui.RafeeqTheme
import app.rafeeq.ui.SettingsActions
import app.rafeeq.ui.SettingsScreen
import app.rafeeq.ui.TasbihScreen
import app.rafeeq.ui.TodayScreen
import app.rafeeq.ui.at
import app.rafeeq.ui.ordered
import com.github.takahirom.roborazzi.captureRoboImage
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** يرسم الشاشات فعليًا إلى build/screens، ويتأكد من التفاعل الأساسي. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ar-rSA-w392dp-h860dp-xhdpi")
class ScreensTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val settings = Settings(name = "أحمد", onboarded = true).at(Cities.all.first { it.name == "الدمام" })
    private val zone = ZoneId.of("Asia/Riyadh")
    private val noActions = object : SettingsActions {
        override fun update(change: (Settings) -> Settings) = Unit
        override fun locate() = Unit
        override fun setHome() = Unit
        override fun clearHome() = Unit
        override fun openAdhanSound() = Unit
        override fun testReminder() = Unit
    }

    private fun shot(name: String, dark: Boolean = false, content: @Composable () -> Unit) {
        rule.setContent { RafeeqTheme(dark) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() } } }
        save(name)
    }

    private fun save(name: String) = rule.onRoot().captureRoboImage("build/screens/$name.png")

    private fun today(name: String, day: LocalDate, hour: Int, minute: Int, dark: Boolean = false) {
        val done = DayPlanner(settings).fullDay(day).filter { it.kind.tracked && it.at.toLocalTime().hour < hour - 1 }.map { it.id }.toSet()
        shot(name, dark) { TodayScreen(settings, day.atTime(hour, minute).atZone(zone), done, 4, null, {}, onOpen = { _, _ -> }, onToggle = {}) }
    }

    @Test fun todayDuha() = today("today_duha", LocalDate.of(2027, 1, 3), 11, 2)
    @Test fun todayBetweenAdhanAndIqama() = today("today_between", LocalDate.of(2027, 1, 3), 14, 50)
    @Test fun todayFridayLastHour() = today("today_friday", LocalDate.of(2027, 1, 8), 16, 20)
    @Test fun todayNight() = today("today_night", LocalDate.of(2027, 1, 3), 23, 5, dark = true)
    @Test @Config(qualifiers = "ar-rSA-w320dp-h1900dp-xhdpi") fun todaySmallFull() = today("today_small", LocalDate.of(2027, 1, 3), 12, 30)

    @Test fun todayMorning() = today("today_morning", LocalDate.of(2027, 1, 3), 6, 40)

    /** الصف كله مفرودًا، لمراجعة الأسماء والأيقونات والباهت منها. */
    @Test
    @Config(qualifiers = "ar-rSA-w5200dp-h140dp-hdpi")
    fun allMoments() {
        assertEquals(MOMENTS.size, MOMENTS.map { it.deck }.toSet().size)
        for (m in MOMENTS) assertNotNull(Adhkar.deck(m.deck), m.label)
        shot("moments") { Moments(listOf("ride", "waking"), rememberLazyListState()) {} }
        assertEquals(listOf("ride", "waking"), ordered(listOf("ride", "waking")).takeLast(2).map { it.deck })
    }

    @Test fun library() = shot("library") { LibraryScreen {} }
    @Test fun tasbih() = shot("tasbih") { TasbihScreen({ 240 }, {}) }
    @Test fun onboardingName() = shot("onboarding_1") { OnboardingScreen(settings, noActions) {} }
    @Test fun onboardingLevel() = shot("onboarding_3") { OnboardingScreen(settings, noActions, startStep = 2) {} }
    @Test @Config(qualifiers = "ar-rSA-w392dp-h3000dp-xhdpi") fun settingsFull() = shot("settings") { SettingsScreen(settings, false, noActions) }

    @Test
    fun countingADhikrCompletesIt() {
        var finished = 0
        val deck = Adhkar.deck("leave_home")!!
        shot("deck_leave") { DeckScreen(deck, emptyList(), 1f, {}, {}, {}) { finished++ } }
        for (d in deck.items) rule.onNodeWithText(d.text).performClick()
        rule.onNodeWithText("تقبّل الله منك").performClick()
        assertEquals(1, finished)
    }

    @Test fun deckAfterPrayer() = shot("deck_after_prayer") { DeckScreen(Adhkar.deck("after_fajr")!!, emptyList(), 1f, {}, {}, {}) {} }
    @Test @Config(qualifiers = "ar-rSA-w392dp-h5200dp-xhdpi") fun deckFridayDark() =
        shot("deck_friday", dark = true) { DeckScreen(Adhkar.deck("friday_last_hour")!!, listOf("اللهم اشفِ أمي وارحم أبي"), 1f, {}, {}, {}) {} }
}
