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

class MainActivity : Activity() {
    private lateinit var web: WebView
    private val worker = Executors.newSingleThreadExecutor()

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
        @JavascriptInterface fun browseAndroidApps() { runOnUiThread { openUrl("https://f-droid.org/en/packages/") } }
        @JavascriptInterface fun browseGames() { runOnUiThread { openUrl("https://f-droid.org/en/categories/games/") } }
        @JavascriptInterface fun openApp(packageName: String) {
            runOnUiThread {
                if (validPackage(packageName)) openUrl("https://f-droid.org/en/packages/$packageName/")
            }
        }
        @JavascriptInterface fun installApp(packageName: String) {
            if (!validPackage(packageName)) return
            runOnUiThread {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
                    Toast.makeText(this@MainActivity, "Allow Neon App Store to install apps, then tap Install again.", Toast.LENGTH_LONG).show()
                    openInstallPermissionSettings()
                    return@runOnUiThread
                }
                Toast.makeText(this@MainActivity, "Finding the latest compatible APK…", Toast.LENGTH_SHORT).show()
            }
            worker.execute { downloadAndRequestInstall(packageName) }
        }
        @JavascriptInterface fun installApk() { runOnUiThread { openUrl("https://f-droid.org/en/packages/") } }
        @JavascriptInterface fun permissions() { runOnUiThread { openInstallPermissionSettings() } }
    }

    private fun validPackage(name: String) = name.matches(Regex("[A-Za-z0-9_.]+"))

    private fun downloadAndRequestInstall(packageName: String) {
        var connection: HttpURLConnection? = null
        try {
            connection = (URL("https://f-droid.org/repo/index-v1.json").openConnection() as HttpURLConnection).apply {
                connectTimeout = 20000
                readTimeout = 30000
                setRequestProperty("User-Agent", "NeonAppStore/1.7.4")
            }
            val index = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            val versions = index.getJSONObject("packages").optJSONArray(packageName)
                ?: throw Exception("This package was not found in the F-Droid repository.")
            var selected: JSONObject? = null
            for (i in 0 until versions.length()) {
                val item = versions.getJSONObject(i)
                val minSdk = item.optInt("minSdkVersion", 1)
                if (minSdk <= Build.VERSION.SDK_INT &&
                    (selected == null || item.optLong("versionCode") > selected!!.optLong("versionCode"))) selected = item
            }
            val apkName = selected?.optString("apkName")?.takeIf { it.isNotBlank() }
                ?: throw Exception("No compatible APK was found for this Android version.")
            val apkConnection = (URL("https://f-droid.org/repo/$apkName").openConnection() as HttpURLConnection).apply {
                connectTimeout = 20000
                readTimeout = 60000
            }
            val installer = packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            params.setAppPackageName(packageName)
            val sessionId = installer.createSession(params)
            installer.openSession(sessionId).use { session ->
                apkConnection.inputStream.use { input ->
                    session.openWrite("base.apk", 0, apkConnection.contentLengthLong).use { output ->
                        input.copyTo(output)
                        session.fsync(output)
                    }
                }
                val callback = Intent(this, InstallStatusReceiver::class.java).setAction("com.kenari.neonstore.INSTALL_STATUS")
                val pending = PendingIntent.getBroadcast(this, sessionId, callback, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
                session.commit(pending.intentSender)
            }
            runOnUiThread { Toast.makeText(this, "APK downloaded. Android will show its install confirmation.", Toast.LENGTH_LONG).show() }
            apkConnection.disconnect()
        } catch (e: Exception) {
            runOnUiThread { Toast.makeText(this, "Install could not start: ${e.message ?: "download or compatibility error"}", Toast.LENGTH_LONG).show() }
        } finally { connection?.disconnect() }
    }

    private fun openUrl(url: String) {
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)) }
        catch (_: Exception) { Toast.makeText(this, "No compatible browser is available.", Toast.LENGTH_LONG).show() }
    }

    private fun openInstallPermissionSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
        } else Toast.makeText(this, "Install permission is already available to this app", Toast.LENGTH_LONG).show()
    }

    override fun onBackPressed() {
        if (::web.isInitialized && web.canGoBack()) web.goBack() else super.onBackPressed()
    }
}
