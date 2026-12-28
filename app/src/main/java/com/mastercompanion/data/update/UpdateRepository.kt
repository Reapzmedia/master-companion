package com.mastercompanion.data.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings as SystemSettings
import com.mastercompanion.BuildConfig
import com.mastercompanion.data.await
import com.mastercompanion.di.AppJson
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val version: String, val notes: String, val url: String) : UpdateState
    data class Downloading(val percent: Int) : UpdateState
    data object Installing : UpdateState
    data class Failed(val reason: String) : UpdateState
}

@Serializable
private data class ReleaseDto(
    @SerialName("tag_name") val tag: String = "",
    val body: String = "",
    val assets: List<AssetDto> = emptyList(),
)

@Serializable
private data class AssetDto(val name: String = "", @SerialName("browser_download_url") val url: String = "")

@Singleton
class UpdateRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    http: OkHttpClient,
) {
    private val http = http.newBuilder().readTimeout(60, TimeUnit.SECONDS).build()
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    /** A [quiet] check, the automatic one, only ever reports that there *is* an update. */
    suspend fun check(quiet: Boolean = false) {
        if (_state.value is UpdateState.Downloading || _state.value is UpdateState.Installing) return
        if (!quiet) _state.value = UpdateState.Checking
        try {
            val request = Request.Builder().url("https://api.github.com/repos/$REPO/releases/latest")
                .header("Accept", "application/vnd.github+json").build()
            val release = http.newCall(request).await().use {
                if (!it.isSuccessful) throw IOException("GitHub answered ${it.code}")
                withContext(Dispatchers.IO) { AppJson.decodeFromString<ReleaseDto>(it.body!!.string()) }
            }
            val apk = release.assets.firstOrNull { it.name.endsWith(".apk") }
            if (apk != null && isNewer(release.tag, BuildConfig.VERSION_NAME)) {
                _state.value = UpdateState.Available(release.tag.removePrefix("v"), release.body.trim(), apk.url)
            } else if (!quiet) {
                _state.value = UpdateState.UpToDate
            }
        } catch (e: Exception) {
            if (e !is IOException && e !is kotlinx.serialization.SerializationException) throw e
            if (!quiet) _state.value = UpdateState.Failed("Couldn't check for updates. Check your internet connection.")
        }
    }

    suspend fun downloadAndInstall() {
        val update = _state.value as? UpdateState.Available ?: return
        if (!context.packageManager.canRequestPackageInstalls()) {
            context.startActivity(
                Intent(SystemSettings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return // Still "Available": tap again after allowing it.
        }
        try {
            _state.value = UpdateState.Downloading(0)
            val apk = download(update.url)
            if (!isOurs(apk)) {
                apk.delete()
                _state.value = UpdateState.Failed("The download isn't signed with the same key as this app, so it wasn't installed.")
                return
            }
            _state.value = UpdateState.Installing
            withContext(Dispatchers.IO) { install(apk) }
        } catch (e: IOException) {
            Timber.w(e, "Update failed")
            _state.value = UpdateState.Failed("The download didn't finish. Try again.")
        }
    }

    internal fun installFinished(error: String?) {
        _state.value = if (error == null) UpdateState.Idle else UpdateState.Failed(error)
    }

    private suspend fun download(url: String): File = withContext(Dispatchers.IO) {
        val file = File(context.cacheDir, "update.apk")
        http.newCall(Request.Builder().url(url).build()).await().use { r ->
            if (!r.isSuccessful) throw IOException("Download answered ${r.code}")
            val body = r.body!!
            val total = body.contentLength()
            var done = 0L
            body.byteStream().use { input ->
                file.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        done += n
                        if (total > 0) _state.value = UpdateState.Downloading((done * 100 / total).toInt())
                    }
                }
            }
            if (total > 0 && done != total) throw IOException("Truncated download")
        }
        file
    }

    /** Android checks the signature again on install; this gives a clear message before it gets that far. */
    @Suppress("DEPRECATION")
    private fun isOurs(apk: File): Boolean {
        val pm = context.packageManager
        // Android 9 fills in signingInfo for installed apps only, not for APK files.
        val flags = PackageManager.GET_SIGNATURES or PackageManager.GET_SIGNING_CERTIFICATES
        val theirs = pm.getPackageArchiveInfo(apk.path, flags) ?: return false
        val ours = pm.getPackageInfo(context.packageName, flags)
        fun certs(p: PackageInfo) =
            (p.signingInfo?.apkContentsSigners ?: p.signatures).orEmpty().map { it.toCharsString() }.toSet()
        return theirs.packageName == ours.packageName && theirs.longVersionCode >= ours.longVersionCode &&
            certs(ours).isNotEmpty() && certs(ours) == certs(theirs)
    }

    private fun install(apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("app", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            val callback = PendingIntent.getBroadcast(
                context, id, Intent(context, InstallReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or mutable,
            )
            session.commit(callback.intentSender)
        }
    }

    companion object {
        private const val REPO = "Reapzmedia/master-companion"

        fun isNewer(remote: String, current: String): Boolean {
            fun parts(v: String) = v.removePrefix("v").substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
            val r = parts(remote)
            val c = parts(current)
            for (i in 0 until maxOf(r.size, c.size)) {
                val diff = r.getOrElse(i) { 0 } - c.getOrElse(i) { 0 }
                if (diff != 0) return diff > 0
            }
            return false
        }
    }
}

@AndroidEntryPoint
class InstallReceiver : BroadcastReceiver() {
    @Inject lateinit var updates: UpdateRepository

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                    ?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            PackageInstaller.STATUS_SUCCESS -> updates.installFinished(null)
            PackageInstaller.STATUS_FAILURE_ABORTED -> updates.installFinished("Update cancelled.")
            else -> updates.installFinished(
                "Android couldn't install the update: ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}",
            )
        }
    }
}
