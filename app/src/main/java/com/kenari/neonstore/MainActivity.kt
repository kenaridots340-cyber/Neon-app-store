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
    companion object {
        private val installInProgress = AtomicBoolean(false)
        fun completeInstall() { installInProgress.set(false) }
    }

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
        @JavascriptInterface fun browseAndroidApps() = runOnUiThread { openUrl("https://f-droid.org/en/packages/") }
        @JavascriptInterface fun browseGames() = runOnUiThread { openUrl("https://f-droid.org/en/categories/games/") }
        @JavascriptInterface fun installApp(packageName: String) {
            if (!validPackage(packageName)) {
                showMessage("Invalid app package identifier.")
                return
            }
            if (!installInProgress.compareAndSet(false, true)) {
                showMessage("An install is already queued. Wait for Android to finish or cancel it before starting another.")
                return
            }
            runOnUiThread {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
                    installInProgress.set(false)
                    showMessage("Allow Neon App Store to install apps, then tap Install again.")
                    openInstallPermissionSettings()
                } else {
                    showMessage("Preparing the latest compatible APK…")
                    worker.execute { downloadAndInstall(packageName) }
                }
            }
        }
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
                readTimeout = 30000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "NeonAppStore/1.7.6")
            }
            check(indexConnection.responseCode == HttpURLConnection.HTTP_OK) {
                "App catalog returned HTTP ${indexConnection.responseCode}."
            }
            val packages = JSONObject(indexConnection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
                .optJSONObject("packages") ?: error("The app catalog response was invalid.")
            val versions = packages.optJSONArray(packageName) ?: error("This app is not listed in the F-Droid repository.")
            var selected: JSONObject? = null
            for (i in 0 until versions.length()) {
                val item = versions.optJSONObject(i) ?: continue
                val minSdk = item.optInt("minSdkVersion", 1)
                val maxSdk = item.optInt("maxSdkVersion", Int.MAX_VALUE)
                val nativeCodes = item.optJSONArray("nativecode")
                val abiCompatible = nativeCodes == null || nativeCodes.length() == 0 ||
                    Build.SUPPORTED_ABIS.any { abi -> (0 until nativeCodes.length()).any { nativeCodes.optString(it) == abi } }
                if (Build.VERSION.SDK_INT in minSdk..maxSdk && abiCompatible &&
                    (selected == null || item.optLong("versionCode") > selected.optLong("versionCode"))) {
                    selected = item
                }
            }
            val apk = selected ?: error("No APK compatible with this Android version and CPU was found.")
            val apkName = apk.optString("apkName").takeIf { it.isNotBlank() && !it.contains("..") && !it.startsWith("/") }
                ?: error("The catalog did not provide a valid APK filename.")
            apkConnection = (URL("https://f-droid.org/repo/$apkName").openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 90000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "NeonAppStore/1.7.6")
            }
            check(apkConnection.responseCode == HttpURLConnection.HTTP_OK) {
                "APK download returned HTTP ${apkConnection.responseCode}."
            }
            val installer = packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            params.setAppPackageName(packageName)
            sessionId = installer.createSession(params)
            installer.openSession(sessionId).use { session ->
                apkConnection.inputStream.use { input ->
                    session.openWrite("base.apk", 0, apkConnection.contentLength.toLong()).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                        }
                        session.fsync(output)
                    }
                }
                val callback = Intent(this, InstallStatusReceiver::class.java)
                    .setAction(InstallStatusReceiver.ACTION_INSTALL_STATUS)
                val pending = PendingIntent.getBroadcast(
                    this, sessionId, callback,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                )
                session.commit(pending.intentSender)
            }
            showMessage("APK sent to Android Installer. Complete the system confirmation if prompted.")
        } catch (e: Exception) {
            if (sessionId >= 0) {
                try { packageManager.packageInstaller.abandonSession(sessionId) } catch (_: Exception) { }
            }
            showMessage("Could not prepare this app: ${e.message ?: "unknown error"}")
        } finally {
            indexConnection?.disconnect()
            apkConnection?.disconnect()
            // Release the app-side queue after handoff; Android owns confirmation and installation.
            installInProgress.set(false)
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