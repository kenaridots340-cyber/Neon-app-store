package com.kenari.neonstore

import android.app.Activity
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : Activity() {
    private lateinit var web: WebView
    private val worker = Executors.newSingleThreadExecutor()
    private val installing = AtomicBoolean(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.allowFileAccess = true
        web.webViewClient = WebViewClient()
        web.webChromeClient = WebChromeClient()
        web.addJavascriptInterface(StoreBridge(), "Neon")
        setContentView(web)
        web.loadUrl("file:///android_asset/index.html")
    }

    inner class StoreBridge {
        @JavascriptInterface fun browseAndroidApps() = runOnUiThread { openUrl("https://f-droid.org/en/packages/") }
        @JavascriptInterface fun browseGames() = runOnUiThread { openUrl("https://f-droid.org/en/categories/games/") }
        @JavascriptInterface fun openApp(packageName: String) {
            if (validPackage(packageName)) runOnUiThread { openUrl("https://f-droid.org/en/packages/$packageName/") }
        }
        @JavascriptInterface fun installApp(packageName: String) {
            if (!validPackage(packageName)) {
                showMessage("Invalid app package identifier.")
                return
            }
            if (!installing.compareAndSet(false, true)) {
                showMessage("An install is already in progress.")
                return
            }
            runOnUiThread {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
                    installing.set(false)
                    showMessage("Allow Neon App Store to install apps, then tap Install again.")
                    openInstallPermissionSettings()
                } else {
                    showMessage("Downloading a compatible APK…")
                    worker.execute { downloadAndInstall(packageName) }
                }
            }
        }
        @JavascriptInterface fun installApk() = runOnUiThread { showMessage("Use an app's Install button to download its APK.") }
        @JavascriptInterface fun permissions() = runOnUiThread { openInstallPermissionSettings() }
    }

    private fun validPackage(name: String) = name.matches(Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+"))

    private fun showMessage(message: String) {
        runOnUiThread { Toast.makeText(this, message, Toast.LENGTH_LONG).show() }
    }

    private fun downloadAndInstall(packageName: String) {
        var indexConnection: HttpURLConnection? = null
        var apkConnection: HttpURLConnection? = null
        var sessionId = -1
        try {
            indexConnection = (URL("https://f-droid.org/repo/index-v1.json").openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 25000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "NeonAppStore/1.7.5")
            }
            if (indexConnection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IllegalStateException("App catalog returned HTTP ${indexConnection.responseCode}.")
            }
            val indexText = indexConnection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val packages = JSONObject(indexText).optJSONObject("packages")
                ?: throw IllegalStateException("The app catalog response was invalid.")
            val versions = packages.optJSONArray(packageName)
                ?: throw IllegalStateException("This app is not currently listed in the F-Droid repository.")
            var selected: JSONObject? = null
            for (i in 0 until versions.length()) {
                val item = versions.optJSONObject(i) ?: continue
                val minSdk = item.optInt("minSdkVersion", 1)
                val maxSdk = item.optInt("maxSdkVersion", Int.MAX_VALUE)
                if (Build.VERSION.SDK_INT in minSdk..maxSdk &&
                    (selected == null || item.optLong("versionCode") > selected.optLong("versionCode"))) {
                    selected = item
                }
            }
            val apkName = selected?.optString("apkName")?.takeIf { it.isNotBlank() && !it.contains("..") }
                ?: throw IllegalStateException("No compatible APK was found for this device.")
            apkConnection = (URL("https://f-droid.org/repo/$apkName").openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 60000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "NeonAppStore/1.7.5")
            }
            if (apkConnection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IllegalStateException("APK download returned HTTP ${apkConnection.responseCode}.")
            }
            val installer = packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            params.setAppPackageName(packageName)
            sessionId = installer.createSession(params)
            installer.openSession(sessionId).use { session ->
                apkConnection.inputStream.use { input ->
                    session.openWrite("base.apk", 0, apkConnection.contentLengthLong).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                        }
                        session.fsync(output)
                    }
                }
                val callback = Intent(this, InstallStatusReceiver::class.java).setAction(InstallStatusReceiver.ACTION_INSTALL_STATUS)
                val pending = PendingIntent.getBroadcast(
                    this, sessionId, callback,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                )
                session.commit(pending.intentSender)
            }
            showMessage("Download complete. Android will ask you to confirm installation.")
        } catch (e: Exception) {
            if (sessionId >= 0) {
                try { packageManager.packageInstaller.abandonSession(sessionId) } catch (_: Exception) { }
            }
            showMessage("Could not install this app: ${e.message ?: "unknown error"}")
        } finally {
            indexConnection?.disconnect()
            apkConnection?.disconnect()
            installing.set(false)
        }
    }

    private fun openUrl(url: String) {
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)) }
        catch (_: Exception) { showMessage("No compatible browser is available.") }
    }

    private fun openInstallPermissionSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
            try { startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))) }
            catch (_: Exception) { showMessage("Open Android Settings and allow installs for Neon App Store.") }
        } else showMessage("Install permission is already available.")
    }

    override fun onDestroy() {
        worker.shutdown()
        if (::web.isInitialized) web.destroy()
        super.onDestroy()
    }

    @Deprecated("Back navigation")
    override fun onBackPressed() {
        if (::web.isInitialized && web.canGoBack()) web.goBack() else super.onBackPressed()
    }
}
