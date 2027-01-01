package ye.civil.news.domain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable data class SourceLink(val source: String, val url: String)
@Serializable data class Article(
    val id: String, val title: String, val summary: String, val source: String, val url: String,
    val image: String, @SerialName("published_at") val publishedAt: String,
    @SerialName("region_id") val regionId: String, @SerialName("region_name") val regionName: String,
    val category: String, val urgency: String, @SerialName("related_sources") val related: List<SourceLink>
)
@Serializable data class Feed(
    @SerialName("updated_at") val updatedAt: String,
    @SerialName("edition_date") val editionDate: String,
    @SerialName("region_stats_24h") val counts: Map<String, Int>, val articles: List<Article>
)
@Serializable data class AppVersion(
    @SerialName("version_code") val code: Int, @SerialName("version_name") val name: String,
    @SerialName("download_url") val url: String
)
@Serializable data class Region(
    val id: String, val name: String, val center: List<Float>, val polygons: List<List<List<List<Float>>>>
)
@Serializable data class Preferences(
    val theme: String = "system", val dataSaver: Boolean = false, val favorites: Set<String> = emptySet(),
    val sources: Set<String> = emptySet(), val digest: Boolean = false, val quiet: Boolean = false,
    val quietStart: Int = 22, val quietEnd: Int = 7
)
fun indexed(text: String): String = java.text.Normalizer.normalize(text.lowercase(), java.text.Normalizer.Form.NFC)
    .map { when (it) { 'أ','إ','آ','ٱ' -> 'ا'; 'ة' -> 'ه'; 'ى','ئ' -> 'ي'; 'ؤ' -> 'و'; else -> it } }.joinToString("")
    .replace(Regex("[\\p{M}ـ]"), "").replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
