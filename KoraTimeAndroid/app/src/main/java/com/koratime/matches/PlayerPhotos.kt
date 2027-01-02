package com.koratime.matches

import android.content.Context
import com.koratime.core.Http
import com.koratime.core.LiveData
import com.koratime.core.Perf
import com.koratime.core.ktJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** صورة اللاعب وعلم بلده ومركزه بالكلمات واسمه بالعربية، لبطاقات التشكيلة. */
data class PlayerInfo(val photo: String?, val flag: String?, val position: String?, val arabicName: String? = null) {
    /** الاسم المختصر كما في 365: «مارتينيز» من «لاوتارو مارتينيز». */
    val arabicShort: String? get() = arabicName?.let(PlayerPhotos::shortArabic)
}

/** مدرب الفريق الآن: اسمه بالعربية (أو الإنجليزية) وصورته وعلم بلده. */
data class CoachInfo(val name: String, val photo: String?, val flag: String?)

/** الملعب بالعربية وسعته وبلده. */
data class VenueInfo(val name: String?, val capacity: Int?, val country: String?)

/**
 * يجمع صورة كل لاعب: صورة ESPN برقمه إن وُجدت، وإلا صورته من TheSportsDB
 * باسمه، وإلا صورة صفحته في ويكيبيديا، ومن TheSportsDB أيضاً جنسيته ومركزه. النتيجة تبقى في الذاكرة طوال
 * تشغيل التطبيق، فلا يُسأل عن اللاعب نفسه مرتين.
 */
object PlayerPhotos {

    private const val ESPN_HEADSHOT = "https://a.espncdn.com/i/headshots/soccer/players/full/"
    private const val DB_PREFIX = "https://r2.thesportsdb.com/images/media/player/"
    private const val SHARED_MAX_AGE = 12L * 60 * 60 * 1000

    private val cache = ConcurrentHashMap<String, PlayerInfo>()
    // طلبات قليلة في وقت واحد: المصدر المجاني يرفض الكثرة
    private val gate = Semaphore(3)

    // الملفات المُعدّة مسبقاً: ملف لكل مجموعة فرق (رقم الفريق باقي قسمته على
    // SHARDS)، فالتشكيلة تحمّل لاعبي فريقيها فقط لا كل لاعبي البطولات
    private const val SHARDS = 64
    private var cacheDir: File? = null
    private val docs = ConcurrentHashMap<String, JsonObject>()
    private val docFailedAt = ConcurrentHashMap<String, Long>()
    private val docLocks = ConcurrentHashMap<String, Mutex>()

    // ويكيبيديا: إذا طلبت انتظاراً طويلاً نتركها حتى ينقضي
    private val blockedUntil = ConcurrentHashMap<String, Long>()

    // ما عرفناه بالسؤال من الجهاز يُحفظ في ملف، فلا تعود التشكيلة تنتظر
    // الأسئلة نفسها في كل تشغيل
    private var lookupsFile: File? = null
    private val lookupsLock = Mutex()
    @Volatile private var lookupsLoaded = false

    fun init(context: Context) {
        cacheDir = context.applicationContext.cacheDir
        lookupsFile = File(context.applicationContext.cacheDir, "player-lookups.json")
        if (!loaderSet) {
            loaderSet = true
            coil.Coil.setImageLoader(imageLoader(context.applicationContext))
        }
    }

    private var loaderSet = false

