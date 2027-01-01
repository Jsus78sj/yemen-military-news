package ye.civil.news.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ye.civil.news.BuildConfig
import ye.civil.news.data.Story
import ye.civil.news.domain.Preferences
import ye.civil.news.domain.Region

private class Projection(w: Float, h: Float, zoom: Float, private val drag: Offset) {
    // Includes every bundled island (41.83–54.54 E, 12.11–19.00 N) and room for badges.
    private val base = minOf(w / 14.0f, h / 8.0f) * zoom
    private val origin = Offset(w / 2, h / 2)
    private val center = Offset(48.1846f, 15.5536f)
    fun screen(lon: Float, lat: Float) = origin + drag + Offset((lon - center.x) * base, (center.y - lat) * base)
    fun geo(p: Offset): Offset = (p - origin - drag).let { Offset(center.x + it.x / base, center.y - it.y / base) }
}
internal fun contains(ring: List<List<Float>>, p: Offset): Boolean {
    if (ring.size < 3) return false
    var inside = false
    var j = ring.lastIndex
    for (i in ring.indices) {
        val (x, y) = ring[i]; val (u, v) = ring[j]
        if ((y > p.y) != (v > p.y) && p.x < (u - x) * (p.y - y) / (v - y) + x) inside = !inside
        j = i
    }
    return inside
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun GovernorateMap(regions: List<Region>, counts: Map<String, Int>, edition: String?, all: List<Story>, open: (Story) -> Unit, onRegion: (String) -> Unit) {
    val zoom = remember { mutableFloatStateOf(1f) }
    val drag = remember { mutableStateOf(Offset.Zero) }
    var selected by remember { mutableStateOf<Region?>(null) }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val measure = rememberTextMeasurer()
    val colors = MaterialTheme.colorScheme
    val badgeSize = with(LocalDensity.current) { 11.dp.toPx() }
    val zero = colors.surfaceVariant
    val mid = Color(0xFFF1BD65)
    val high = Color(0xFFE49895)
    fun paint(n: Int) = when { n == 0 -> zero; n < 3 -> mid; else -> high }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Text("ملخص المحافظات", style = MaterialTheme.typography.titleLarge)
        Text(edition?.let { "نسخة $it • عدد الأخبار المنشورة، لا عدد الحوادث" } ?: "لا توجد نسخة مخزنة", style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TextButton(onClick = { zoom.floatValue = 1f; drag.value = Offset.Zero }) { Text("إعادة الضبط") }
            TextButton(onClick = { zoom.floatValue = (zoom.floatValue * 1.25f).coerceAtMost(5f) }) { Text("تكبير") }
            TextButton(onClick = { zoom.floatValue = (zoom.floatValue / 1.25f).coerceAtLeast(1f) }) { Text("تصغير") }
        }
        Canvas(Modifier.weight(1f).fillMaxWidth().clipToBounds().pointerInput(regions) {
            detectTransformGestures { centroid, pan, scale, _ ->
                val old = zoom.floatValue
                val next = (old * scale).coerceIn(1f, 5f)
                val center = Offset(size.width / 2f, size.height / 2f)
                val delta = (drag.value + center - centroid) * (next / old) + centroid - center + pan
                drag.value = Offset(delta.x.coerceIn(-size.width * next / 2, size.width * next / 2), delta.y.coerceIn(-size.height * next / 2, size.height * next / 2))
                zoom.floatValue = next
            }
        }.pointerInput(regions) {
            detectTapGestures { tap ->
                val p = Projection(size.width.toFloat(), size.height.toFloat(), zoom.floatValue, drag.value).geo(tap)
                selected = regions.firstOrNull { r -> r.polygons.any { polygon -> contains(polygon.first(), p) && polygon.drop(1).none { contains(it, p) } } }
            }
        }) {
            val project = Projection(size.width, size.height, zoom.floatValue, drag.value)
            regions.forEach { r ->
                val path = Path().apply {
                    fillType = PathFillType.EvenOdd
                    r.polygons.flatten().forEach { ring ->
                        ring.forEachIndexed { i, a -> val p = project.screen(a[0], a[1]); if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) }
                        close()
                    }
                }
                drawPath(path, paint(counts[r.id] ?: 0))
                drawPath(path, colors.outline, style = Stroke(1.dp.toPx()))
            }
            regions.forEach { r ->
                val n = counts[r.id] ?: 0
                if (n > 0) {
                    val p = project.screen(r.center[0], r.center[1]); drawCircle(colors.primary, badgeSize, p)
                    val number = measure.measure(n.toString(), TextStyle(color = colors.onPrimary, fontWeight = FontWeight.Bold, fontSize = 10.sp))
                    drawText(number, topLeft = p - Offset(number.size.width / 2f, number.size.height / 2f))
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0 to "٠: لا أخبار", 1 to "١–٢", 3 to "٣ فأكثر").forEach { (n, label) ->
                Surface(color = paint(n), contentColor = if (n == 0) colors.onSurfaceVariant else Color(0xFF261C16), shape = MaterialTheme.shapes.small) { Text(label, Modifier.padding(8.dp)) }
            }
        }
        var choose by remember { mutableStateOf(false) }
        Box { TextButton(onClick = { choose = true }) { Text("اختر محافظة من القائمة") }
            DropdownMenu(expanded = choose, onDismissRequest = { choose = false }) {
                regions.forEach { r -> DropdownMenuItem(text = { Text(r.name) }, onClick = { choose = false; selected = r }) }
            }
        }
    }
    selected?.let { r ->
        val stories = remember(all, edition, r) { all.filter { it.article.regionId == r.id && it.article.publishedAt.take(10) == edition } }
        ModalBottomSheet(onDismissRequest = { selected = null }, sheetState = sheet) {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 430.dp), contentPadding = PaddingValues(16.dp)) {
                item { Text(r.name, style = MaterialTheme.typography.titleLarge) }
                if (stories.isEmpty()) item { Text("لا توجد أخبار لهذه المحافظة في النسخة الحالية.") }
                items(stories, key = { it.article.id }) { row -> TextButton(onClick = { selected = null; open(row) }) { Text(row.article.title) } }
                item { Button(onClick = { selected = null; onRegion(r.id) }) { Text("عرض كل أخبار المحافظة") } }
            }
        }
    }
}

