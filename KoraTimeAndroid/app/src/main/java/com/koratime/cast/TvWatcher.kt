package com.koratime.cast

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.koratime.R
import com.koratime.core.AppText
import com.koratime.core.Perf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * يتابع التلفزيون بعد نقل القناة إليه (DLNA) ويعيدها إن وقفت.
 *
 * مشغّلات التلفزيونات تقف بعد دقائق («تعذّر») لأن رابط البثّ يتجدّد أو لأنها
 * تتعامل مع البثّ الحيّ كملف منتهٍ. الجوال يعالج هذا وحده بإعادة الطلب،
 * والتلفزيون لا. فيُسأل التلفزيون كل ٣ ثوانٍ: إن وقف، أو أعلن خطأ، أو بقي
 * موضعه واقفاً وهو «يعرض»، تُرسل القناة له من جديد.
 *
 * يعيش خارج الشاشة (ومعه خدمة في المقدّمة): قفل الجوال كان يجمّد التطبيق
 * فيموت المراقب مع أول دقيقة، وهذا ما جعل الإصلاح الأول بلا أثر.
 */
object TvWatcher {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null

    /** اسم التلفزيون ما دام المراقب يعمل، وإلا null. */
    var tvName by mutableStateOf<String?>(null)
        private set
    var channelName: String? = null
        private set
    private var renderer: Dlna.Renderer? = null

    fun start(context: Context, target: Dlna.Renderer, url: String, title: String) {
        val app = context.applicationContext
        job?.cancel()
        renderer = target
        tvName = target.name
        channelName = title
        runCatching {
            ContextCompat.startForegroundService(app, Intent(app, TvCastService::class.java))
        }
        job = scope.launch {
            var restarts = 0
            var windowStart = SystemClock.elapsedRealtime()
            var stoppedChecks = 0
            var silentSince = 0L
            var lastPosition: Long? = null
            var positionMoved = false
            var frozenChecks = 0
            while (true) {
                delay(3_000)
                val state = Dlna.state(target)
                val now = SystemClock.elapsedRealtime()
                if (state == null) {
                    // التلفزيون لا يجيب (أُطفئ أو نام): نتوقف بعد ١٠ دقائق صمت
                    if (silentSince == 0L) silentSince = now
                    if (now - silentSince > 10 * 60_000) break
                    continue
                }
                silentSince = 0L
                var failed = when (state) {
                    Dlna.TvState.ERROR -> true
                    Dlna.TvState.STOPPED -> ++stoppedChecks >= 2
                    Dlna.TvState.LOADING -> false
                    Dlna.TvState.PLAYING -> false
                }
                if (state != Dlna.TvState.STOPPED) stoppedChecks = 0
                if (state == Dlna.TvState.PLAYING) {
                    val position = Dlna.position(target)
                    if (position != null && lastPosition != null) {
                        if (position != lastPosition) {
                            positionMoved = true
                            frozenChecks = 0
                        } else if (positionMoved && ++frozenChecks >= 5) {
                            // كان يتقدّم ثم وقف ربع دقيقة وحاله «يعرض»: علِق على خطأ
                            failed = true
                        }
                    }
                    lastPosition = position
                }
                if (!failed) continue
                stoppedChecks = 0
                frozenChecks = 0
                positionMoved = false
                lastPosition = null
                if (now - windowStart > 15 * 60_000) {
                    windowStart = now
                    restarts = 0
                }
                if (++restarts > 8) {
                    Toast.makeText(app, AppText.get(R.string.dlna_dropped, target.name), Toast.LENGTH_LONG).show()
                    break
                }
                Perf.log("dlna restart $restarts on ${target.name} ($state)")
                Dlna.play(target, url, title)
            }
            if (renderer == target) clear(app)
        }
    }

    /** يوقف المراقبة؛ ومع [stopTv] يوقف التلفزيون نفسه أيضاً. */
    fun stop(context: Context, stopTv: Boolean) {
        val target = renderer
        job?.cancel()
        job = null
        clear(context.applicationContext)
        if (stopTv && target != null) scope.launch { Dlna.stop(target) }
    }

    private fun clear(app: Context) {
        renderer = null
        tvName = null
        channelName = null
        runCatching { app.stopService(Intent(app, TvCastService::class.java)) }
    }
}
