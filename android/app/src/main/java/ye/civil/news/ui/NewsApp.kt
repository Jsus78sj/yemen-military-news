package ye.civil.news.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import coil3.compose.AsyncImage
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import ye.civil.news.BuildConfig
import ye.civil.news.data.Story
import ye.civil.news.data.secureUrl
import ye.civil.news.domain.*
import java.time.Duration
import java.time.Instant

@Serializable data object Home : NavKey
@Serializable data object Search : NavKey
@Serializable data object Saved : NavKey
@Serializable data object MapPage : NavKey
@Serializable data object Settings : NavKey
@Serializable data class Detail(val id: String) : NavKey
private val tabs = listOf(Home to "الأخبار", MapPage to "الخريطة", Search to "بحث", Saved to "المحفوظات", Settings to "الإعدادات")

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun NewsApp(vm: NewsViewModel, pending: StateFlow<String?>, clear: () -> Unit, changeDigest: (Boolean) -> Unit) {
    val pref by vm.preferences.collectAsStateWithLifecycle()
    val latest by vm.latest.collectAsStateWithLifecycle()
    val saved by vm.saved.collectAsStateWithLifecycle()
    val edition by vm.edition.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    val query by vm.query.collectAsStateWithLifecycle()
    val found by vm.results.collectAsStateWithLifecycle()
    val regions by vm.regions.collectAsStateWithLifecycle()
    val target by pending.collectAsStateWithLifecycle()
    val stack = rememberNavBackStack(Home)
    val context = LocalContext.current
    var regionId by rememberSaveable { mutableStateOf<String?>(null) }
    var onlyFavorites by rememberSaveable { mutableStateOf(false) }
    val visibleHome = remember(latest, pref.favorites, pref.sources, regionId, onlyFavorites) {
        latest.filter { row ->
            (regionId == null || row.article.regionId == regionId) && (!onlyFavorites || row.article.regionId in pref.favorites || row.article.source in pref.sources)
        }
    }
    val tab = stack.lastOrNull() ?: Home
    val dark = when (pref.theme) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    LaunchedEffect(target) { target?.let { stack.add(Detail(it)); clear() } }
    val colors = if (dark) darkColorScheme(primary = Color(0xFF80DCCA), secondary = Color(0xFFF2CD88))
                 else lightColorScheme(primary = Color(0xFF00695C), secondary = Color(0xFF735B24))
    val open: (Story) -> Unit = { stack.add(Detail(it.article.id)) }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        MaterialTheme(colorScheme = colors) {
            Scaffold(
                topBar = { TopAppBar(title = { Text(if (tab is Detail) "تفاصيل الخبر" else "أخبار اليمن") },
                    navigationIcon = { if (stack.size > 1) TextButton(onClick = { stack.removeAt(stack.lastIndex) }) { Text("رجوع") } }) },
                bottomBar = { if (tab !is Detail) NavigationBar {
                    tabs.forEach { (screen, label) -> NavigationBarItem(selected = tab == screen,
                        onClick = { if (tab != screen) { stack.clear(); stack.add(screen) } },
                        icon = { Text(when (screen) { Home -> "▤"; MapPage -> "◫"; Search -> "⌕"; Saved -> "☆"; else -> "⚙" }) },
                        label = { Text(label, maxLines = 1) }) }
                } }
            ) { inner ->
                Column(Modifier.fillMaxSize().padding(inner).consumeWindowInsets(inner)) {
                    status.version?.let { version -> TextButton(onClick = { launchUrl(context, version.url) }) { Text("يتوفر تحديث ${version.name}") } }
                    status.error?.let { Text(it, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), color = MaterialTheme.colorScheme.error) }
                    NavDisplay(backStack = stack, onBack = { if (stack.size > 1) stack.removeAt(stack.lastIndex) }, entryProvider = entryProvider {
                        entry<Home> {
                            Column(Modifier.fillMaxSize()) {
                                Text(edition?.let { "نسخة ${it.date} • تغطية مدنية متأخرة" } ?: "تغطية مدنية متأخرة", Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    item { FilterChip(regionId == null, { regionId = null }, label = { Text("الكل") }) }
                                    item { FilterChip(onlyFavorites, { onlyFavorites = !onlyFavorites }, label = { Text("المفضلة") }) }
                                    items(regions, key = { it.id }) { r -> FilterChip(regionId == r.id, { regionId = r.id }, label = { Text(r.name) }) }
                                }
                                PullToRefreshBox(isRefreshing = status.syncing, onRefresh = vm::refresh, modifier = Modifier.weight(1f)) {
                                    Stories(visibleHome, pref.dataSaver, open, "لا توجد أخبار في هذا العرض", vm::refresh)
                                }
                            }
                        }
                        entry<Search> {
                            Column(Modifier.fillMaxSize()) {
                                OutlinedTextField(query, vm::setQuery, label = { Text("ابحث في الأخبار المخزنة") }, singleLine = true,
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))
                                Stories(found, pref.dataSaver, open, "لا نتائج")
                            }
                        }
                        entry<Saved> { Stories(saved, pref.dataSaver, open, "لم تحفظ أخبارًا بعد") }
                        entry<MapPage> {
                            GovernorateMap(regions, remember(edition) { vm.counts(edition) }, edition?.date, latest, open) { id ->
                                regionId = id; onlyFavorites = false; stack.clear(); stack.add(Home)
                            }
                        }
                        entry<Settings> {
                            SettingsScreen(pref, regions, latest.map { it.article.source }.distinct().sorted(), status.digestBusy, vm::settings, changeDigest)
                        }
                        entry<Detail> { key ->
                            val story = latest.firstOrNull { it.article.id == key.id } ?: saved.firstOrNull { it.article.id == key.id }
                            if (story == null) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("هذا الخبر غير موجود في النسخة المخزنة.") }
                            else StoryDetails(story, pref.dataSaver, { vm.bookmark(key.id) })
                        }
                    })
                }
            }
        }
    }
}

