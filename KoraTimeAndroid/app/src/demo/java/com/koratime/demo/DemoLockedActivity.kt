package com.koratime.demo

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.koratime.MainActivity
import com.koratime.R
import com.koratime.core.LangManager
import com.koratime.core.Settings
import java.util.Locale
import kotlin.concurrent.thread

/**
 * شاشة نسخة العرض حين لا يُسمح بالدخول: تحقق أول مرة، أو لا إنترنت، أو انتهت
 * المدة. لا زرّ يتجاوزها؛ إن مدّد البائع العرض من ملف التحكم تفتح التطبيق.
 */
class DemoLockedActivity : ComponentActivity() {
    companion object {
        /** طلب الفتح الأصلي (التبويب وغيره) يُمرَّر للتطبيق حين يُسمح بالدخول. */
        const val NEXT_EXTRAS = "kt_demo_next"
    }

    private var status by mutableStateOf(DemoState.status())
    private var checking by mutableStateOf(false)

    // لغة التطبيق (العربية افتراضياً) تُفرض على هذه الشاشة مباشرة: قد تفتح قبل
    // الشاشة الرئيسية التي تضبط لغة التطبيق، فتظهر بلغة الجهاز
    override fun attachBaseContext(newBase: Context) {
        val code = LangManager.current(Settings(newBase)).code
        val config = Configuration(newBase.resources.configuration).apply { setLocale(Locale(code)) }
        super.attachBaseContext(newBase.createConfigurationContext(config))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            BackHandler { finishAffinity() }
            LockScreen(
                status = status,
                checking = checking,
                message = DemoState.message(),
                onRetry = ::recheck,
                onClose = { finishAffinity() }
            )
        }
    }

    override fun onResume() {
        super.onResume()
        recheck()
    }

    private fun recheck() {
        if (checking) return
        checking = true
        thread(name = "demo-check") {
            DemoState.refresh()
            runOnUiThread {
                checking = false
                status = DemoState.status()
                if (status == DemoState.Status.ACTIVE) {
                    startActivity(
                        Intent(this, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                            .apply { intent.getBundleExtra(NEXT_EXTRAS)?.let { putExtras(it) } }
                    )
                    finish()
                }
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun LockScreen(
    status: DemoState.Status,
    checking: Boolean,
    message: String,
    onRetry: () -> Unit,
    onClose: () -> Unit
) {
    val accent = Color(0xFF2D8CFF)
    Column(
        modifier = Modifier.fillMaxSize().background(Color.Black).padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(stringResource(R.string.app_name), color = Color(0xFFA2A3AA), fontSize = 14.sp)
        Spacer(Modifier.height(18.dp))
        when {
            status == DemoState.Status.ENDED -> {
                Text(
                    stringResource(R.string.demo_ended_title),
                    color = Color(0xFFF2F2F2), fontSize = 22.sp, fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    message.ifBlank { stringResource(R.string.demo_ended_message) },
                    color = Color(0xFFA2A3AA), fontSize = 15.sp, textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(28.dp))
                Button(onClick = onClose, colors = ButtonDefaults.buttonColors(containerColor = accent)) {
                    Text(stringResource(R.string.demo_close), color = Color.White)
                }
            }

            checking -> {
                CircularProgressIndicator(color = accent, modifier = Modifier.size(36.dp))
                Spacer(Modifier.height(16.dp))
                Text(stringResource(R.string.demo_checking), color = Color(0xFFA2A3AA), fontSize = 15.sp)
            }

            else -> {
                Text(
                    stringResource(R.string.demo_offline_title),
                    color = Color(0xFFF2F2F2), fontSize = 20.sp, fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    stringResource(R.string.demo_offline_message),
                    color = Color(0xFFA2A3AA), fontSize = 15.sp, textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(28.dp))
                Button(onClick = onRetry, colors = ButtonDefaults.buttonColors(containerColor = accent)) {
                    Text(stringResource(R.string.demo_retry), color = Color.White)
                }
            }
        }
    }
}