    /**
     * محمّل الصور للتطبيق كله. خوادم صور ويكيبيديا ترفض الطلبات بلا اسم برنامج
     * (اسم OkHttp الافتراضي)، فكانت صور لاعبين كثيرين تظهر دوائر فارغة، فنرسل
     * اسم التطبيق لتلك الخوادم وحدها.
     */
    private fun imageLoader(context: Context): coil.ImageLoader =
        coil.ImageLoader.Builder(context)
            // صور الدوائر صغيرة: نصف الذاكرة لكل صورة وفكّ أسرع
            .allowRgb565(true)
            // الشعارات والصور لا تتغيّر: المحفوظ على الجهاز يُعرض فوراً بلا سؤال
            // الخادم إن تغيّر (بعض الخوادم تطلب التحقق مع كل عرض)
            .respectCacheHeaders(false)
            // سجلّ كل صورة للفحص الآلي وحده: عند المستخدم مئات الأسطر بلا فائدة
            .apply { if (Perf.verbose) eventListener(imageTimer()) }
            .okHttpClient {
                okhttp3.OkHttpClient.Builder()
                    // التشكيلة ٣٠–٤٠ صورة أغلبها من خادم واحد: الافتراضي ٥ في وقت واحد
                    .dispatcher(okhttp3.Dispatcher().apply { maxRequestsPerHost = 24 })
                    .apply {
                        if (Perf.verbose) addNetworkInterceptor { chain ->
                            val begin = System.currentTimeMillis()
                            val response = chain.proceed(chain.request())
                            Perf.log("net ${response.code} ${response.body?.contentLength() ?: -1}B ${System.currentTimeMillis() - begin}ms ${Perf.short(chain.request().url.toString())}")
                            response
                        }
                    }
                    .addInterceptor { chain ->
                        val request = chain.request()
                        val wiki = request.url.host.let { it == "wikimedia.org" || it.endsWith(".wikimedia.org") }
                        chain.proceed(
                            if (wiki) request.newBuilder().header("User-Agent", "KoraTime/1.0 (Android; football app)").build()
                            else request
                        )
                    }
                    .build()
            }
            .build()

    private fun imageTimer(): coil.EventListener =
            object : coil.EventListener {
                private val started = ConcurrentHashMap<coil.request.ImageRequest, Long>()
                override fun onStart(request: coil.request.ImageRequest) {
                    started[request] = System.currentTimeMillis()
                }
                override fun onSuccess(request: coil.request.ImageRequest, result: coil.request.SuccessResult) {
                    val ms = started.remove(request)?.let { System.currentTimeMillis() - it } ?: -1
                    Perf.log("img ${result.dataSource} ${ms}ms ${Perf.short(request.data.toString())}")
                }
                override fun onError(request: coil.request.ImageRequest, result: coil.request.ErrorResult) {
                    started.remove(request)
                    Perf.log("img ERROR ${Perf.short(request.data.toString())}")
                }
                // تمرير سريع يلغي طلبات كثيرة: كانت تبقى في الخريطة طول عمر التطبيق
                override fun onCancel(request: coil.request.ImageRequest) {
                    started.remove(request)
                }
            }

    fun cached(player: LineupPlayer): PlayerInfo? = cache[player.id]

    private val WIKI_THUMB = Regex("^https://upload\\.wikimedia\\.org/wikipedia/[^?]+/thumb/.+/(\\d+)px-[^/?]+$")

    private val WIKI_ORIGINAL = Regex(
        "^https://upload\\.wikimedia\\.org/wikipedia/commons/([0-9a-f])/([0-9a-f]{2})/([^/?]+\\.(?:jpe?g|png|webp))(?:\\?.*)?$",
        RegexOption.IGNORE_CASE
    )

    /**
     * رابط صورة بحجم دائرة التشكيلة. صورة ESPN الكاملة ٢٣٠–٣٠٠ ك.ب (٦٠٠×٤٣٦)
     * وخادمها نفسه يرسلها مصغّرة (~٢٥ ك.ب)، وأصل صورة ويكيميديا قد يكون
     * ميغابايتات وخادمها يرسل نسخة بعرض ٢٥٠.
     */
    fun small(url: String): String {
        if (url.startsWith(ESPN_HEADSHOT)) {
            val path = url.removePrefix("https://a.espncdn.com")
            return "https://a.espncdn.com/combiner/i?img=$path&w=200&h=145&scale=crop"
        }
        // مصغّرات ويكيميديا الجاهزة ٣٣٠ بكسل وأكثر (صورة مدرب ٢٠٠ ك.ب لدائرة ٥٠):
        // ٢٥٠ من أحجامها القياسية وتكفي
        WIKI_THUMB.find(url)?.let { found ->
            val px = found.groupValues[1].toIntOrNull() ?: return url
            val range = found.groups[1]?.range ?: return url
            return if (px > 250) url.replaceRange(range, "250") else url
        }
        val original = WIKI_ORIGINAL.find(url) ?: return url
        val (a, ab, file) = original.destructured
        return "https://upload.wikimedia.org/wikipedia/commons/thumb/$a/$ab/$file/250px-$file"
    }

