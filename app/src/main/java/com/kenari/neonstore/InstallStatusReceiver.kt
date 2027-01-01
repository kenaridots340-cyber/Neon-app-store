package com.kenari.neonstore

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.widget.Toast

class InstallStatusReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_INSTALL_STATUS = "com.kenari.neonstore.INSTALL_STATUS"
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_INSTALL_STATUS) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val confirmation = if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_INTENT) as? Intent
            }
            if (confirmation != null) {
                confirmation.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try { context.startActivity(confirmation) }
                catch (_: Exception) {
                    Toast.makeText(context, "Open Android's installer notification to approve or cancel.", Toast.LENGTH_LONG).show()
                }
            } else {
                Toast.makeText(context, "Android requires installation approval.", Toast.LENGTH_LONG).show()
            }
            return
        }
        MainActivity.completeInstall()
        val text = if (status == PackageInstaller.STATUS_SUCCESS) "Installation completed."
            else "Installation was not completed: \${message.ifBlank { "Android reported an installation error." }}"
        Toast.makeText(context, text, Toast.LENGTH_LONG).show()
    }
}