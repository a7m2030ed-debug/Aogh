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
    fun prepare(tvHost: String, channel: Source): String? {
        val probe = runCatching { resolve(channel) }.getOrNull() ?: return null
        if (!probe.supported) {
            Perf.log("relay unsupported ${probe.reason}")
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
        return "http://${local.hostAddress}:${socket.localPort}/live/$generation.ts"
    }

    fun stop() {
        source = null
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
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                }
                val method = requestLine.substringBefore(' ')
                val path = requestLine.substringAfter(' ').substringBefore(' ')
                val wanted = path.substringAfter("/live/").substringBefore(".ts").toIntOrNull()
                val out = connection.getOutputStream()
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
        val reason: String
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
                line.startsWith("#EXTINF") -> pendingSegment = true
                line.isNotEmpty() && !line.startsWith("#") && pendingSegment -> {
                    segments += Segment(URL(URL(url), line).toString(), sequence++, key)
                    pendingSegment = false
                }
            }
        }
        return Media(url, target, segments, body.contains("#EXT-X-ENDLIST"), segments.isNotEmpty(), "ok")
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

    private fun hex(text: String): ByteArray {
        val clean = text.padStart(32, '0').takeLast(32)
        return ByteArray(16) { i -> clean.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }
}