@Composable fun SettingsScreen(pref: Preferences, regions: List<Region>, sources: List<String>, busy: Boolean,
                               change: ((Preferences) -> Preferences) -> Unit, digest: (Boolean) -> Unit) {
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Text("المظهر", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("system" to "النظام", "light" to "فاتح", "dark" to "داكن").forEach { (key, name) ->
                    FilterChip(pref.theme == key, { change { it.copy(theme = key) } }, label = { Text(name) })
                }
            }
            SettingSwitch("توفير البيانات", pref.dataSaver) { b -> change { it.copy(dataSaver = b) } }
            SettingSwitch("الملخص اليومي", pref.digest, enabled = BuildConfig.FIREBASE_READY && !busy, onChange = digest)
            if (!BuildConfig.FIREBASE_READY) Text("الإشعارات غير مهيأة في هذه النسخة.", style = MaterialTheme.typography.bodySmall)
            SettingSwitch("ساعات الهدوء", pref.quiet, enabled = pref.digest) { b -> change { it.copy(quiet = b) } }
            if (pref.quiet && pref.digest) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    HourMenu("من", pref.quietStart) { h -> change { it.copy(quietStart = h) } }
                    HourMenu("إلى", pref.quietEnd) { h -> change { it.copy(quietEnd = h) } }
                }
                Text("يُكتم الملخص خلال هذه الساعات حسب وقت الهاتف.", style = MaterialTheme.typography.bodySmall)
            }
        }
        item { Text("المحافظات المفضلة", style = MaterialTheme.typography.titleMedium) }
        items(regions, key = { "region:${it.id}" }) { r ->
            SettingSwitch(r.name, r.id in pref.favorites) { b -> change { it.copy(favorites = if (b) it.favorites + r.id else it.favorites - r.id) } }
        }
        item { Text("المصادر المفضلة", style = MaterialTheme.typography.titleMedium) }
        items(sources, key = { "source:$it" }) { source ->
            SettingSwitch(source, source in pref.sources) { b -> change { it.copy(sources = if (b) it.sources + source else it.sources - source) } }
        }
    }
}
@Composable private fun SettingSwitch(title: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    ListItem(headlineContent = { Text(title) }, trailingContent = { Switch(checked, onChange, enabled = enabled) })
}
@Composable private fun HourMenu(label: String, hour: Int, pick: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    fun time(h: Int) = h.toString().padStart(2, '0') + ":00"
    Box {
        OutlinedButton(onClick = { expanded = true }) { Text("$label ${time(hour)}") }
        DropdownMenu(expanded, { expanded = false }) {
            (0..23).forEach { h -> DropdownMenuItem(text = { Text(time(h)) }, onClick = { expanded = false; pick(h) }) }
        }
    }
}
