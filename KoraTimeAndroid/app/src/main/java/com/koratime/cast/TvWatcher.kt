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


    /**
     * يرسل القناة للتلفزيون ويبدأ متابعته. الأفضل أن يقدّمها الجوال بثّاً متّصلاً
     * (TvRelay)؛ إن لم تكن من النوع المناسب أو رفضها التلفزيون تُرسل كما هي.
     */
    suspend fun send(
        context: Context,
        target: Dlna.Renderer,
        source: TvRelay.Source,
        title: String,
        onAttempt: (Int) -> Unit
    ): Boolean {
        val app = context.applicationContext
        stop(app, stopTv = false)
        // الخدمة قبل التجهيز: هي ما يُبقي الجوال صاحياً ليقدّم البثّ
        renderer = target
        tvName = target.name
        channelName = title
        TvLog.clear()
        TvLog.add("TV: ${target.name}${target.model.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()}")
        TvLog.add("phone: Android ${android.os.Build.VERSION.RELEASE} · ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}")
        TvLog.add("channel: $title · ${runCatching { java.net.URL(source.url).host }.getOrDefault("?")}")
        runCatching { ContextCompat.startForegroundService(app, Intent(app, TvCastService::class.java)) }
            .onFailure { TvLog.add("keep-awake service: ${it.message}") }
        val tvHost = runCatching { java.net.URL(target.controlUrl).host }.getOrNull()
        val relayUrl = tvHost?.let {
            kotlinx.coroutines.withContext(Dispatchers.IO) { TvRelay.prepare(it, source, hls = true) }
        }
        if (relayUrl != null) {
            TvLog.add("send via phone → ${target.name}")
            if (Dlna.play(target, relayUrl, title, Dlna.HLS_MIME, attempts = 2, onAttempt = onAttempt)) {
                TvLog.add("TV playing (via phone)")
                watch(app, target, relayUrl, title, Dlna.HLS_MIME, viaPhone = true)
                return true
            }
            TvLog.add("TV refused the phone stream")
            TvRelay.stop()
        }
        TvLog.add("send direct link → ${target.name}")
        if (Dlna.play(target, source.url, title, onAttempt = onAttempt)) {
            TvLog.add("TV playing (direct)")
            watch(app, target, source.url, title, Dlna.HLS_MIME)
            return true
        }
        clear(app)
        return false
    }

    private fun watch(
        app: Context,
        target: Dlna.Renderer,
        firstUrl: String,
        title: String,
        firstMime: String,
        viaPhone: Boolean = false
    ) {
        job?.cancel()
        renderer = target
        tvName = target.name
        channelName = title
        job = scope.launch {
            val url = firstUrl
            val mime = firstMime
            var lastState: Dlna.TvState? = Dlna.TvState.PLAYING
            var restarts = 0
            var windowStart = SystemClock.elapsedRealtime()
            var stoppedChecks = 0
            var silentSince = 0L
            while (true) {
                delay(3_000)
                val state = Dlna.state(target)
                val now = SystemClock.elapsedRealtime()
                if (state != lastState) {
                    TvLog.add("TV state: ${state ?: "no answer"}")
                    lastState = state
                }
                if (state == null) {
                    // التلفزيون لا يجيب (أُطفئ أو نام): نتوقف بعد ١٠ دقائق صمت
                    if (silentSince == 0L) silentSince = now
                    if (now - silentSince > 10 * 60_000) break
                    continue
                }
                silentSince = 0L
                var failed = when (state) {
                    Dlna.TvState.ERROR -> true
                    // ٣ فحوص متتالية (٩ ثوانٍ): بعض التلفزيونات تعلن STOPPED لحظة التحميل
                    Dlna.TvState.STOPPED -> ++stoppedChecks >= 3
                    Dlna.TvState.LOADING -> false
                    Dlna.TvState.PLAYING -> false
                }
                if (state != Dlna.TvState.STOPPED) stoppedChecks = 0
                // التلفزيون ما زال يسحب القناة من الجوال: يعرض، مهما قال عن حاله.
                // إعادة الإرسال هنا هي التي تقطع صورة شغّالة
                if (failed && viaPhone && now - TvRelay.lastTvRequestAt < 8_000) {
                    TvLog.add("TV says $state but is still pulling → leave it")
                    failed = false
                    stoppedChecks = 0
                }
                // لا حكم من موضع التشغيل: تلفزيونات كثيرة لا تحدّثه في البثّ الحيّ،
                // فكان المراقب يحسبها عالقة ويوقفها ويعيدها («يشبك ويفصل»)
                if (!failed) continue
                stoppedChecks = 0
                if (now - windowStart > 15 * 60_000) {
                    windowStart = now
                    restarts = 0
                }
                if (++restarts > 8) {
                    Toast.makeText(app, AppText.get(R.string.dlna_dropped, target.name), Toast.LENGTH_LONG).show()
                    break
                }
                // التلفزيون لا يأخذ إلا رابط الجوال: الرجوع لرابط القناة الأصلي كان
                // يضع التلفزيون على الرابط الذي يفصل، ويبقى عليه حتى يُغلق التطبيق
                TvLog.add("TV $state, last pull ${(now - TvRelay.lastTvRequestAt) / 1000}s ago → resend #$restarts")
                Dlna.play(target, url, title, mime)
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
        TvRelay.stop()
        renderer = null
        tvName = null
        channelName = null
        runCatching { app.stopService(Intent(app, TvCastService::class.java)) }
    }
}