    /**
     * يجهّز التشكيلة قبل فتحها: ملفا الفريقين، ثم صور كل لاعبيهما في ذاكرة
     * الصور، فيظهر قسم التشكيلة وأحداث المباراة بصورها فوراً.
     */
    /**
     * ملفا لاعبي الفريقين معاً لا واحداً بعد الآخر، بمجرد معرفة الفريقين: كانا
     * يُطلبان حين تُعلن التشكيلة، الثاني بعد الأول، فتتأخر الصور ثواني.
     */
    suspend fun warmTeams(teamIds: List<String?>) {
        kotlinx.coroutines.coroutineScope {
            teamIds.mapNotNull { it?.toLongOrNull() }.map { it % SHARDS }.distinct().map { shard ->
                async { published(String.format(Locale.US, "players-%02d.json", shard)) }
            }.awaitAll()
        }
    }

    suspend fun prefetch(context: Context, detail: MatchDetail) {
        val begin = System.currentTimeMillis()
        val sides = listOfNotNull(detail.home, detail.away)
        warmTeams(sides.map { it.teamId } + listOf(detail.homeId, detail.awayId))
        val loader = coil.Coil.imageLoader(context)
        var count = 0
        for (lineup in sides) {
            for (player in lineup.starters + lineup.subs) {
                val photo = (cache[player.id] ?: fromShared(player, lineup.teamId)?.first)?.photo ?: continue
                loader.enqueue(
                    coil.request.ImageRequest.Builder(context)
                        .data(photo)
                        .size(200)
                        .build()
                )
                count++
            }
        }
        Perf.log("prefetch ${count} photos queued in ${System.currentTimeMillis() - begin}ms")
    }

    suspend fun info(player: LineupPlayer, teamId: String? = null): PlayerInfo {
        cache[player.id]?.let { return it }
        loadLookups()
        cache[player.id]?.let { return it }
        // أولاً الملف المُعدّ مسبقاً لفريقه: فيه لاعبو كل فرق البطولات
        val ready = fromShared(player, teamId)
        if (ready != null && !ready.second) {
            cache[player.id] = ready.first
            return ready.first
        }
        // في الملف بلا صورة وTheSportsDB لم يُسأل عنه بعد: نسأله وحده، والعلم
        // والمركز من الملف
        val base = ready?.first
        return gate.withPermit {
            cache[player.id] ?: withContext(Dispatchers.IO) {
                val espn = "$ESPN_HEADSHOT${player.id}.png"
                val hasEspn = base == null && player.id.isNotEmpty() && player.id.all { it.isDigit() } && exists(espn)
                val db = runCatching { sportsDb(player.name) }.getOrNull()
                // ثالثاً صورة صفحته في ويكيبيديا، وفيها كثير من لاعبي الدوريات العربية
                val photo = if (hasEspn) small(espn) else db?.photo?.let(::small)
                    // ولو كان في الملف: البحث من الجهاز يجد صفحات لم يصلها الملف بعد
                    ?: runCatching { wikipedia(player.name) }.getOrNull()?.let(::small)
                val info = PlayerInfo(
                    photo = photo,
                    flag = db?.nationality?.let(::flagOf) ?: base?.flag,
                    position = db?.position?.let(::positionLabel)
                        ?: base?.position
                        ?: positionFromEspn(player.position),
                    arabicName = base?.arabicName
                )
                // يُحفظ في الذاكرة حتى لو لم يوجد شيء: كان من بلا صورة يُسأل عنه من
                // جديد عند كل فتح للتشكيلة، وكل سؤال يحجز بوابة TheSportsDB ثانيتين
                // فتتأخر صور الباقين ومباريات الدوريات الإضافية. على الجهاز ما وُجد
                // فقط، فخطأ شبكة عابر يُعاد سؤاله في تشغيل قادم
                cache[player.id] = info
                if (info.photo != null || db != null) saveLookup(player.id, info)
                info
            }
        }
    }

