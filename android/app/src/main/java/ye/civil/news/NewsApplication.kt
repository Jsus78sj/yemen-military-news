package ye.civil.news

import android.Manifest
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.*
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import ye.civil.news.data.NewsRepository

class NewsApplication : Application() {
    val repo by lazy { NewsRepository(this) }
}

fun scheduleNews(context: Context) {
    val request = PeriodicWorkRequestBuilder<NewsSyncWorker>(30, TimeUnit.MINUTES)
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
    WorkManager.getInstance(context).enqueueUniquePeriodicWork("civil_news_refresh", ExistingPeriodicWorkPolicy.KEEP, request)
}

class NewsSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        (applicationContext as NewsApplication).repo.refresh()
        updateNewsWidgets(applicationContext)
        Result.success()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        if (runAttemptCount < 3) Result.retry() else Result.failure()
    }
}

private const val TOPIC = "daily_digest"
private const val CHANNEL = "daily_news"
suspend fun setDigest(enabled: Boolean) {
    if (!BuildConfig.FIREBASE_READY) return
    val messaging = FirebaseMessaging.getInstance()
    if (enabled) {
        messaging.isAutoInitEnabled = true
        messaging.subscribeToTopic(TOPIC).await()
    } else {
        messaging.unsubscribeFromTopic(TOPIC).await()
        messaging.isAutoInitEnabled = false
    }
}

class NewsMessagingService : FirebaseMessagingService() {
    override fun onMessageReceived(message: RemoteMessage) {
        val settings = (application as NewsApplication).repo.prefs.value
        val edition = message.data["edition"]?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return
        if (!settings.digest || edition > LocalDate.now(ZoneOffset.UTC).minusDays(2)) return
        val hour = LocalTime.now().hour
        if (settings.quiet && (if (settings.quietStart < settings.quietEnd) hour in settings.quietStart until settings.quietEnd else hour >= settings.quietStart || hour < settings.quietEnd)) return
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL, "الملخص اليومي", NotificationManager.IMPORTANCE_DEFAULT))
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val action = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notice = NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_news)
            .setContentTitle("ملخص أخبار اليمن").setContentText("نسخة $edition متاحة للقراءة").setContentIntent(action)
            .setAutoCancel(true).setOnlyAlertOnce(true).build()
        NotificationManagerCompat.from(this).notify(edition.toEpochDay().toInt(), notice)
    }
}
