package com.koratime.news

import android.util.Xml
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.koratime.core.Http
import com.koratime.R
import com.koratime.core.AppText
import com.koratime.core.FavoriteTeams
import com.koratime.core.KTDate
import com.koratime.core.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.util.Date
import java.util.Locale

data class NewsItem(
    val id: String,
    val title: String,
    val summary: String,
    val link: String?,
    val imageUrl: String?,
    val source: String,
    val date: Date?,
    /** عن أحد فرق المستخدم المفضّلة، فيتقدّم على غيره. */
    val favorite: Boolean = false
) {
    val relativeDate: String get() = date?.let { KTDate.ago(it) }.orEmpty()
}

/** تنظيف نصوص HTML القادمة داخل الخلاصات. */
object HtmlText {

    private val tagRegex = Regex("<[^>]+>")
    private val imageRegex = Regex("<img[^>]+src=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
    private val entities = mapOf(
        "&nbsp;" to " ", "&amp;" to "&", "&quot;" to "\"", "&#39;" to "'",
        "&lt;" to "<", "&gt;" to ">", "&laquo;" to "«", "&raquo;" to "»", "&hellip;" to "…"
    )

    fun plain(html: String): String {
        if (html.isBlank()) return ""
        var text = tagRegex.replace(html, " ")
        entities.forEach { (entity, replacement) -> text = text.replace(entity, replacement) }
        return text.split(Regex("\\s+")).filter { it.isNotBlank() }.joinToString(" ")
    }

    fun firstImage(html: String): String? =
        imageRegex.find(html)?.groupValues?.getOrNull(1)

    /** عناوين أخبار Google تأتي بصيغة "العنوان - اسم الموقع". */
    fun splitSource(title: String): Pair<String, String?> {
        val index = title.lastIndexOf(" - ")
        if (index <= 0) return title to null
        val head = title.substring(0, index).trim()
        val tail = title.substring(index + 3).trim()
        if (head.isEmpty() || tail.isEmpty() || tail.length > 40) return title to null
        return head to tail
    }
}

/** قارئ RSS 2.0 و Atom بمحلّل XML المدمج في أندرويد. */
object FeedParser {

    fun parse(xml: String, fallbackSource: String): List<NewsItem> {
        val items = mutableListOf<NewsItem>()
        try {
            val parser = Xml.newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            parser.setInput(StringReader(xml))

            var insideItem = false
            var channelTitle = ""
            var title = ""
            var link = ""
            var summary = ""
            var content = ""
            var dateText = ""
            var image = ""
            var source = ""
            var guid = ""
            var buffer = StringBuilder()

            fun resetItem() {
                title = ""; link = ""; summary = ""; content = ""
                dateText = ""; image = ""; source = ""; guid = ""
            }

            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        val name = parser.name.lowercase(Locale.US)
                        buffer = StringBuilder()

                        if (name == "item" || name == "entry") {
                            insideItem = true
                            resetItem()
                        } else if (insideItem) {
                            when (name) {
                                "link" -> {
                                    val href = parser.getAttributeValue(null, "href")
                                    if (!href.isNullOrBlank() && link.isEmpty()) link = href
                                }
                                "enclosure", "media:content", "media:thumbnail", "itunes:image" -> {
                                    val url = parser.getAttributeValue(null, "url")
                                        ?: parser.getAttributeValue(null, "href")
                                    val type = parser.getAttributeValue(null, "type").orEmpty()
                                    if (!url.isNullOrBlank() && image.isEmpty() &&
                                        (type.isEmpty() || type.startsWith("image"))
                                    ) {
                                        image = url
                                    }
                                }
                            }
                        }
                    }

                    XmlPullParser.TEXT, XmlPullParser.CDSECT -> buffer.append(parser.text.orEmpty())

                    XmlPullParser.END_TAG -> {
                        val name = parser.name.lowercase(Locale.US)
                        val text = buffer.toString().trim()
                        buffer = StringBuilder()

                        if (name == "item" || name == "entry") {
                            insideItem = false
                            build(title, link, summary, content, dateText, image, source, guid,
                                channelTitle, fallbackSource)?.let { items += it }
                            resetItem()
                        } else if (!insideItem) {
                            if (name == "title" && channelTitle.isEmpty()) channelTitle = text
                        } else {
                            when (name) {
                                "title" -> if (title.isEmpty()) title = text
                                "link" -> if (link.isEmpty() && text.isNotEmpty()) link = text
                                "guid", "id" -> if (guid.isEmpty()) guid = text
                                "description", "summary" -> if (summary.isEmpty()) summary = text
                                "content:encoded", "content" -> if (content.isEmpty()) content = text
                                "pubdate", "published", "updated", "dc:date" ->
                                    if (dateText.isEmpty()) dateText = text
                                "source", "dc:creator" -> if (source.isEmpty()) source = text
                            }
                        }
                    }
                }
                event = parser.next()
            }
        } catch (_: Exception) {
            // خلاصة تالفة لا تُسقط بقية المصادر
        }
        return items
    }

    private fun build(
        title: String, link: String, summary: String, content: String,
        dateText: String, image: String, source: String, guid: String,
        channelTitle: String, fallbackSource: String
    ): NewsItem? {
        val cleanTitle = HtmlText.plain(title)
        if (cleanTitle.isBlank()) return null

        val body = summary.ifBlank { content }
        val picture = image.ifBlank {
            HtmlText.firstImage(content.ifBlank { summary }).orEmpty()
        }

        return NewsItem(
            id = guid.ifBlank { link.ifBlank { cleanTitle } },
            title = cleanTitle,
            summary = HtmlText.plain(body),
            link = link.trim().takeIf { it.startsWith("http") },
            imageUrl = picture.takeIf { it.startsWith("http") },
            source = source.ifBlank { channelTitle.ifBlank { fallbackSource } },
            date = KTDate.parseFeedDate(dateText)
        )
    }
}

