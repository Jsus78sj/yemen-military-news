package ye.civil.news

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import kotlinx.coroutines.flow.MutableStateFlow
import ye.civil.news.ui.NewsApp
import ye.civil.news.ui.NewsViewModel

class MainActivity : ComponentActivity() {
    private val model by viewModels<NewsViewModel>()
    private val requested = MutableStateFlow<String?>(null)
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) model.toggleDigest(true) else model.error("إذن الإشعارات غير مفعّل.")
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        scheduleNews(this)
        readLink(intent)
        model.start()
        setContent { NewsApp(model, requested, { requested.value = null }, ::changeDigest) }
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); readLink(intent) }
    private fun readLink(intent: Intent) {
        requested.value = intent.data?.takeIf { it.scheme == "yemencivilnews" && it.host == "article" }?.lastPathSegment
            ?.takeIf { it.matches(Regex("[a-f0-9]{12}")) }
    }
    private fun changeDigest(enabled: Boolean) {
        if (enabled && Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else model.toggleDigest(enabled)
    }
}
