package ye.civil.news.data

import android.content.Context
import androidx.room.*
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okio.Buffer
import ye.civil.news.BuildConfig
import ye.civil.news.R
import ye.civil.news.domain.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.TimeUnit

@Entity data class StoryRow(@PrimaryKey val id: String, val published: String, val text: String, val content: String)
@Entity data class Bookmark(@PrimaryKey val id: String)
@Entity data class Edition(@PrimaryKey val slot: Int = 1, val tag: String?, val date: String, val refreshed: String, val counts: String)
data class StoryRecord(val id: String, val content: String, val saved: Boolean)
data class Story(val article: Article, val saved: Boolean)

@Dao interface NewsDao {
    @Query("SELECT StoryRow.id, content, Bookmark.id IS NOT NULL AS saved FROM StoryRow LEFT JOIN Bookmark ON StoryRow.id = Bookmark.id WHERE (:savedOnly = 0 OR Bookmark.id IS NOT NULL) AND (:term = '' OR instr(text,:term)>0) ORDER BY StoryRow.published DESC,StoryRow.id DESC")
    fun observe(term: String, savedOnly: Boolean): Flow<List<StoryRecord>>
    @Query("SELECT StoryRow.id, content, Bookmark.id IS NOT NULL AS saved FROM StoryRow LEFT JOIN Bookmark ON StoryRow.id = Bookmark.id ORDER BY StoryRow.published DESC,StoryRow.id DESC LIMIT 70")
    suspend fun latest(): List<StoryRecord>
    @Query("SELECT * FROM Edition WHERE slot=1") fun editions(): Flow<Edition?>
    @Query("SELECT * FROM Edition WHERE slot=1") suspend fun edition(): Edition?
    @Query("SELECT * FROM Bookmark WHERE id=:id") suspend fun bookmark(id: String): Bookmark?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(rows: List<StoryRow>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putEdition(edition: Edition)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun save(bookmark: Bookmark)
    @Query("DELETE FROM Bookmark WHERE id=:id") suspend fun unsave(id: String)
    @Query("DELETE FROM StoryRow WHERE id NOT IN (SELECT id FROM Bookmark) AND id NOT IN (SELECT id FROM StoryRow ORDER BY published DESC,id DESC LIMIT 250)") suspend fun prune()
}
@Database(entities = [StoryRow::class, Bookmark::class, Edition::class], version = 1)
abstract class NewsDb : RoomDatabase() { abstract fun dao(): NewsDao }

class NewsRepository(context: Context) {
    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val app = context.applicationContext
    private val db = Room.databaseBuilder(app, NewsDb::class.java, "news.db").build()
    private val dao = db.dao()
    private val client = OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS).build()
    private val lock = Mutex()
    private val prefsStorage = app.getSharedPreferences("reading_settings", Context.MODE_PRIVATE)
    private val prefState = MutableStateFlow(runCatching { json.decodeFromString<Preferences>(prefsStorage.getString("prefs", "{}")!!) }.getOrDefault(Preferences()))
    val prefs = prefState.asStateFlow()
    val editions = dao.editions()
    private fun record(value: StoryRecord) = Story(json.decodeFromString<Article>(value.content), value.saved)
    fun stories(term: String = "", saved: Boolean = false) = dao.observe(indexed(term), saved).map { it.map(::record) }
    suspend fun latest() = dao.latest().map(::record)
    suspend fun edition() = dao.edition()
    fun counts(e: Edition?) = e?.let { json.decodeFromString<Map<String, Int>>(it.counts) }.orEmpty()
    fun updateSettings(change: (Preferences) -> Preferences) {
        prefState.update(change)
        prefsStorage.edit().putString("prefs", json.encodeToString(prefState.value)).apply()
    }
    suspend fun toggle(id: String) = db.withTransaction {
        if (dao.bookmark(id) == null) dao.save(Bookmark(id)) else { dao.unsave(id); dao.prune() }
    }
    suspend fun refresh() = lock.withLock {
        val cache = dao.edition()
        val request = Request.Builder().url(BuildConfig.NEWS_BASE_URL + "feed.json")
            .apply { cache?.tag?.let { header("If-None-Match", it) } }.build()
        val result = runInterruptible(Dispatchers.IO) {
            client.newCall(request).execute().use { response ->
                if (response.code == 304 && cache != null) return@use null
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                val feed = json.decodeFromString<Feed>(read(response.body ?: throw IOException("Empty feed"), 2_000_000))
                decodedEdition(feed, response.header("ETag"))
            }
        }
        if (result != null) db.withTransaction {
            if (cache == null || result.second.date >= cache.date) {
                dao.upsert(result.first)
                dao.putEdition(result.second)
                dao.prune()
            }
        }
    }
    suspend fun initializeOffline() = lock.withLock {
        if (dao.edition() != null) return@withLock
        val feed = withContext(Dispatchers.IO) {
            app.resources.openRawResource(R.raw.seed_feed).bufferedReader().use { json.decodeFromString<Feed>(it.readText()) }
        }
        val (rows, edition) = decodedEdition(feed, null)
        db.withTransaction {
            if (dao.edition() == null) {
                dao.upsert(rows)
                dao.putEdition(edition)
            }
        }
    }
    private fun decodedEdition(feed: Feed, tag: String?): Pair<List<StoryRow>, Edition> {
        val day = LocalDate.parse(feed.editionDate)
        val cutoff = day.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC)
        require(day <= LocalDate.now(ZoneOffset.UTC).minusDays(2)) { "Edition is not closed" }
        val rows = feed.articles.take(150).filter { a ->
            a.id.matches(Regex("[a-f0-9]{12}")) && Instant.parse(a.publishedAt) < cutoff && secureUrl(a.url)
        }.map { StoryRow(it.id, it.publishedAt, indexed("${it.title} ${it.summary} ${it.regionName} ${it.source}"), json.encodeToString(it)) }
        return rows to Edition(tag = tag, date = feed.editionDate, refreshed = feed.updatedAt, counts = json.encodeToString(feed.counts))
    }
    private fun read(body: okhttp3.ResponseBody, limit: Long): String {
        val source = body.source()
        val buffer = Buffer()
        while (buffer.size <= limit) {
            if (source.read(buffer, minOf(8192, limit + 1 - buffer.size)) < 0) return buffer.readUtf8()
        }
        throw IOException("Response too large")
    }
    suspend fun newerVersion(): AppVersion? = runInterruptible(Dispatchers.IO) {
        val request = Request.Builder().url(BuildConfig.NEWS_BASE_URL + "version.json").build()
        client.newCall(request).execute().use {
            if (!it.isSuccessful) return@use null
            val v = json.decodeFromString<AppVersion>(read(it.body ?: return@use null, 65536))
            val uri = v.url.toHttpUrlOrNull()
            v.takeIf { v.code > BuildConfig.VERSION_CODE && uri?.isHttps == true && uri.host == "github.com" &&
                    uri.encodedPath.lowercase().startsWith("/jsus78sj/yemen-military-news/releases/") }
        }
    }
}
fun secureUrl(url: String): Boolean = url.toHttpUrlOrNull()?.let { it.isHttps && it.username.isEmpty() && it.password.isEmpty() } == true