    /** يقرأ ما سُئل عنه من الجهاز في تشغيلات سابقة (أسبوعين على الأكثر). */
    private suspend fun loadLookups() {
        if (lookupsLoaded) return
        lookupsLock.withLock {
            if (lookupsLoaded) return
            withContext(Dispatchers.IO) {
                val root = runCatching {
                    lookupsFile?.takeIf { it.exists() && System.currentTimeMillis() - it.lastModified() < 14L * 86_400_000 }
                        ?.readText()?.let { ktJson.parseToJsonElement(it) as? JsonObject }
                }.getOrNull()
                root?.forEach { (id, value) ->
                    val row = value as? JsonArray ?: return@forEach
                    fun at(i: Int) = (row.getOrNull(i) as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotEmpty() }
                    cache.putIfAbsent(id, PlayerInfo(at(0)?.let(::small), at(1), at(2), at(3)))
                }
            }
            lookupsLoaded = true
        }
    }

    private suspend fun saveLookup(id: String, info: PlayerInfo) {
        lookupsLock.withLock {
            withContext(Dispatchers.IO) {
                runCatching {
                    val file = lookupsFile ?: return@runCatching
                    val old = file.takeIf { it.exists() }?.readText()
                        ?.let { ktJson.parseToJsonElement(it) as? JsonObject }.orEmpty()
                    val row = JsonArray(listOf(info.photo, info.flag, info.position, info.arabicName).map { JsonPrimitive(it ?: "") })
                    // أحدث ٤٠٠ لاعب تكفي: تشكيلات المباريات التي يفتحها المستخدم
                    val merged = (old - id).entries.toList().takeLast(399).associate { it.key to it.value } + (id to row)
                    file.writeText(JsonObject(merged).toString())
                }
            }
        }
    }

    /** ما في الملف المُعدّ عن اللاعب وحده، بلا بحث من الجهاز: لعرضه فوراً. */
    suspend fun ready(player: LineupPlayer, teamId: String?): PlayerInfo? =
        cache[player.id] ?: fromShared(player, teamId)?.first

    /** ما في الملف عن اللاعب، ومعه «يحتاج سؤال TheSportsDB من الجهاز؟». */
    private suspend fun fromShared(player: LineupPlayer, teamId: String?): Pair<PlayerInfo, Boolean>? {
        // ملف فريقه. الملف الكامل القديم (أكثر من ١٠ م.ب) لم يعد احتياطاً: كان يُنزَّل كله
        // كلما تعثّر ملف الفريق الصغير، فتتأخر صور التشكيلة كلها
        val shard = teamId?.toLongOrNull()?.let { published(String.format(Locale.US, "players-%02d.json", it % SHARDS)) }
        val table = shard?.get("players") as? JsonObject
        val entry = table?.get(player.id) as? JsonArray ?: return null
        fun at(index: Int): String =
            ((entry.getOrNull(index) as? JsonPrimitive)?.takeIf { it.isString }?.content ?: "").trim()
        val photo = at(0)
        return PlayerInfo(
            photo = when {
                photo.isEmpty() -> null
                photo == "e" -> small("$ESPN_HEADSHOT${player.id}.png")
                photo.startsWith("~") -> SportsDbGate.small(DB_PREFIX + photo.substring(1))
                else -> small(photo)
            },
            flag = at(1).takeIf { it.isNotEmpty() }?.let(::flagOf),
            position = at(2).takeIf { it.isNotEmpty() }?.let(::positionLabel)
                ?: positionFromEspn(player.position)
                ?: at(3).takeIf { it.isNotEmpty() }?.let(::positionLabel),
            arabicName = withoutNote(at(6)).takeIf { it.isNotEmpty() }
        ) to (photo.isEmpty() && at(5) in setOf("db", "dw"))
    }

