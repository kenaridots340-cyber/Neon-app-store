package com.kenari.neonstore

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var web: WebView
    private val pickApk = 4107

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
                if (!packageName.matches(Regex("[A-Za-z0-9_.]+"))) return@runOnUiThread
                openUrl("https://f-droid.org/en/packages/$packageName/")
            }
        }
        @JavascriptInterface fun installApk() { runOnUiThread { chooseApk() } }
        @JavascriptInterface fun permissions() { runOnUiThread { openInstallPermissionSettings() } }
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (_: Exception) {
            Toast.makeText(this, "No compatible browser is available.", Toast.LENGTH_LONG).show()
        }
    }

    private fun chooseApk() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/vnd.android.package-archive"
        }
        startActivityForResult(intent, pickApk)
    }

    private fun openInstallPermissionSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
        } else {
            Toast.makeText(this, "Install permission is already available to this app", Toast.LENGTH_LONG).show()
        }
    }

    @Deprecated("Android document-picker callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == pickApk && resultCode == Activity.RESULT_OK) {
            val apk = data?.data ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
                openInstallPermissionSettings()
                Toast.makeText(this, "Enable Neon App Store in Install unknown apps, then select the APK again.", Toast.LENGTH_LONG).show()
                return
            }
            val install = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apk, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try { startActivity(install) }
            catch (_: Exception) { Toast.makeText(this, "APK may be incompatible or blocked by this device.", Toast.LENGTH_LONG).show() }
        }
    }

    override fun onBackPressed() {
        if (::web.isInitialized && web.canGoBack()) web.goBack() else super.onBackPressed()
    }
}
