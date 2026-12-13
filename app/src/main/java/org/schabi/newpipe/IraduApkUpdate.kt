package org.schabi.newpipe

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.util.AtomicFile
import android.util.Log
import androidx.core.content.pm.PackageInfoCompat
import androidx.core.net.toUri
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.schedulers.Schedulers
import java.io.File
import java.io.IOException
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import org.json.JSONObject

internal class IraduApkUpdate(private val activity: MainActivity) : DefaultLifecycleObserver {
    private var check: Disposable? = null
    private var dialog: AlertDialog? = null
    private var returningFromDownload = false

    override fun onStart(owner: LifecycleOwner) {
        val suppressDialog = returningFromDownload
        returningFromDownload = false
        val context = activity.applicationContext
        check = Single.fromCallable { remoteVersion(context) }
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe({ version ->
                if (version > BuildConfig.VERSION_CODE && !suppressDialog) {
                    showDialog()
                }
            }, { error -> Log.w(TAG, "Could not check Iradu APK", error) })
    }

    override fun onStop(owner: LifecycleOwner) {
        check?.dispose()
        check = null
        dialog?.dismiss()
        dialog = null
    }

    private fun showDialog() {
        dialog = AlertDialog.Builder(activity)
            .setTitle(R.string.iradu_apk_update_title)
            .setMessage(R.string.iradu_apk_update_message)
            .setNegativeButton(R.string.iradu_apk_update_close, null)
            .setPositiveButton(R.string.iradu_apk_update_download) { _, _ ->
                try {
                    activity.startActivity(Intent(Intent.ACTION_VIEW, APK_URL.toUri()))
                    returningFromDownload = true
                } catch (e: android.content.ActivityNotFoundException) {
                    Log.w(TAG, "No browser available to download the APK", e)
                }
            }
            .show()
    }

    companion object {
        private const val TAG = "IraduApkUpdate"
        private const val APK_URL =
            "https://ki6.com.br/iradumusic/donwload/iradumusic.apk"
        private const val MAX_APK_BYTES = 150L * 1024 * 1024
        private const val RELEASE_PACKAGE = "com.iradu.music"

        @Synchronized
        private fun remoteVersion(context: Context): Long {
            val cache = AtomicFile(File(context.filesDir, "iradu_apk_version.json"))
            val saved = runCatching { JSONObject(cache.readFully().decodeToString()) }
                .getOrDefault(JSONObject())
            val connection = URL(APK_URL).openConnection() as HttpsURLConnection
            try {
                connection.connectTimeout = 8000
                connection.readTimeout = 8000
                if (saved.optLong("versionCode") > 0) {
                    saved.optString("etag").takeIf { it.isNotEmpty() }?.let {
                        connection.setRequestProperty("If-None-Match", it)
                    }
                    saved.optString("lastModified").takeIf { it.isNotEmpty() }?.let {
                        connection.setRequestProperty("If-Modified-Since", it)
                    }
                }
                when (connection.responseCode) {
                    304 -> return saved.optLong("versionCode")
                    200 -> Unit
                    else -> throw IOException("HTTP ${connection.responseCode}")
                }
                val apk = readArchive(context, connection)
                if (apk.packageName != RELEASE_PACKAGE && apk.packageName != BuildConfig.APPLICATION_ID) {
                    throw IOException("Unexpected APK package")
                }
                val version = PackageInfoCompat.getLongVersionCode(apk)
                val metadata = JSONObject()
                    .put("versionCode", version)
                    .put("lastModified", connection.getHeaderField("Last-Modified").orEmpty())
                    .put("etag", connection.getHeaderField("ETag").orEmpty())
                val output = cache.startWrite()
                try {
                    output.write(metadata.toString().encodeToByteArray())
                    cache.finishWrite(output)
                } catch (e: IOException) {
                    cache.failWrite(output)
                    throw e
                }
                return version
            } finally {
                connection.disconnect()
            }
        }

        @Suppress("DEPRECATION")
        private fun readArchive(context: Context, connection: HttpsURLConnection): PackageInfo {
            val contentType = connection.contentType.orEmpty().substringBefore(';').trim()
            if (contentType.startsWith("text/") || connection.contentLength > MAX_APK_BYTES) {
                throw IOException("Invalid APK response")
            }
            val archive = File.createTempFile("iradu-update-", ".apk", context.cacheDir)
            try {
                connection.inputStream.use { input ->
                    archive.outputStream().use { output ->
                        val buffer = ByteArray(32 * 1024)
                        var total = 0L
                        var size = input.read(buffer)
                        while (size != -1) {
                            total += size
                            if (total > MAX_APK_BYTES) throw IOException("APK exceeds size limit")
                            output.write(buffer, 0, size)
                            size = input.read(buffer)
                        }
                    }
                }
                return context.packageManager.getPackageArchiveInfo(archive.absolutePath, 0)
                    ?: throw IOException("Response did not contain a readable APK")
            } finally {
                archive.delete()
            }
        }
    }
}
