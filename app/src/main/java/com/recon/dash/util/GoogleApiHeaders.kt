package com.recon.dash.util

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.net.HttpURLConnection
import java.security.MessageDigest

/**
 * Identifies this app to Google REST APIs so API keys can be restricted to "Android apps"
 * (package name + signing-cert SHA-1) in the Cloud console. The Google SDKs send these headers
 * automatically; our raw HttpURLConnection calls must add them by hand.
 */
object GoogleApiHeaders {
    private var packageName: String = ""
    private var certSha1: String = ""

    fun init(context: Context) {
        packageName = context.packageName
        certSha1 = runCatching { signingSha1(context) }.getOrDefault("")
    }

    fun apply(conn: HttpURLConnection) {
        if (packageName.isNotEmpty()) conn.setRequestProperty("X-Android-Package", packageName)
        if (certSha1.isNotEmpty()) conn.setRequestProperty("X-Android-Cert", certSha1)
    }

    /** Uppercase hex SHA-1 without colons, as Google expects. */
    @Suppress("DEPRECATION")
    private fun signingSha1(context: Context): String {
        val pm = context.packageManager
        val sig = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            val si = info.signingInfo ?: return ""
            (if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory).firstOrNull()
        } else {
            pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures?.firstOrNull()
        } ?: return ""
        val digest = MessageDigest.getInstance("SHA-1").digest(sig.toByteArray())
        return digest.joinToString("") { "%02X".format(it) }
    }
}
