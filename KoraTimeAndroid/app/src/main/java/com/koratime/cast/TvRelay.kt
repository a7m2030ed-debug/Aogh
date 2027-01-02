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
        val probe = try {
            resolve(channel)
        } catch (error: Exception) {
            TvLog.add("relay: channel link ${error.message}")
            return null
        }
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
        // رابط جديد في كل إرسال: تلفزيونات تتذكّر موضع آخر رابط فتقفز إليه
        val root = "$base/tv/$generation/${(System.nanoTime() and 0xffffff).toString(16)}"
        live = Live(channel, probe.url, root, generation, probe.targetSeconds).also { v ->
            synchronized(v) {
                append(v, probe)
                v.refreshedAt = System.currentTimeMillis()
            }
        }
        TvLog.add("relay: live ${probe.segments.size} seg × ${"%.1f".format(Locale.US, probe.averageSeconds)}s")
        return "$root/index.m3u8"
    }

    fun stop() {
        source = null
        live = null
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
                var agent: String? = null
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                    if (line.startsWith("Range:", ignoreCase = true)) range = line.substringAfter(':').trim()
                    if (line.startsWith("User-Agent:", ignoreCase = true)) agent = line.substringAfter(':').trim()
                }
                val method = requestLine.substringBefore(' ')
                val path = requestLine.substringAfter(' ').substringBefore(' ')
                val out = connection.getOutputStream()
                val head = method.equals("HEAD", ignoreCase = true)
                if (path.startsWith("/tv/")) {
                    serveLive(path, head, range, agent, out)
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

    private class Segment(val url: String, val sequence: Long, val key: Key?, val seconds: Double = 0.0)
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
        var pendingSeconds = 0.0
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
                    pendingSeconds = line.substringAfter(':').substringBefore(',').toDoubleOrNull() ?: target.toDouble()
                    total += pendingSeconds
                }
                line.isNotEmpty() && !line.startsWith("#") && pendingSegment -> {
                    segments += Segment(URL(URL(url), line).toString(), sequence++, key, pendingSeconds)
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

    // ————— قائمة بثّ حيّ من الجوال (HLS) —————
    //
    // التلفزيون يعرض رابط القناة الأصلي دقائق ثم يقف («يتعذر عرض مورد الوسائط»):
    // تنتهي صلاحية الرابط، أو يتعثّر الخادم مرة، أو يطلب ترويسات لا يرسلها.
    // هنا يأخذ التلفزيون قائمة حيّة عادية مثل الأصلية تماماً، لكنها من الجوال:
    // الجوال يجدّد القائمة الأصلية ويتابع تغيّر روابطها وتشفيرها ويرسل ترويساتها،
    // ويجهّز آخر المقاطع قبل أن تُطلب. إن تعثّر المصدر بقيت القائمة كما هي
    // ولم يرَ التلفزيون خطأً، وإن تغيّر ترقيم المصدر استمرّ ترقيم الجوال
    // بعلامة انقطاع (DISCONTINUITY) كما تفعل القنوات نفسها.

    private class Entry(val number: Long, val segment: Segment, val discontinuity: Boolean)

    private class Live(
        val channel: Source,
        @Volatile var mediaUrl: String?,
        val root: String,
        val generation: Int,
        val target: Int
    ) {
        val entries = ArrayDeque<Entry>()
        var lastSource = -1L
        var next = 0L
        var removedDiscontinuities = 0L
        @Volatile var refreshedAt = 0L
        val cache = LinkedHashMap<Long, ByteArray>()
        val keys = HashMap<String, ByteArray>()
        val download = Any()
    }

    @Volatile private var live: Live? = null

    /** آخر مرة طلب فيها التلفزيون شيئاً من الجوال (للمراقب: ما زال يعرض). */
    @Volatile var lastTvRequestAt = 0L
        private set

    private const val WINDOW = 10

    /** يضيف المقاطع الجديدة من قائمة المصدر إلى قائمة الجوال (داخل synchronized(v)). */
    private fun append(v: Live, media: Media) {
        val segments = media.segments
        if (segments.isEmpty()) return
        val first = segments.first().sequence
        val newest = segments.last().sequence
        val continuous = v.lastSource >= 0 && v.lastSource in (first - 1)..newest
        val fresh = when {
            v.lastSource < 0 -> segments.takeLast(6)
            continuous -> segments.filter { it.sequence > v.lastSource }
            // ترقيم جديد أو فجوة: من قرب المباشر، بعلامة انقطاع
            else -> segments.takeLast(3)
        }
        fresh.forEachIndexed { i, segment ->
            v.entries.addLast(Entry(v.next++, segment, discontinuity = i == 0 && v.lastSource >= 0 && !continuous))
        }
        if (fresh.isNotEmpty() && v.lastSource >= 0 && !continuous) TvLog.add("source renumbered → continue")
        v.lastSource = newest
        while (v.entries.size > WINDOW) {
            if (v.entries.removeFirst().discontinuity) v.removedDiscontinuities++
        }
    }

    /** يجدّد قائمة المصدر إن مضى عليها نصف مقطع، ومن رابط القناة إن تعثّر رابطها. */
    private fun refresh(v: Live, force: Boolean = false) {
        synchronized(v) {
            val now = System.currentTimeMillis()
            if (!force && now - v.refreshedAt < maxOf(1_000L, v.target * 500L)) return
            v.refreshedAt = now
            val fresh = try {
                val url = v.mediaUrl
                if (url == null) resolve(v.channel).also { v.mediaUrl = it.url }
                else get(url, v.channel).let { (finalUrl, body) -> media(finalUrl, body) }
            } catch (error: Exception) {
                TvLog.add("source: ${error.message}")
                null
            }
            if (fresh == null || fresh.segments.isEmpty()) {
                v.mediaUrl = null
                return
            }
            append(v, fresh)
        }
    }

    private fun serveLive(path: String, head: Boolean, range: String?, agent: String?, out: OutputStream) {
        val v = live
        val parts = path.removePrefix("/tv/").split('/')
        if (v == null || parts.size != 3 || "${v.root.substringAfter("/tv/")}" != "${parts[0]}/${parts[1]}") {
            out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            return
        }
        val file = parts[2]
        lastTvRequestAt = android.os.SystemClock.elapsedRealtime()
        if (file.endsWith(".m3u8")) {
            refresh(v)
            val deadline = System.currentTimeMillis() + 10_000
            while (synchronized(v) { v.entries.isEmpty() } && System.currentTimeMillis() < deadline && live === v) {
                Thread.sleep(500)
                refresh(v, force = true)
            }
            val body = livePlaylist(v)
            if (body == null) {
                TvLog.add("playlist: source not answering")
                out.write("HTTP/1.1 503 Service Unavailable\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                return
            }
            if (v.cache.isEmpty()) TvLog.add("TV ← playlist${agent?.let { " · ${it.take(40)}" }.orEmpty()}")
            send(out, "application/vnd.apple.mpegurl", body.toByteArray(), head, range)
            // يجهّز آخر مقطعين قبل أن يطلبهما التلفزيون
            synchronized(v) { v.entries.takeLast(2).map { it.number } }.forEach { number ->
                pool.execute { runCatching { liveSegment(v, number) } }
            }
            return
        }
        val number = file.substringBefore(".ts").toLongOrNull() ?: return
        val started = System.currentTimeMillis()
        val bytes = liveSegment(v, number)
        if (bytes == null) {
            TvLog.add("seg $number: no data")
            out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            return
        }
        val took = System.currentTimeMillis() - started
        if (took > 1_500 || range != null && !range.startsWith("bytes=0-")) {
            TvLog.add("TV ← seg $number ${bytes.size / 1024}KB ${took}ms${range?.let { " [$it]" }.orEmpty()}")
        }
        send(out, MIME, bytes, head, range)
    }

    /** يردّ بالملف كله، أو بالجزء المطلوب (206) إن طلب التلفزيون مدى بايتات. */
    private fun send(out: OutputStream, type: String, body: ByteArray, head: Boolean, range: String?) {
        var from = 0
        var to = body.size - 1
        val wanted = range?.takeIf { it.startsWith("bytes=") && !it.contains(',') }?.removePrefix("bytes=")
        if (wanted != null) {
            val a = wanted.substringBefore('-').trim()
            val b = wanted.substringAfter('-').trim()
            if (a.isEmpty()) {
                b.toIntOrNull()?.let { from = (body.size - it).coerceAtLeast(0) }
            } else {
                from = a.toIntOrNull() ?: 0
                b.toIntOrNull()?.let { to = minOf(it, body.size - 1) }
            }
            if (from >= body.size || from > to) {
                out.write("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */${body.size}\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                return
            }
        }
        val partial = wanted != null && (from > 0 || to < body.size - 1)
        out.write(
            ((if (partial) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n") +
                "Content-Type: $type\r\n" +
                "Content-Length: ${to - from + 1}\r\n" +
                (if (partial) "Content-Range: bytes $from-$to/${body.size}\r\n" else "") +
                "Accept-Ranges: bytes\r\n" +
                "Connection: close\r\n" +
                "Cache-Control: no-cache\r\n" +
                "Server: KoraTime\r\n\r\n").toByteArray()
        )
        if (!head) out.write(body, from, to - from + 1)
        out.flush()
    }

    private fun livePlaylist(v: Live): String? = synchronized(v) {
        if (v.entries.isEmpty()) return@synchronized null
        val target = maxOf(v.target, v.entries.maxOf { kotlin.math.ceil(it.segment.seconds).toInt() })
        buildString {
            append("#EXTM3U\n#EXT-X-VERSION:3\n")
            append("#EXT-X-TARGETDURATION:").append(target).append('\n')
            append("#EXT-X-MEDIA-SEQUENCE:").append(v.entries.first().number).append('\n')
            append("#EXT-X-DISCONTINUITY-SEQUENCE:").append(v.removedDiscontinuities).append('\n')
            for (entry in v.entries) {
                if (entry.discontinuity) append("#EXT-X-DISCONTINUITY\n")
                val seconds = if (entry.segment.seconds > 0) entry.segment.seconds else v.target.toDouble()
                append("#EXTINF:").append(String.format(Locale.US, "%.3f", seconds)).append(",\n")
                append(v.root).append('/').append(entry.number).append(".ts\n")
            }
        }
    }

    /** المقطع رقم [number] من قائمة الجوال، من الذاكرة أو من المصدر (مرة واحدة لكل مقطع). */
    private fun liveSegment(v: Live, number: Long): ByteArray? {
        synchronized(v.cache) { v.cache[number] }?.let { return it }
        // مقطع لم يصدر بعد (تلفزيون يسبق): ينتظره حتى مقطعين
        val deadline = System.currentTimeMillis() + (v.target * 2_000L).coerceIn(4_000, 20_000)
        var entry = synchronized(v) { v.entries.firstOrNull { it.number == number } }
        while (entry == null && live === v && System.currentTimeMillis() < deadline &&
            number > synchronized(v) { v.next - 1 }
        ) {
            Thread.sleep(400)
            refresh(v)
            entry = synchronized(v) { v.entries.firstOrNull { it.number == number } }
        }
        val found = entry ?: return null
        synchronized(v.download) {
            synchronized(v.cache) { v.cache[number] }?.let { return it }
            val bytes = try {
                download(found.segment, v.channel, v.keys)
            } catch (error: Exception) {
                // رابط المقطع انتهت صلاحيته: نفس المقطع برابط جديد من القائمة المجدّدة
                TvLog.add("seg $number: ${error.message}, retry")
                v.mediaUrl = null
                val renewed = runCatching { resolve(v.channel) }.getOrNull()
                    ?.also { v.mediaUrl = it.url }
                    ?.segments?.firstOrNull { it.sequence == found.segment.sequence }
                renewed?.let { runCatching { download(it, v.channel, v.keys) }.getOrNull() }
            } ?: return null
            synchronized(v.cache) {
                v.cache[number] = bytes
                while (v.cache.size > WINDOW + 2) v.cache.remove(v.cache.keys.first())
            }
            return bytes
        }
    }

    private fun hex(text: String): ByteArray {
        val clean = text.padStart(32, '0').takeLast(32)
        return ByteArray(16) { i -> clean.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }
}