    /**
     * الأسماء العربية للاعبي الفريقين من ملفيهما: {رقم اللاعب: اسمه}، لأحداث
     * المباراة. ما ليس فيها يبقى بالاسم الذي أرسله المصدر.
     */
    /** أسماء لاعبي ملف واحد بالعربية، تُبنى مرة لكل ملف وخارج الخيط الرئيسي (آلاف الصفوف). */
    private val shardNames = ConcurrentHashMap<String, Map<String, String>>()

    suspend fun arabicNames(teamIds: List<String?>): Map<String, String> {
        val names = HashMap<String, String>()
        warmTeams(teamIds)
        for (teamId in teamIds) {
            val number = teamId?.toLongOrNull() ?: continue
            val file = String.format(Locale.US, "players-%02d.json", number % SHARDS)
            val built = shardNames[file] ?: run {
                val table = published(file)?.get("players") as? JsonObject ?: return@run null
                withContext(Dispatchers.Default) {
                    val out = HashMap<String, String>()
                    for ((id, row) in table) {
                        val name = withoutNote(((row as? JsonArray)?.getOrNull(6) as? JsonPrimitive)?.content.orEmpty())
                        if (name.isNotEmpty()) out[id] = name
                    }
                    out
                }.also { shardNames[file] = it }
            } ?: continue
            names.putAll(built)
        }
        return names
    }

    /** أسماء الفرق بالعربية التي ليست في قاموس التطبيق: {الاسم الإنجليزي: العربي}. */
    suspend fun teamNames(): Map<String, String> {
        val teams = published("team-names.json")?.get("teams") as? JsonObject ?: return emptyMap()
        return teams.mapNotNull { (english, arabic) ->
            (arabic as? JsonPrimitive)?.content?.trim()?.takeIf { it.isNotEmpty() }?.let { english to it }
        }.toMap()
    }

    private suspend fun section(key: String): JsonObject? =
        (published("teams-extra.json") ?: published("players.json"))?.get(key) as? JsonObject

    private fun JsonArray.text(index: Int): String =
        ((getOrNull(index) as? JsonPrimitive)?.takeIf { it.isString }?.content ?: "").trim()

    /** مدرب الفريق برقمه في ESPN، من الملف المُعدّ مسبقاً. */
    suspend fun coach(teamId: String?, arabic: Boolean): CoachInfo? {
        val entry = section("coaches")?.get(teamId ?: return null) as? JsonArray ?: return null
        val name = (if (arabic) entry.text(0).ifEmpty { entry.text(1) } else entry.text(1).ifEmpty { entry.text(0) })
            .ifEmpty { return null }
        return CoachInfo(
            name = name,
            photo = entry.text(2).ifEmpty { null }?.let(::small),
            flag = entry.text(3).ifEmpty { null }?.let(::flagOf)
        )
    }

    suspend fun venue(venueId: String?): VenueInfo? {
        val entry = section("venues")?.get(venueId ?: return null) as? JsonArray ?: return null
        val capacity = (entry.getOrNull(1) as? JsonPrimitive)?.content?.toDoubleOrNull()?.toInt()?.takeIf { it > 0 }
        val info = VenueInfo(entry.text(0).ifEmpty { null }, capacity, entry.text(2).ifEmpty { null })
        return info.takeIf { it.name != null || it.capacity != null || it.country != null }
    }

    /** القناة الناقلة في المنطقة العربية لبطولة (برمزها في ESPN). */
    suspend fun tv(leagueSlug: String?): String? {
        if (leagueSlug == null) return null
        return ((section("tv")?.get(leagueSlug) as? JsonPrimitive)?.content)?.trim()?.ifEmpty { null }
    }