@Composable private fun Stories(rows: List<Story>, saver: Boolean, open: (Story) -> Unit, empty: String, refresh: (() -> Unit)? = null) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (rows.isEmpty()) item("empty", "empty") {
            Column { Text(empty); refresh?.let { TextButton(onClick = it) { Text("تحديث النسخة") } } }
        }
        items(rows, key = { it.article.id }, contentType = { "article" }) { StoryCard(it, saver) { open(it) } }
    }
}
@Composable private fun StoryCard(story: Story, saver: Boolean, open: () -> Unit) {
    val a = story.article
    Card(onClick = open, modifier = Modifier.fillMaxWidth()) {
        if (!saver && secureUrl(a.image)) AsyncImage(a.image, null, Modifier.fillMaxWidth().height(136.dp), contentScale = ContentScale.Crop)
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(a.regionName + if (story.saved) " • محفوظ" else "", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text(a.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Text("${a.source} • ${relative(a.publishedAt)}", style = MaterialTheme.typography.bodySmall)
            if (a.related.isNotEmpty()) Text("غطّاه ${a.related.size + 1} مصادر", style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable private fun StoryDetails(story: Story, saver: Boolean, bookmark: () -> Unit) {
    val context = LocalContext.current
    val a = story.article
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text(a.title, style = MaterialTheme.typography.headlineSmall)
            Text("${a.source} • ${a.regionName} • ${relative(a.publishedAt)}", style = MaterialTheme.typography.labelLarge)
        }
        if (!saver && secureUrl(a.image)) item { AsyncImage(a.image, null, Modifier.fillMaxWidth().height(180.dp), contentScale = ContentScale.Crop) }
        item { if (a.summary.isNotBlank()) Text(a.summary) }
        item {
            Button(onClick = { launchUrl(context, a.url) }) { Text("افتح المصدر") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = bookmark) { Text(if (story.saved) "إزالة الحفظ" else "حفظ") }
                OutlinedButton(onClick = {
                    val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "${a.title}\n${a.source}\n${a.url}")
                    context.startActivity(Intent.createChooser(share, "مشاركة الخبر"))
                }) { Text("مشاركة") }
            }
        }
        if (a.related.isNotEmpty()) item { Text("غطّته عدة مصادر", style = MaterialTheme.typography.titleMedium) }
        items(a.related.filter { secureUrl(it.url) }, key = { it.url }) { s -> TextButton(onClick = { launchUrl(context, s.url) }) { Text(s.source) } }
    }
}

private fun launchUrl(context: Context, url: String) {
    if (!secureUrl(url)) return
    runCatching { CustomTabsIntent.Builder().build().launchUrl(context, Uri.parse(url)) }
        .onFailure { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } }
}
private fun relative(time: String): String = runCatching {
    val days = Duration.between(Instant.parse(time), Instant.now()).toDays().coerceAtLeast(0)
    when (days) { 0L -> "منذ أقل من يوم"; 1L -> "منذ يوم"; 2L -> "منذ يومين"; else -> "منذ $days أيام" }
}.getOrDefault(time.take(10))
