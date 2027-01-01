package app.rafeeq

import android.Manifest
import android.app.Application
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import app.rafeeq.core.CalcMethod
import app.rafeeq.core.EventKind
import app.rafeeq.data.Store
import com.github.takahirom.roborazzi.captureRoboImage
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** التطبيق كاملًا: من أول فتح إلى فتح إشعار. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ar-rSA-w392dp-h860dp-xhdpi")
class AppFlowTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val context: Application = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        resetStore()
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    @Test
    fun firstRun() {
        ActivityScenario.launch(MainActivity::class.java).use {
            rule.onNodeWithText("وش أناديك؟").performTextInput("أحمد")
            rule.onNodeWithText("التالي").performClick()
            rule.onNodeWithText("أختار المدينة بنفسي").performClick()
            rule.onNodeWithText("ابحث").performTextInput("الخبر")
            rule.onNodeWithText("السعودية").performClick()
            rule.onNodeWithText("التالي").performClick()
            rule.onNodeWithText("متوازن").performClick()
            rule.onNodeWithText("يلا نبدأ").performClick()

            val s = Store.get(context).settings.value
            assertEquals("أحمد", s.name)
            assertEquals("الخبر", s.placeName)
            assertTrue(s.onboarded)
            rule.onNodeWithText("الصلاة القادمة").assertIsDisplayed()
            rule.onRoot().captureRoboImage("build/screens/app_home.png")
            rule.onNodeWithText("الإعدادات").performClick()
            rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("طريقة الحساب"))
            rule.onNodeWithText("طريقة الحساب").performClick()
            rule.onNodeWithText("الكويت").performClick()
            assertEquals(CalcMethod.KUWAIT, Store.get(context).settings.value.method)
            for (tab in listOf("الأذكار", "المسبحة", "الإعدادات", "يومي")) rule.onNodeWithText(tab).performClick()
            rule.onNodeWithText("طالع من البيت").performClick()
            rule.onNodeWithText("الخروج من المنزل").assertIsDisplayed()
        }
    }

    @Test
    @Config(sdk = [30])
    fun finishingOnboardingStaysInTheAppWhenNotificationsAreAlreadyAllowed() {
        ActivityScenario.launch(MainActivity::class.java).use {
            repeat(2) { rule.onNodeWithText("التالي").performClick() }
            rule.onNodeWithText("يلا نبدأ").performClick()
            rule.onNodeWithText("الصلاة القادمة").assertIsDisplayed()
            assertNull(shadowOf(context).nextStartedActivity)
        }
    }

    @Test
    fun openingAReminderLeadsToItsAdhkarAndFinishingMarksIt() {
        val store = Store.get(context)
        store.update { it.copy(onboarded = true) }
        val duha = store.planner().fullDay(LocalDate.now()).first { it.kind == EventKind.DUHA }
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DECK, duha.deck).putExtra(MainActivity.EXTRA_EVENT, duha.id)
        ActivityScenario.launch<MainActivity>(intent).use {
            rule.onNodeWithText("صلاة الضحى").assertIsDisplayed()
            rule.onNodeWithText("انتهيت").performClick()
            assertTrue(duha.id in store.done.value)
            rule.onNodeWithText("الصلاة القادمة").assertIsDisplayed()
        }
    }
}
