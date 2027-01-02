package com.koratime.matches

import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * باب واحد إلى TheSportsDB للتطبيق كله: صور اللاعبين ومباريات البطولات التي
 * لا يغطيها ESPN. مفتاحه المجاني يقبل نحو ثلاثين طلباً في الدقيقة من الجهاز
 * الواحد، فنترك بين الطلبين ٢٫١ ثانية، وإذا طلب انتظاراً طويلاً (429 مع
 * Retry-After) نتوقّف حتى ينقضي بدل أن نطرق بابه.
 */
object SportsDbGate {

    private const val SPACING_MS = 2_100L

    private val paceLock = Mutex()
    @Volatile private var nextRequest = 0L
    @Volatile private var blockedUntil = 0L
    private val cache = ConcurrentHashMap<String, Pair<Long, String>>()

    val isBlocked: Boolean get() = System.currentTimeMillis() < blockedUntil

    /** نص الرد، أو null عند تعذّره أو أثناء مهلة الانتظار. */
    suspend fun text(url: String, maxAgeSeconds: Long = 0): String? = withContext(Dispatchers.IO) {
        if (maxAgeSeconds > 0) {
            cache[url]?.let { (stamp, body) ->
                if (System.currentTimeMillis() - stamp < maxAgeSeconds * 1_000) return@withContext body
            }
        }
        for (attempt in 1..3) {
            if (isBlocked) return@withContext cache[url]?.second
            paceLock.withLock {
                val wait = nextRequest - System.currentTimeMillis()
                if (wait > 0) delay(wait)
                nextRequest = System.currentTimeMillis() + SPACING_MS
            }
            val connection = URL(url).openConnection() as HttpURLConnection
            var code = 0
            var retryAfter: Long? = null
            val body = try {
                connection.connectTimeout = 10_000
                connection.readTimeout = 12_000
                connection.setRequestProperty("User-Agent", "KoraTime/1.0 (football app)")
                code = connection.responseCode
                retryAfter = connection.getHeaderField("Retry-After")?.trim()?.toLongOrNull()
                if (code == 200) connection.inputStream.bufferedReader().use { it.readText() }
                else {
                    runCatching { connection.errorStream?.use { it.readBytes() } }
                    null
                }
            } catch (_: Exception) {
                // الاتصال يُهدم عند الخطأ فقط؛ بعد قراءة كاملة يعود للمجمّع للطلب التالي
                connection.disconnect()
                null
            }
            if (code == 200 && body != null) {
                cache[url] = System.currentTimeMillis() to body
                if (cache.size > 80) {
                    cache.entries.sortedBy { it.value.first }.take(30).forEach { cache.remove(it.key) }
                }
                return@withContext body
            }
            if (code != 429) return@withContext cache[url]?.second
            val wait = retryAfter ?: (3L * attempt)
            if (wait > 10) {
                blockedUntil = System.currentTimeMillis() + wait * 1_000
                return@withContext cache[url]?.second
            }
            delay(wait.coerceAtLeast(1) * 1_000)
        }
        cache[url]?.second
    }

    /**
     * صور TheSportsDB أصلية بأحجام كبيرة (قد تتجاوز ٥٠٠ كيلوبايت للاعب). المصدر
     * يقدّم نسخة بعرض ٢٥٠ نقطة بإضافة ‎/small‎ — تكفي الدائرة الصغيرة وتصل أسرع.
     */
    fun small(url: String?): String? {
        if (url.isNullOrBlank()) return url
        if (!url.contains("thesportsdb.com/images/")) return url
        if (url.endsWith("/small") || url.endsWith("/tiny") || url.endsWith("/medium")) return url
        return "$url/small"
    }
}
