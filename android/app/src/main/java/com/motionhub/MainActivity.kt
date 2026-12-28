package com.motionhub

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.delay
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class Entry(val name: String, val repo: String, val pkg: String)

private fun catalog(): List<Entry> {
    val own = BuildConfig.REPO
    val json = JSONArray(open("https://raw.githubusercontent.com/$own/main/catalog.json").inputStream.bufferedReader().readText())
    return (0 until json.length()).map { json.getJSONObject(it) }.filter { it.optString("androidPackage").isNotEmpty() }
        .map { Entry(it.getString("name"), it.getString("repo").let { r -> if (r == "self") own else r }, it.getString("androidPackage")) }
}

data class Release(val version: String, val url: String, val sha256: String)

private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
    setRequestProperty("User-Agent", "motion-hub")
    connectTimeout = 15000
    readTimeout = 30000
    if (responseCode != 200) error("GitHub returned $responseCode")
}

private fun latest(repo: String): Release {
    require(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+").matches(repo)) { "Enter the repository as owner/name" }
    val json = JSONObject(open("https://api.github.com/repos/$repo/releases/latest").inputStream.bufferedReader().readText())
    val assets = json.getJSONArray("assets")
    val apk = (0 until assets.length()).map { assets.getJSONObject(it) }
        .firstOrNull { it.getString("name").endsWith(".apk", true) } ?: error("Release has no APK")
    val digest = apk.optString("digest")
    require(digest.startsWith("sha256:")) { "GitHub lists no SHA-256 for this APK" }
    return Release(json.getString("tag_name").removePrefix("v"), apk.getString("browser_download_url"), digest.removePrefix("sha256:"))
}

private fun download(release: Release, file: File, onProgress: (Float) -> Unit) {
    val connection = open(release.url)
    val total = connection.contentLengthLong
    val hash = MessageDigest.getInstance("SHA-256")
    var done = 0L
    connection.inputStream.use { input ->
        file.outputStream().use { output ->
            val buffer = ByteArray(65536)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                output.write(buffer, 0, n)
                hash.update(buffer, 0, n)
                done += n
                if (total > 0) onProgress(done.toFloat() / total)
            }
        }
    }
    if (!hash.digest().joinToString("") { "%02x".format(it) }.equals(release.sha256, true)) {
        file.delete()
        error("Checksum does not match")
    }
}

private fun Context.installed(pkg: String): String? =
    runCatching { packageManager.getPackageInfo(pkg, 0).versionName?.removePrefix("v") }.getOrNull()

private fun Context.install(file: File) {
    if (!packageManager.canRequestPackageInstalls()) {
        startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
        return
    }
    val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
    startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(darkColorScheme(primary = Color(0xFF3B82F6), background = Color(0xFF0B1020), surface = Color(0xFF141B30))) {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("MOTION HUB", style = MaterialTheme.typography.headlineSmall)
                        var apps by remember { mutableStateOf(emptyList<Entry>()) }
                        var error by remember { mutableStateOf("") }
                        LaunchedEffect(Unit) {
                            try { apps = withContext(Dispatchers.IO) { catalog() } }
                            catch (e: Exception) { error = "Could not load apps: ${e.message}" }
                        }
                        if (error.isNotEmpty()) Text(error)
                        apps.forEach { key(it.name) { Product(applicationContext, this@MainActivity, it) } }
                    }
                }
            }
        }
    }
}

@Composable
fun Product(app: Context, activity: Context, entry: Entry) {
    val (name, repo, pkg) = entry
    var status by remember { mutableStateOf("Not checked") }
    var release by remember { mutableStateOf<Release?>(null) }
    var apk by remember { mutableStateOf<File?>(null) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun launchJob(job: suspend () -> Unit) {
        busy = true
        scope.launch {
            try { job() } catch (e: Exception) { status = "Failed: ${e.message}" }
            progress = null
            busy = false
        }
    }

    fun reset() { release = null; apk = null; status = "Not checked" }

    fun check() = launchJob {
        reset(); status = "Checking"
        val r = withContext(Dispatchers.IO) { latest(repo) }
        val current = app.installed(pkg)
        if (current == r.version) status = "Up to date: $current"
        else { release = r; status = "Update available: ${current ?: "not installed"} → ${r.version}" }
    }

    LaunchedEffect(entry) {
        while (true) {
            if (!busy) check()
            delay(6 * 60 * 60 * 1000L)
        }
    }

    // Success is reported only after the installed version is read back.
    LifecycleResumeEffect(release, apk) {
        val r = release
        if (r != null && apk != null) {
            status = if (app.installed(pkg) == r.version) "Installation successful: ${r.version}"
            else "Verified, not installed yet"
        }
        onPauseOrDispose { }
    }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(name, style = MaterialTheme.typography.titleMedium)
            Text(status)
            progress?.let { p -> LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth()) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = !busy, onClick = { check() }) { Text("Check") }
                val r = release
                if (r != null) Button(enabled = !busy, onClick = {
                    val ready = apk
                    if (ready != null) activity.install(ready) else launchJob {
                        status = "Downloading"
                        val file = File(app.cacheDir, "${r.sha256.take(16)}.apk")
                        withContext(Dispatchers.IO) { download(r, file) { progress = it } }
                        apk = file
                        activity.install(file)
                    }
                }) { Text(if (apk == null) "Update now" else "Install") }
            }
        }
    }
}