    /** الاسم المختصر: الكلمة الأخيرة، ومعها ما قبلها إن كانت «عبد» أو «أبو» ونحوها. */
    private val NOTE = Regex("\\s*[(（][^)）]*[)）]")

    /** «أندري سانتوس (لاعب كرة قدم مواليد 2004)» ← «أندري سانتوس»: تمييز صفحة ويكيبيديا لا جزء من الاسم. */
    fun withoutNote(name: String): String = name.replace(NOTE, "").trim()

    fun shortArabic(full: String): String {
        val words = full.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.size <= 1) return full.trim()
        val joined = setOf("عبد", "أبو", "ابو", "بن", "ابن", "دي", "دا", "فان", "دو", "دل", "ديل", "لا", "لو", "آل")
        return if (words[words.size - 2] in joined) words.takeLast(2).joinToString(" ") else words.last()
    }

    /** ملف منشور باسمه: من الجهاز إن كان عمره أقل من ١٢ ساعة، وإلا من الشبكة. */
    private suspend fun published(name: String): JsonObject? {
        docs[name]?.let { return it }
        if (System.currentTimeMillis() - (docFailedAt[name] ?: 0L) < 120_000) return null
        val begin = System.currentTimeMillis()
        return docLocks.getOrPut(name) { Mutex() }.withLock {
            docs[name] ?: withContext(Dispatchers.IO) {
                val saved = cacheDir?.let { File(it, name) }?.takeIf { it.exists() }
                val fresh = saved != null && System.currentTimeMillis() - saved.lastModified() < SHARED_MAX_AGE
                val text: String? = (if (fresh) runCatching { saved?.readText() }.getOrNull() else null)
                    ?: runCatching { Http.text(LiveData.published(name)) }.getOrNull()?.also { body ->
                        runCatching { cacheDir?.let { File(it, name).writeText(body) } }
                    }
                    // بلا شبكة: النسخة القديمة خير من لا شيء
                    ?: runCatching { saved?.readText() }.getOrNull()
                val root = text?.let { runCatching { ktJson.parseToJsonElement(it) as? JsonObject }.getOrNull() }
                if (root == null) docFailedAt[name] = System.currentTimeMillis() else docs[name] = root
                Perf.log("file $name ${if (fresh) "disk" else "net"} ${text?.length ?: 0}ch ${System.currentTimeMillis() - begin}ms")
                root
            }
        }
    }

    private class DbPlayer(val photo: String?, val nationality: String?, val position: String?)

    private fun exists(url: String): Boolean = try {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "HEAD"
            connection.connectTimeout = 8_000
            connection.readTimeout = 8_000
            connection.responseCode == 200 &&
                connection.contentType.orEmpty().startsWith("image")
        } finally {
            connection.disconnect()
        }
    } catch (_: Exception) {
        false
    }

    private suspend fun sportsDb(name: String): DbPlayer? {
        val want = tokens(name)
        if (want.isEmpty()) return null
        val query = URLEncoder.encode(name, "UTF-8").replace("+", "%20")
        val body = fetch("https://www.thesportsdb.com/api/v1/json/123/searchplayers.php?p=$query") ?: return null
        val list = (ktJson.parseToJsonElement(body) as? JsonObject)?.get("player") as? JsonArray ?: return null
        val players = list.mapNotNull { it as? JsonObject }
            .filter { it.str("strSport").equals("Soccer", ignoreCase = true) }
        // الاسم نفسه أولاً، وإلا اسم فيه كل أجزاء اسمه. لا نأخذ أول نتيجة كيفما
        // كانت: «Ben White» كان يأتي بصورة «Benjamin Whiteman»
        val found = players.firstOrNull { tokens(it.str("strPlayer").orEmpty()) == want }
            ?: players.firstOrNull {
                val have = tokens(it.str("strPlayer").orEmpty())
                have.containsAll(want) || (have.size >= 2 && want.containsAll(have))
            }
            ?: return null
        return DbPlayer(
            photo = SportsDbGate.small(found.str("strCutout") ?: found.str("strRender") ?: found.str("strThumb")),
            nationality = found.str("strNationality"),
            position = found.str("strPosition")
        )
    }

    /** صورة أول صفحة لاعب كرة بالاسم، بشرط أن يكون اسمه كله في عنوانها. */
    private suspend fun wikipedia(name: String): String? {
        val want = tokens(name)
        if (want.isEmpty()) return null
        val query = URLEncoder.encode("$name footballer", "UTF-8")
        val body = fetch(
            "https://en.wikipedia.org/w/api.php?action=query&format=json&generator=search" +
                "&gsrsearch=$query&gsrlimit=1&gsrnamespace=0&prop=pageimages&piprop=thumbnail&pithumbsize=256"
        ) ?: return null
        val pages = ((ktJson.parseToJsonElement(body) as? JsonObject)?.get("query") as? JsonObject)
            ?.get("pages") as? JsonObject ?: return null
        val page = pages.values.firstOrNull() as? JsonObject ?: return null
        if (!tokens(page.str("title").orEmpty()).containsAll(want)) return null
        return (page["thumbnail"] as? JsonObject)?.str("source")
    }

    /**
     * نص الصفحة، أو null. إذا ردّ المصدر «طلبات كثيرة» (429) ننتظر ما يطلبه
     * ونعيد حتى ثلاث مرات: التشكيلة تطلب أربعين لاعباً دفعة واحدة.
     */
    private suspend fun fetch(url: String): String? {
        val host = URL(url).host
        // TheSportsDB من باب واحد يشترك فيه جدول المباريات، فلا يتجاوزان حدّه معاً
        if (host.endsWith("thesportsdb.com")) return SportsDbGate.text(url)
        if (System.currentTimeMillis() < (blockedUntil[host] ?: 0L)) return null
        for (attempt in 1..3) {
            val connection = URL(url).openConnection() as HttpURLConnection
            var code = 0
            var retryAfter: Long? = null
            val body = try {
                connection.connectTimeout = 10_000
                connection.readTimeout = 10_000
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
            if (code != 429) return body
            val wait = retryAfter ?: (3L * attempt)
            if (wait > 10) {
                blockedUntil[host] = System.currentTimeMillis() + wait * 1_000
                return null
            }
            delay(wait.coerceAtLeast(1) * 1_000)
        }
        return null
    }

    /** أجزاء الاسم للمقارنة: بلا تشكيل ولا حالة أحرف ولا شَرطات، «Al-Dawsari» = «al dawsari». */
    private fun tokens(text: String): Set<String> =
        java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.isNotEmpty() }
            .toSet()

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }

    // ————— العلم —————

    private val aliases = mapOf(
        "ivory coast" to "CI", "cote d'ivoire" to "CI", "côte d'ivoire" to "CI",
        "south korea" to "KR", "korea republic" to "KR", "korea" to "KR", "north korea" to "KP",
        "czech republic" to "CZ", "czechia" to "CZ", "dr congo" to "CD", "congo dr" to "CD",
        "democratic republic of the congo" to "CD", "congo" to "CG", "republic of ireland" to "IE",
        "ireland" to "IE", "bosnia-herzegovina" to "BA", "bosnia and herzegovina" to "BA",
        "usa" to "US", "united states" to "US", "cape verde" to "CV", "cabo verde" to "CV",
        "turkey" to "TR", "türkiye" to "TR", "russia" to "RU", "iran" to "IR", "syria" to "SY",
        "palestine" to "PS", "kosovo" to "XK", "macedonia" to "MK", "north macedonia" to "MK",
        "gambia" to "GM", "the gambia" to "GM", "guinea-bissau" to "GW", "curacao" to "CW",
        "curaçao" to "CW", "vietnam" to "VN", "uae" to "AE", "united arab emirates" to "AE",
    )

    private val regions: Map<String, String> by lazy {
        Locale.getISOCountries().associateBy { Locale("", it).getDisplayCountry(Locale.ENGLISH).lowercase() }
    }

    /** «Senegal» ← 🇸🇳، وإنجلترا واسكتلندا وويلز بأعلامها الخاصة. */
    private fun flagOf(nationality: String): String? {
        val key = nationality.trim().lowercase()
        when (key) {
            "england" -> return "\uD83C\uDFF4\uDB40\uDC67\uDB40\uDC62\uDB40\uDC65\uDB40\uDC6E\uDB40\uDC67\uDB40\uDC7F"
            "scotland" -> return "\uD83C\uDFF4\uDB40\uDC67\uDB40\uDC62\uDB40\uDC73\uDB40\uDC63\uDB40\uDC74\uDB40\uDC7F"
            "wales" -> return "\uD83C\uDFF4\uDB40\uDC67\uDB40\uDC62\uDB40\uDC77\uDB40\uDC6C\uDB40\uDC73\uDB40\uDC7F"
            "northern ireland" -> return regionFlag("GB")
        }
        val code = aliases[key] ?: regions[key] ?: return null
        return regionFlag(code)
    }

    private fun regionFlag(code: String): String =
        code.uppercase().map { String(Character.toChars(0x1F1E6 + (it - 'A'))) }.joinToString("")

    // ————— المركز —————

    private val arabicPositions = mapOf(
        "goalkeeper" to "حارس مرمى",
        "centre-back" to "قلب الدفاع",
        "center-back" to "قلب الدفاع",
        "defender" to "مدافع",
        "left-back" to "مدافع أيسر",
        "right-back" to "مدافع أيمن",
        "left wing-back" to "ظهير جناح أيسر",
        "right wing-back" to "ظهير جناح أيمن",
        "defensive midfield" to "وسط دفاعي",
        "central midfield" to "لاعب الوسط المحور",
        "midfielder" to "لاعب وسط",
        "attacking midfield" to "وسط هجومي",
        "left midfield" to "لاعب الوسط الجناح",
        "right midfield" to "لاعب الوسط الجناح",
        "left winger" to "جناح أيسر",
        "right winger" to "جناح أيمن",
        "left wing" to "جناح أيسر",
        "right wing" to "جناح أيمن",
        "centre midfield" to "لاعب الوسط المحور",
        "center midfield" to "لاعب الوسط المحور",
        "wing-back" to "ظهير جناح",
        "winger" to "جناح",
        "second striker" to "مهاجم ثانٍ",
        "centre-forward" to "المهاجم الصريح",
        "center-forward" to "المهاجم الصريح",
        "forward" to "مهاجم",
        "striker" to "المهاجم الصريح",
    )

    private fun positionLabel(raw: String): String? {
        val key = raw.trim().lowercase()
        if (key == "manager" || key.isEmpty()) return null
        // الواجهة عربية ما لم يختر المستخدم الإنجليزية
        val arabic = (com.koratime.core.AppLocales.get()[0]?.language ?: "ar") == "ar"
        return if (arabic) arabicPositions[key] ?: raw else raw
    }

    /** رموز ESPN للأساسيين: G و CD-L و LB و DM و F… */
    private fun positionFromEspn(code: String): String? {
        val base = code.substringBefore('-').uppercase()
        val english = when (base) {
            "G", "GK" -> "Goalkeeper"
            "CD", "CB", "SW" -> "Centre-Back"
            "LB" -> "Left-Back"
            "RB" -> "Right-Back"
            "LWB" -> "Left Wing-Back"
            "RWB" -> "Right Wing-Back"
            "DM" -> "Defensive Midfield"
            "CM" -> "Central Midfield"
            "AM" -> "Attacking Midfield"
            "LM" -> "Left Midfield"
            "RM" -> "Right Midfield"
            "LW" -> "Left Winger"
            "RW" -> "Right Winger"
            "F", "CF", "ST" -> "Centre-Forward"
            else -> return null
        }
        return positionLabel(english)
    }
}
