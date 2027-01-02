package com.koratime.cast

import android.content.Context
import android.net.wifi.WifiManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URL

/**
 * البثّ إلى التلفزيونات عبر DLNA (UPnP AVTransport).
 *
 * زرّ Cast لا يرى إلا ما فيه Chromecast مدمج، بينما يوتيوب يجد التلفزيون
 * بطريقة أخرى — فيظهر التلفزيون هناك ويغيب عندنا. أغلب التلفزيونات الذكية
 * (TCL وسامسونج وإل جي وهايسنس…) فيها مستقبل DLNA يقبل رابط بثّ ويشغّله
 * بنفسه. نجده ببحث SSDP على الشبكة المحلية، ثم نرسل له الرابط بأوامر SOAP
 * المعيارية — بلا مكتبات وبلا شيء يُثبَّت على التلفزيون.
 */
object Dlna {

    data class Renderer(val name: String, val controlUrl: String, val model: String = "")

    private const val SSDP_HOST = "239.255.255.250"
    private const val SSDP_PORT = 1900
    private const val AV_TRANSPORT = "urn:schemas-upnp-org:service:AVTransport:1"

    /** كم مرة نعيد الإرسال إن رفض التلفزيون القناة قبل أن نستسلم. */
    const val ATTEMPTS = 3

    const val HLS_MIME = "application/vnd.apple.mpegurl"

    /** بثّ متّصل لا يُقدَّم ولا يُرجَّع (من الجوال، TvRelay). */
    const val TS_FEATURES = "DLNA.ORG_OP=00;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000"

    private val searchTargets = listOf(
        AV_TRANSPORT,
        "urn:schemas-upnp-org:device:MediaRenderer:1"
    )

    /** يبحث بضع ثوانٍ ويُرجع التلفزيونات التي تقبل التشغيل. */
    suspend fun discover(context: Context, timeoutMs: Long = 4_000): List<Renderer> =
        withContext(Dispatchers.IO) {
            val locations = searchLocations(context, timeoutMs)
            coroutineScope {
                locations.map { location -> async { describe(location) } }.awaitAll()
            }.filterNotNull().distinctBy { it.controlUrl }
        }

