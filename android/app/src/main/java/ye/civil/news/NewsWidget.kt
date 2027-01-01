package ye.civil.news

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.*
import androidx.glance.appwidget.*
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.layout.*
import androidx.glance.text.*
import androidx.work.*

class NewsWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget = NewsWidget() }

class NewsWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val repo = (context.applicationContext as NewsApplication).repo
        val date = repo.edition()?.date
        val titles = repo.latest().asSequence().map { it.article }.filter { it.publishedAt.take(10) == date }.take(3).map { it.title }.toList()
        provideContent {
            GlanceTheme {
                Column(GlanceModifier.fillMaxSize().background(GlanceTheme.colors.surface).padding(12.dp)) {
                    Text("ملخص أخبار اليمن", style = label(17, true), modifier = GlanceModifier.clickable(actionStartActivity<MainActivity>()))
                    Text(date ?: "لم تُنزّل نسخة بعد", style = label(12))
                    if (titles.isEmpty() && date != null) Text("لا عناوين في هذه النسخة", style = label(12))
                    titles.forEach { Text(it, maxLines = 1, style = label(13)) }
                    Text("تحديث", style = label(13, true), modifier = GlanceModifier.padding(top = 4.dp).clickable(actionRunCallback<RefreshWidget>()))
                }
            }
        }
    }
    @Composable private fun label(size: Int, bold: Boolean = false) = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = size.sp,
        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal, textAlign = TextAlign.End)
}

class RefreshWidget : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: androidx.glance.action.ActionParameters) {
        val request = OneTimeWorkRequestBuilder<NewsSyncWorker>().setConstraints(Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
        WorkManager.getInstance(context).enqueueUniqueWork("widget_sync", ExistingWorkPolicy.KEEP, request)
    }
}
suspend fun updateNewsWidgets(context: Context) { NewsWidget().updateAll(context) }