class NewsViewModel(private val settings: Settings, context: android.content.Context) : ViewModel() {

    /**
     * آخر أخبار ظهرت، محفوظة على الجهاز: تظهر لحظة فتح التبويب بدل شاشة
     * انتظار حتى تردّ كل الخلاصات، ثم تُستبدل بالجديدة حين تصل.
     */
    private val cacheFile = java.io.File(context.applicationContext.filesDir, "news-cache.json")

    init {
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) { readCache() }
            if (saved.isNotEmpty() && items.isEmpty()) items = saved
        }
    }

    private fun readCache(): List<NewsItem> = try {
        if (!cacheFile.exists()) emptyList() else {
            val array = org.json.JSONArray(cacheFile.readText())
            List(array.length()) { i ->
                val o = array.getJSONObject(i)
                NewsItem(
                    id = o.getString("id"),
                    title = o.getString("title"),
                    summary = o.optString("summary"),
                    link = o.optString("link").ifEmpty { null },
                    imageUrl = o.optString("image").ifEmpty { null },
                    source = o.optString("source"),
                    date = o.optLong("date", 0L).takeIf { it > 0 }?.let { Date(it) },
                    favorite = o.optBoolean("favorite")
                )
            }
        }
    } catch (_: Exception) {
        emptyList()
    }

    private fun writeCache(list: List<NewsItem>) {
        runCatching {
            val array = org.json.JSONArray()
            list.forEach { item ->
                array.put(org.json.JSONObject().apply {
                    put("id", item.id)
                    put("title", item.title)
                    put("summary", item.summary)
                    put("link", item.link.orEmpty())
                    put("image", item.imageUrl.orEmpty())
                    put("source", item.source)
                    put("date", item.date?.time ?: 0L)
                    put("favorite", item.favorite)
                })
            }
            val temp = java.io.File(cacheFile.path + ".tmp")
            temp.writeText(array.toString())
            temp.renameTo(cacheFile)
        }
    }

    var items by mutableStateOf<List<NewsItem>>(emptyList())
        private set
    var isLoading by mutableStateOf(false)
        private set
    var errors by mutableStateOf<List<String>>(emptyList())
        private set
    var searchQuery by mutableStateOf("")
        private set
    var lastUpdated by mutableStateOf<Date?>(null)
        private set

    private var loaded = false

    val isSearching: Boolean get() = searchQuery.isNotBlank()

    fun loadIfNeeded() {
        if (loaded) return
        reload()
    }

    fun search(query: String) {
        searchQuery = query.trim()
        loaded = false
        reload()
    }

    fun clearSearch() {
        searchQuery = ""
        loaded = false
        reload()
    }

    fun invalidate() {
        loaded = false
    }

    /** طلب واحد في كل وقت: ضغط موضوعين متتاليين كان يعرض نتائج الأول فوق الثاني. */
    private var reloadJob: Job? = null

    fun reload() {
        loaded = true
        isLoading = true
        reloadJob?.cancel()
        reloadJob = viewModelScope.launch {
            val sources = if (isSearching) {
                listOf(Settings.googleNews(searchQuery))
            } else {
                settings.feeds
            }

            if (sources.isEmpty()) {
                items = emptyList()
                errors = listOf(AppText.get(R.string.news_no_feeds))
                isLoading = false
                return@launch
            }

            // أخبار فرق المستخدم تتقدّم: ما جاء من خلاصة فريقه، أو ذكر
            // فريقه في عنوانه. وفي البحث يبقى الترتيب بالتاريخ وحده.
            val favorites = FavoriteTeams(if (isSearching) emptyList() else settings.favoriteTeams)
            val teamFeeds = favorites.teams.map { Settings.googleNews(it.ar) }.toSet()

            // الشاشة فارغة (أول مرة أو بحث جديد): أول خلاصة تصل تظهر فوراً، فلا
            // تنتظر أبطأ مصدر. وإن كانت الأخبار السابقة ظاهرة تُستبدل مرة واحدة
            // في النهاية، فلا تقفز القائمة تحت إصبع القارئ.
            if (isSearching) items = emptyList()
            val progressive = items.isEmpty()
            val arrived = mutableListOf<NewsItem>()
            // كل خلاصة تُعيد نتيجتها وخطأها معاً بدل الكتابة في قائمة مشتركة
            val outcomes = coroutineScope {
                sources.map { source ->
                    async {
                        val outcome = withContext(Dispatchers.IO) { fetchFeed(source, teamFeeds, favorites) }
                        if (progressive && outcome.first.isNotEmpty()) {
                            arrived += outcome.first
                            val snapshot = arrived.toList()
                            items = withContext(Dispatchers.Default) { merge(snapshot) }
                            isLoading = false
                        }
                        outcome
                    }
                }.awaitAll()
            }

            val collected = outcomes.flatMap { it.first }
            val failures = outcomes.mapNotNull { it.second }

            val merged = withContext(Dispatchers.Default) { merge(collected) }
            if (merged.isNotEmpty() || items.isEmpty() || isSearching) items = merged
            errors = if (items.isEmpty()) failures else emptyList()
            lastUpdated = Date()
            isLoading = false
            if (!isSearching && merged.isNotEmpty()) withContext(Dispatchers.IO) { writeCache(merged) }
        }
    }

    private suspend fun fetchFeed(
        source: String,
        teamFeeds: Set<String>,
        favorites: FavoriteTeams
    ): Pair<List<NewsItem>, String?> {
        val label = source.substringAfter("//").substringBefore('/')
        return try {
            val parsed = FeedParser.parse(Http.text(source, maxAgeSeconds = 300), label)
            val fromTeamFeed = source in teamFeeds
            parsed.map { item ->
                if (fromTeamFeed || favorites.mentionedIn(item.title)) item.copy(favorite = true) else item
            } to null
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: Exception) {
            emptyList<NewsItem>() to AppText.get(R.string.news_feed_error, label, error.message.orEmpty())
        }
    }

    private fun merge(input: List<NewsItem>): List<NewsItem> {
        val seen = HashSet<String>()
        val result = mutableListOf<NewsItem>()

        // أخبار الفريق أولاً، فيُحتفظ بنسختها عند التكرار
        for (item in input.sortedByDescending { it.favorite }) {
            val (title, source) = HtmlText.splitSource(item.title)
            val cleaned = item.copy(title = title, source = source ?: item.source)
            val fingerprint = cleaned.title.lowercase(Locale.US)
                .filter { it.isLetterOrDigit() || it == ' ' }
                .take(70)
            if (!seen.add(fingerprint)) continue
            result += cleaned
        }

        // أخبار فرق المستخدم من الأيام الثلاثة الأخيرة في الأعلى، ثم الباقي
        // بالتاريخ. القديم منها لا يتقدّم: خبر عمره أسبوع لا يسبق خبر اليوم.
        val recent = System.currentTimeMillis() - FAVORITE_WINDOW_MS
        return result.sortedWith(
            compareByDescending<NewsItem> { it.favorite && (it.date?.time ?: 0L) >= recent }
                .thenByDescending { it.date?.time ?: 0L }
        ).take(150)
    }

    private companion object {
        const val FAVORITE_WINDOW_MS = 3L * 24 * 60 * 60 * 1000
    }
}