    private fun searchLocations(context: Context, timeoutMs: Long): Set<String> {
        // أندرويد يُسقط ردود البثّ المتعدّد لتوفير البطارية ما لم نطلب قفلاً
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val lock = wifi?.createMulticastLock("koratime-dlna")?.apply {
            setReferenceCounted(false)
            runCatching { acquire() }
        }
        val found = linkedSetOf<String>()
        val socket = DatagramSocket()
        try {
            socket.soTimeout = 500
            val group = InetAddress.getByName(SSDP_HOST)
            // الحزم قد تضيع في الواي فاي؛ نرسل كل طلب مرتين
            repeat(2) {
                for (target in searchTargets) {
                    val message = "M-SEARCH * HTTP/1.1\r\n" +
                        "HOST: $SSDP_HOST:$SSDP_PORT\r\n" +
                        "MAN: \"ssdp:discover\"\r\n" +
                        "MX: 2\r\n" +
                        "ST: $target\r\n\r\n"
                    val bytes = message.toByteArray()
                    socket.send(DatagramPacket(bytes, bytes.size, group, SSDP_PORT))
                }
            }

            val deadline = System.currentTimeMillis() + timeoutMs
            val buffer = ByteArray(2048)
            while (System.currentTimeMillis() < deadline) {
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                } catch (_: SocketTimeoutException) {
                    continue
                }
                val reply = String(packet.data, 0, packet.length)
                reply.lineSequence()
                    .firstOrNull { it.startsWith("LOCATION:", ignoreCase = true) }
                    ?.substringAfter(':')?.trim()
                    ?.takeIf { it.startsWith("http") }
                    ?.let { found += it }
            }
        } catch (_: Exception) {
            // بلا واي فاي أو منع من النظام: نُرجع ما وجدناه
        } finally {
            socket.close()
            runCatching { lock?.release() }
        }
        return found
    }

    /** يقرأ وصف الجهاز ويستخرج اسمه وعنوان أوامر التشغيل فيه. */
    private fun describe(location: String): Renderer? = runCatching {
        val xml = httpGet(location)
        val service = Regex("<service>(.*?)</service>", RegexOption.DOT_MATCHES_ALL)
            .findAll(xml)
            .map { it.groupValues[1] }
            .firstOrNull { it.contains("AVTransport") }
            ?: return null
        val control = tag(service, "controlURL") ?: return null
        val base = tag(xml, "URLBase")?.takeIf { it.startsWith("http") } ?: location
        Renderer(
            name = tag(xml, "friendlyName")?.let(::unescape) ?: URL(location).host,
            controlUrl = URL(URL(base), control).toString(),
            model = listOfNotNull(tag(xml, "manufacturer"), tag(xml, "modelName"), tag(xml, "modelNumber"))
                .map(::unescape).distinct().joinToString(" ")
        )
    }.getOrNull()

    /**
     * يرسل الرابط للتلفزيون ويتأكّد أنه اشتغل فعلاً، ويعيد المحاولة إن لم يشتغل.
     *
     * سامسونج وغيرها تقبل الرابط ثم تفشل في تشغيله أحياناً («يتعذر عرض مورد
     * الوسائط») والمحاولة الثالثة أو الرابعة تنجح على القناة نفسها. كان
     * المستخدم يعيدها بيده ولا يعرف التطبيق شيئاً عن الفشل؛ الآن نسأل
     * التلفزيون عن حاله بعد الإرسال ونعيد بأنفسنا.
     *
     * [onAttempt] يُستدعى قبل كل محاولة برقمها ليعرضه الحوار.
     * يُرجع false إن رفض التلفزيون الأمر نفسه أو فشلت كل المحاولات.
     */
    suspend fun play(
        renderer: Renderer,
        url: String,
        title: String,
        mime: String = HLS_MIME,
        attempts: Int = ATTEMPTS,
        onAttempt: (Int) -> Unit = {}
    ): Boolean {
        for (attempt in 1..attempts) {
            onAttempt(attempt)
            when (playOnce(renderer, url, title, mime)) {
                Outcome.PLAYING, Outcome.UNKNOWN -> return true
                Outcome.REJECTED -> return false
                Outcome.FAILED -> if (attempt < attempts) delay(1_500)
            }
        }
        return false
    }

    private enum class Outcome {
        /** التلفزيون أكّد أنه يعرض. */
        PLAYING,
        /** لا يجيب عن حاله، أو ما زال يحمّل: نفترض النجاح كما كنا نفعل. */
        UNKNOWN,
        /** بدأ ثم توقّف أو أعلن خطأ: تستحق محاولة ثانية. */
        FAILED,
        /** رفض الرابط من أصله: إعادة المحاولة لن تغيّر شيئاً. */
        REJECTED
    }

    private suspend fun playOnce(renderer: Renderer, url: String, title: String, mime: String): Outcome {
        val protocol = if (mime == HLS_MIME) "http-get:*:$mime:*" else "http-get:*:$mime:$TS_FEATURES"
        // تلفزيونات كثيرة ترفض رابطاً جديداً وهي تعرض القديم أو عالقة على خطأ
        io { runCatching { soap(renderer, "Stop", "<InstanceID>0</InstanceID>") } }

        val metadata = "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" " +
            "xmlns:dc=\"http://purl.org/dc/elements/1.1/\" " +
            "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\">" +
            "<item id=\"0\" parentID=\"-1\" restricted=\"1\">" +
            "<dc:title>${escape(title)}</dc:title>" +
            "<upnp:class>object.item.videoItem.videoBroadcast</upnp:class>" +
            "<res protocolInfo=\"$protocol\">${escape(url)}</res>" +
            "</item></DIDL-Lite>"

        val accepted = io {
            runCatching {
                soap(
                    renderer, "SetAVTransportURI",
                    "<InstanceID>0</InstanceID>" +
                        "<CurrentURI>${escape(url)}</CurrentURI>" +
                        "<CurrentURIMetaData>${escape(metadata)}</CurrentURIMetaData>"
                )
            }.isSuccess
        }
        if (!accepted) return Outcome.REJECTED

        // أمر التشغيل وهو ما زال يقرأ الرابط يضيع أو يُفشل التحميل؛ ننتظره
        // حتى يهدأ، بحدّ أقصى ثلاث ثوانٍ.
        for (check in 1..6) {
            if (transportInfo(renderer)?.state != "TRANSITIONING") break
            delay(500)
        }
        // بعض التلفزيونات تبدأ وحدها فترفض Play؛ الحكم لما نراه بعده لا لردّه.
        io { runCatching { soap(renderer, "Play", "<InstanceID>0</InstanceID><Speed>1</Speed>") } }
        return watch(renderer)
    }

    /**
     * يراقب التلفزيون بعد أمر التشغيل حتى يحسم أمره.
     *
     * TRANSITIONING يعني أنه يحمّل. التوقّف بعد التحميل، أو حالة خطأ، فشلٌ.
     * التوقّف قبل أن نراه يحمّل نمهله فيه قليلاً: قد يكون الأمر لم يصله بعد.
     */
    private suspend fun watch(renderer: Renderer): Outcome {
        var loading = false
        for (second in 1..15) {
            delay(1_000)
            // تلفزيون لا يجيب عن حاله نعامله كما كنا قبل: أُرسلت وانتهى
            val info = transportInfo(renderer) ?: return Outcome.UNKNOWN
            when {
                info.status == "ERROR_OCCURRED" -> return Outcome.FAILED
                info.state == "PLAYING" || info.state == "PAUSED_PLAYBACK" -> return Outcome.PLAYING
                info.state == "TRANSITIONING" -> loading = true
                info.state == "STOPPED" || info.state == "NO_MEDIA_PRESENT" ->
                    if (loading || second >= 8) return Outcome.FAILED
            }
        }
        return Outcome.UNKNOWN   // ما زال يحمّل بعد ربع دقيقة: لا نقطع عليه
    }

    /** حال التلفزيون كما يراها المراقب بعد بدء القناة. */
    enum class TvState { PLAYING, LOADING, STOPPED, ERROR }

    /** null إن لم يجب التلفزيون (مطفأ، نائم، أو خرج من الشبكة). */
    suspend fun state(renderer: Renderer): TvState? {
        val info = transportInfo(renderer) ?: return null
        return when {
            info.status == "ERROR_OCCURRED" -> TvState.ERROR
            info.state == "PLAYING" || info.state == "PAUSED_PLAYBACK" -> TvState.PLAYING
            info.state == "TRANSITIONING" -> TvState.LOADING
            else -> TvState.STOPPED
        }
    }

    /**
     * موضع التشغيل بالثواني كما يعلنه التلفزيون، أو null إن لم يعلنه. بعض
     * التلفزيونات تُظهر «تعذّر» وحالها ما زال PLAYING، فالموضع الواقف هو الدليل.
     */
    suspend fun position(renderer: Renderer): Long? = io {
        runCatching {
            val reply = soap(renderer, "GetPositionInfo", "<InstanceID>0</InstanceID>")
            val parts = tag(reply, "RelTime")?.substringBefore('.')?.split(':') ?: return@runCatching null
            if (parts.size != 3) return@runCatching null
            parts[0].toLong() * 3600 + parts[1].toLong() * 60 + parts[2].toLong()
        }.getOrNull()
    }

    /** يوقف التلفزيون (زرّ «رجّعها للجوال»). */
    suspend fun stop(renderer: Renderer) {
        io { runCatching { soap(renderer, "Stop", "<InstanceID>0</InstanceID>") } }
    }

    private data class TransportInfo(val state: String?, val status: String?)

    /** حال التلفزيون الآن، أو null إن لم يجب عن السؤال. */
    private suspend fun transportInfo(renderer: Renderer): TransportInfo? = io {
        runCatching {
            val reply = soap(renderer, "GetTransportInfo", "<InstanceID>0</InstanceID>")
            TransportInfo(tag(reply, "CurrentTransportState"), tag(reply, "CurrentTransportStatus"))
        }.getOrNull()
    }

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    private fun soap(renderer: Renderer, action: String, arguments: String): String {
        val body = "<?xml version=\"1.0\" encoding=\"utf-8\"?>" +
            "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" " +
            "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body>" +
            "<u:$action xmlns:u=\"$AV_TRANSPORT\">$arguments</u:$action>" +
            "</s:Body></s:Envelope>"
        val connection = URL(renderer.controlUrl).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 4_000
            connection.readTimeout = 6_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
            connection.setRequestProperty("SOAPACTION", "\"$AV_TRANSPORT#$action\"")
            connection.outputStream.use { it.write(body.toByteArray()) }
            val code = connection.responseCode
            if (code !in 200..299) error("$action HTTP $code")
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun httpGet(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 3_000
            connection.readTimeout = 3_000
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun tag(xml: String, name: String): String? =
        Regex("<(?:\\w+:)?$name>\\s*(.*?)\\s*</(?:\\w+:)?$name>", RegexOption.DOT_MATCHES_ALL)
            .find(xml)?.groupValues?.get(1)

    private fun escape(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    private fun unescape(text: String): String = text
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&amp;", "&")
}
