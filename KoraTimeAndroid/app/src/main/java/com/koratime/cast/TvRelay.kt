package com.koratime.cast

import com.koratime.core.Perf
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * الجوال يسحب القناة ويقدّمها للتلفزيون بثّاً متّصلاً (MPEG-TS) على الشبكة
 * المنزلية.
 *
 * مشغّلات DLNA في التلفزيونات (سامسونج وTCL وغيرها) لا تفهم البثّ الحيّ بصيغة
 * HLS: تقرأ قائمة المقاطع مرة واحدة، فتعرض ما فيها (دقائق) ثم «يتعذر عرض مورد
 * الوسائط». هنا الجوال هو من يجدّد القائمة وينزّل المقاطع الجديدة ويفكّ
 * تشفيرها ويرسلها متتابعة في اتصال واحد لا ينتهي، فيراها التلفزيون قناة بثّ
 * عادية بلا قوائم. ويرسل معها اسم البرنامج والترويسات التي تطلبها بعض الخوادم
 * ولا يستطيع التلفزيون إرسالها.
 *
 * يعمل ما دامت خدمة TvCastService قائمة (الجوال صاحٍ على الواي فاي).
 */
object TvRelay {

    data class Source(val url: String, val headers: Map<String, String>, val userAgent: String)

    @Volatile private var server: ServerSocket? = null
    @Volatile private var source: Source? = null
    @Volatile private var generation = 0
    private val pool = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "KoraTime-relay").apply { isDaemon = true }
    }

    const val MIME = "video/mp2t"

    /**
     * يجهّز البثّ ويُرجع الرابط الذي يُرسل للتلفزيون، أو null إن لم تكن القناة
     * من النوع الذي يُنقل هكذا (مقاطع fMP4، أو صوت منفصل، أو تشفير غير AES‑128)
     * فتُرسل كما هي.
     */
    fun prepare(tvHost: String, channel: Source, hls: Boolean = true): String? {
        val probe = runCatching { resolve(channel) }.getOrNull() ?: return null
        if (!probe.supported) {
            TvLog.add("relay: ${probe.reason}")
            return null
        }
        val local = localAddressFor(tvHost) ?: return null
        val socket = server?.takeIf { !it.isClosed } ?: runCatching {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(0))
            }
        }.getOrNull()?.also { created ->
            server = created
            pool.execute { acceptLoop(created) }
        } ?: return null
        source = channel
        generation++
        val base = "http://${local.hostAddress}:${socket.localPort}"
        if (!hls) return "$base/live/$generation.ts"
        vod = Vod(
            channel = channel,
            mediaUrl = probe.url,
            seconds = probe.averageSeconds,
            // يبدأ قبل المباشر بعشرين ثانية تقريباً (٣ مقاطع على الأقل): التلفزيون
            // يملأ مخزونه منها فوراً، ثم يبقى طلبه دائماً لمقطع صدر فعلاً. كان يبدأ
            // قبل المباشر بمقطعين فينتظر كل طلب حتى طول مقطع كامل، ومشغّلات كثيرة
            // تستسلم بعد ٨ ثوانٍ انتظار («يتعذر عرض مورد الوسائط» بعد ثوانٍ)
            base = probe.segments.last().sequence - (startBack(probe) - 1),
            root = base,
            generation = generation
        ).also { it.playlist = probe; it.fetchedAt = System.currentTimeMillis() }
        TvLog.add("relay: ${probe.segments.size} seg × ${"%.1f".format(Locale.US, probe.averageSeconds)}s")
        return "$base/live/$generation.m3u8"
    }

    fun stop() {
        source = null
        vod = null
        generation++
        runCatching { server?.close() }
        server = null
    }

    /** عنوان الجوال على الشبكة التي فيها التلفزيون (لا يُرسل شيئاً فعلاً). */
    private fun localAddressFor(tvHost: String): InetAddress? = runCatching {
        DatagramSocket().use { socket ->
            socket.connect(InetAddress.getByName(tvHost), 1900)
            socket.localAddress?.takeIf { !it.isAnyLocalAddress }
        }
    }.getOrNull()

    private fun acceptLoop(socket: ServerSocket) {
        while (!socket.isClosed) {
            val client = runCatching { socket.accept() }.getOrNull() ?: break
            pool.execute { serve(client) }
        }
    }

    private fun serve(client: Socket) {
        client.use { connection ->
            runCatching {
                connection.soTimeout = 15_000
                connection.tcpNoDelay = true
                val reader = BufferedReader(InputStreamReader(connection.getInputStream()))
                val requestLine = reader.readLine() ?: return
                var range: String? = null
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                    if (line.startsWith("Range:", ignoreCase = true)) range = line.substringAfter(':').trim()
                }
                val method = requestLine.substringBefore(' ')
                val path = requestLine.substringAfter(' ').substringBefore(' ')
                val out = connection.getOutputStream()
                val head = method.equals("HEAD", ignoreCase = true)
                if (path.endsWith(".m3u8") || path.startsWith("/seg/")) {
                    serveVod(path, head, range, out)
                    return
                }
                val wanted = path.substringAfter("/live/").substringBefore(".ts").toIntOrNull()
                val current = source
                if (current == null || wanted != generation) {
                    out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                    return
                }
                out.write(
                    ("HTTP/1.1 200 OK\r\n" +
                        "Content-Type: $MIME\r\n" +
                        "Connection: close\r\n" +
                        "Cache-Control: no-cache\r\n" +
                        "transferMode.dlna.org: Streaming\r\n" +
                        "contentFeatures.dlna.org: ${Dlna.TS_FEATURES}\r\n" +
                        "Server: KoraTime\r\n\r\n").toByteArray()
                )
                out.flush()
                if (method.equals("HEAD", ignoreCase = true)) return
                Perf.log("relay client ${connection.inetAddress.hostAddress}")
                pump(current, wanted, out)
            }
        }
    }

    // ————— قراءة HLS —————

    private class Segment(val url: String, val sequence: Long, val key: Key?)
    private class Key(val uri: String, val iv: ByteArray?)
    private class Media(
        val url: String,
        val targetSeconds: Int,
        val segments: List<Segment>,
        val ended: Boolean,
        val supported: Boolean,
        val reason: String,
        val averageSeconds: Double = targetSeconds.toDouble()
    )

    /** من رابط القناة إلى قائمة المقاطع الفعلية (أعلى جودة حتى ٨ م.ب/ث). */
    private fun resolve(channel: Source): Media {
        val (finalUrl, body) = get(channel.url, channel)
        if (!body.contains("#EXTM3U")) return Media(finalUrl, 6, emptyList(), false, false, "not hls")
        if (!body.contains("#EXT-X-STREAM-INF")) return media(finalUrl, body)
        if (Regex("#EXT-X-MEDIA:[^\\n]*TYPE=AUDIO[^\\n]*URI=").containsMatchIn(body)) {
            return Media(finalUrl, 6, emptyList(), false, false, "separate audio")
        }
        val lines = body.lines()
        val variants = mutableListOf<Pair<Long, String>>()
        lines.forEachIndexed { index, line ->
            if (line.startsWith("#EXT-X-STREAM-INF")) {
                val bandwidth = Regex("BANDWIDTH=(\\d+)").find(line)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                val uri = lines.drop(index + 1).firstOrNull { it.isNotBlank() && !it.startsWith("#") }?.trim()
                if (uri != null) variants += bandwidth to URL(URL(finalUrl), uri).toString()
            }
        }
        val pick = variants.filter { it.first in 1..8_000_000 }.maxByOrNull { it.first }
            ?: variants.minByOrNull { it.first }
            ?: return Media(finalUrl, 6, emptyList(), false, false, "no variants")
        val (mediaUrl, mediaBody) = get(pick.second, channel)
        return media(mediaUrl, mediaBody)
    }

    private fun media(url: String, body: String): Media {
        if (body.contains("#EXT-X-MAP")) return Media(url, 6, emptyList(), false, false, "fmp4")
        if (body.contains("METHOD=SAMPLE-AES")) return Media(url, 6, emptyList(), false, false, "sample-aes")
        val target = Regex("#EXT-X-TARGETDURATION:(\\d+)").find(body)?.groupValues?.get(1)?.toIntOrNull() ?: 6
        var sequence = Regex("#EXT-X-MEDIA-SEQUENCE:(\\d+)").find(body)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        var key: Key? = null
        val segments = mutableListOf<Segment>()
        var pendingSegment = false
        var total = 0.0
        for (raw in body.lines()) {
            val line = raw.trim()
            when {
                line.startsWith("#EXT-X-KEY") -> {
                    key = if (line.contains("METHOD=NONE")) null else {
                        val uri = Regex("URI=\"([^\"]+)\"").find(line)?.groupValues?.get(1)
                        val iv = Regex("IV=0[xX]([0-9a-fA-F]+)").find(line)?.groupValues?.get(1)?.let(::hex)
                        uri?.let { Key(URL(URL(url), it).toString(), iv) }
                    }
                }
                line.startsWith("#EXTINF") -> {
                    pendingSegment = true
                    total += line.substringAfter(':').substringBefore(',').toDoubleOrNull() ?: target.toDouble()
                }
                line.isNotEmpty() && !line.startsWith("#") && pendingSegment -> {
                    segments += Segment(URL(URL(url), line).toString(), sequence++, key)
                    pendingSegment = false
                }
            }
        }
        val average = if (segments.isEmpty()) target.toDouble() else (total / segments.size).coerceIn(1.0, 30.0)
        return Media(url, target, segments, body.contains("#EXT-X-ENDLIST"), segments.isNotEmpty(), "ok", average)
    }

    /** ينزّل المقاطع الجديدة ويرسلها للتلفزيون حتى يغلق الاتصال أو يتغيّر المصدر. */
    private fun pump(channel: Source, wanted: Int, out: OutputStream) {
        var mediaUrl: String? = null
        var last = -1L
        var failures = 0
        val keys = HashMap<String, ByteArray>()
        while (wanted == generation && source == channel) {
            val playlist = try {
                if (mediaUrl == null) resolve(channel).also { mediaUrl = it.url }
                else get(mediaUrl!!, channel).let { (finalUrl, body) -> media(finalUrl, body) }
            } catch (_: Exception) {
                null
            }
            if (playlist == null || playlist.segments.isEmpty()) {
                // الرابط انتهت صلاحيته أو تعثّر الخادم: من رابط القناة الأصلي من جديد
                mediaUrl = null
                if (++failures > 20) return
                Thread.sleep(1_000)
                continue
            }
            val fresh = if (last < 0) {
                // البداية: قرب المباشر (آخر مقطعين) لا أول القائمة؛ التلفزيون
                // يخزّن ثوانيَ من عنده فوقها
                playlist.segments.takeLast(2)
            } else {
                playlist.segments.filter { it.sequence > last }
            }
            var wrote = false
            for (segment in fresh) {
                if (wanted != generation) return
                val bytes = try {
                    download(segment, channel, keys)
                } catch (_: Exception) {
                    mediaUrl = null
                    null
                } ?: break
                try {
                    out.write(bytes)
                    out.flush()
                } catch (_: Exception) {
                    return   // التلفزيون أغلق الاتصال
                }
                last = segment.sequence
                wrote = true
                failures = 0
            }
            if (playlist.ended && !wrote) return
            if (!wrote) Thread.sleep((playlist.targetSeconds * 500L).coerceIn(1_000, 5_000))
        }
    }

    private fun download(segment: Segment, channel: Source, keys: HashMap<String, ByteArray>): ByteArray {
        val data = bytes(segment.url, channel)
        val key = segment.key ?: return data
        val secret = keys.getOrPut(key.uri) { bytes(key.uri, channel) }
        val iv = key.iv ?: ByteArray(16).also { iv ->
            var value = segment.sequence
            for (i in 15 downTo 8) {
                iv[i] = (value and 0xff).toByte()
                value = value shr 8
            }
        }
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(secret, "AES"), IvParameterSpec(iv.copyOf(16)))
        return cipher.doFinal(data)
    }

    private fun open(url: String, channel: Source): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8_000
            readTimeout = 15_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", channel.userAgent)
            channel.headers.forEach { (name, value) -> setRequestProperty(name, value) }
        }

    private fun get(url: String, channel: Source): Pair<String, String> {
        val connection = open(url, channel)
        try {
            val code = connection.responseCode
            if (code !in 200..299) error("HTTP $code")
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            return connection.url.toString() to body
        } finally {
            connection.disconnect()
        }
    }

    private fun bytes(url: String, channel: Source): ByteArray {
        val connection = open(url, channel)
        try {
            val code = connection.responseCode
            if (code !in 200..299) error("HTTP $code")
            return connection.inputStream.use { it.readBytes() }
        } finally {
            connection.disconnect()
        }
    }

    // ————— قائمة طويلة ثابتة (HLS) —————
    //
    // مشغّلات التلفزيونات تعرض HLS جيداً لكنها لا تعيد قراءة قائمة البثّ الحيّ،
    // فتقف حين تنتهي المقاطع التي قرأتها أول مرة (٦ دقائق تقريباً). هنا تُعطى
    // قائمة «مسجّلة» طولها ست ساعات لا تحتاج تجديداً، وكل مقطع فيها يجلبه
    // الجوال من البثّ الحيّ لحظة يطلبه التلفزيون: المقطع n هو المقطع الحيّ
    // base+n. الجوال هو من يجدّد القائمة ويتابع الروابط وتشفيرها.

    private class Vod(
        val channel: Source,
        @Volatile var mediaUrl: String?,
        val seconds: Double,
        @Volatile var base: Long,
        val root: String,
        val generation: Int
    ) {
        @Volatile var playlist: Media? = null
        @Volatile var fetchedAt = 0L
        val cache = LinkedHashMap<Long, ByteArray>()
        val keys = HashMap<String, ByteArray>()
    }

    @Volatile private var vod: Vod? = null

    /** كم مقطعاً قبل المباشر يبدأ التلفزيون: ~٢٠ ثانية، ٣ على الأقل، وفي حدود المتاح. */
    private fun startBack(media: Media): Int =
        kotlin.math.ceil(20.0 / media.averageSeconds).toInt().coerceAtLeast(3).coerceAtMost(media.segments.size)

    private fun serveVod(path: String, head: Boolean, range: String?, out: OutputStream) {
        val v = vod
        val gen = path.removePrefix("/live/").removePrefix("/seg/").substringBefore('/').substringBefore('.').toIntOrNull()
        if (v == null || gen != v.generation) {
            out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            return
        }
        if (path.endsWith(".m3u8")) {
            val body = vodPlaylist(v).toByteArray()
            TvLog.add("TV ← playlist${if (head) " (HEAD)" else ""}")
            out.write(headers("application/vnd.apple.mpegurl", body.size.toLong()))
            if (!head) out.write(body)
            out.flush()
            return
        }
        val index = path.substringAfterLast('/').substringBefore(".ts").toIntOrNull() ?: return
        if (head) {
            out.write(headers(MIME, null))
            out.flush()
            return
        }
        val started = System.currentTimeMillis()
        val bytes = vodSegment(v, index)
        if (bytes == null) {
            TvLog.add("seg $index: no data")
            out.write("HTTP/1.1 503 Service Unavailable\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            return
        }
        TvLog.add("TV ← seg $index ${bytes.size / 1024}KB ${System.currentTimeMillis() - started}ms${range?.let { " [$it]" }.orEmpty()}")
        out.write(headers(MIME, bytes.size.toLong()))
        out.write(bytes)
        out.flush()
    }

    private fun headers(type: String, length: Long?): ByteArray =
        ("HTTP/1.1 200 OK\r\n" +
            "Content-Type: $type\r\n" +
            (length?.let { "Content-Length: $it\r\n" } ?: "") +
            "Connection: close\r\n" +
            "Cache-Control: no-cache\r\n" +
            "Server: KoraTime\r\n\r\n").toByteArray()

    private fun vodPlaylist(v: Vod): String {
        val count = (6 * 3600 / v.seconds).toInt().coerceIn(200, 8000)
        val duration = String.format(Locale.US, "%.3f", v.seconds)
        return buildString {
            append("#EXTM3U\n#EXT-X-VERSION:3\n")
            append("#EXT-X-TARGETDURATION:").append(kotlin.math.ceil(v.seconds).toInt()).append('\n')
            append("#EXT-X-MEDIA-SEQUENCE:0\n#EXT-X-PLAYLIST-TYPE:VOD\n")
            for (i in 0 until count) {
                append("#EXTINF:").append(duration).append(",\n")
                append(v.root).append("/seg/").append(v.generation).append('/').append(i).append(".ts\n")
            }
            append("#EXT-X-ENDLIST\n")
        }
    }

    /** المقطع n من القائمة الطويلة: ينتظره حتى يصدر في البثّ الحيّ (دقيقة ونصف على الأكثر). */
    private fun vodSegment(v: Vod, index: Int): ByteArray? {
        val deadline = System.currentTimeMillis() + 90_000
        while (System.currentTimeMillis() < deadline && vod === v) {
            val target = v.base + index
            synchronized(v.cache) { v.cache[target] }?.let { return it }
            val playlist = freshPlaylist(v)
            val segments = playlist?.segments.orEmpty()
            if (segments.isNotEmpty()) {
                val first = segments.first().sequence
                if (target < first) {
                    // تأخّر التلفزيون (توقّف مؤقّت طويل): يُزاح الربط فيكمل من أقدم المتاح
                    v.base = first + 1 - index
                    TvLog.add("seg $index: behind live, skip ahead")
                    continue
                }
                val segment = segments.firstOrNull { it.sequence == target }
                if (segment != null) {
                    val bytes = try {
                        synchronized(v.keys) { download(segment, v.channel, v.keys) }
                    } catch (error: Exception) {
                        TvLog.add("seg $index: ${error.message}")
                        v.mediaUrl = null
                        null
                    }
                    if (bytes != null) {
                        synchronized(v.cache) {
                            v.cache[target] = bytes
                            while (v.cache.size > 8) v.cache.remove(v.cache.keys.first())
                        }
                        return bytes
                    }
                }
            }
            Thread.sleep(500)
        }
        return null
    }

    /** قائمة المقاطع الحيّة، تُجدَّد كل نصف مقطع على الأكثر، ومن رابط القناة إن انتهت صلاحيتها. */
    private fun freshPlaylist(v: Vod): Media? {
        synchronized(v) {
        val now = System.currentTimeMillis()
        val current = v.playlist
        if (current != null && now - v.fetchedAt < maxOf(1_000L, (v.seconds * 500).toLong())) return current
        val fresh = try {
            val url = v.mediaUrl
            if (url == null) resolve(v.channel).also { v.mediaUrl = it.url }
            else get(url, v.channel).let { (finalUrl, body) -> media(finalUrl, body) }
        } catch (error: Exception) {
            TvLog.add("playlist: ${error.message}")
            null
        }
        if (fresh == null || fresh.segments.isEmpty()) {
            v.mediaUrl = null
            return current
        }
        v.playlist = fresh
        v.fetchedAt = now
        return fresh
        }
    }

    private fun hex(text: String): ByteArray {
        val clean = text.padStart(32, '0').takeLast(32)
        return ByteArray(16) { i -> clean.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }
}
