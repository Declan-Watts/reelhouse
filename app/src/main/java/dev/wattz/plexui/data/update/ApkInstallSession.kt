package dev.wattz.plexui.data.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.UUID

internal enum class InstallResult { Installed, Canceled, Failed }

internal suspend fun installUpdate(
    context: Context,
    apk: File,
    onConfirmation: suspend (Intent) -> Unit,
): InstallResult {
    val installer = context.packageManager.packageInstaller
    val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
        setAppPackageName(context.packageName)
        setSize(apk.length())
        if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
    }
    val sessionId = installer.createSession(params)
    val action = "${context.packageName}.UPDATE_RESULT.${UUID.randomUUID()}"
    val results = Channel<Intent>(Channel.UNLIMITED)
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == action && intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1) == sessionId) {
                results.trySend(intent)
            }
        }
    }

    var receiverRegistered = false
    var callback: PendingIntent? = null
    var result = InstallResult.Failed
    try {
        ContextCompat.registerReceiver(context, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
        receiverRegistered = true
        // PackageInstaller adds the result and (when needed) the confirmation intent.
        callback = PendingIntent.getBroadcast(
            context,
            sessionId,
            Intent(action).setPackage(context.packageName),
            PendingIntent.FLAG_MUTABLE,
        )
        installer.openSession(sessionId).use { session ->
            session.openWrite("base.apk", 0, apk.length()).use { output ->
                apk.inputStream().use { it.copyTo(output) }
                session.fsync(output)
            }
            session.commit(callback.intentSender)
        }
        result = withTimeoutOrNull(30 * 60 * 1_000L) { awaitInstallResult(results, onConfirmation) }
            ?: InstallResult.Failed
        return result
    } finally {
        callback?.cancel()
        if (receiverRegistered) context.unregisterReceiver(receiver)
        results.close()
        if (result != InstallResult.Installed) runCatching { installer.abandonSession(sessionId) }
    }
}

private suspend fun awaitInstallResult(
    results: Channel<Intent>,
    onConfirmation: suspend (Intent) -> Unit,
): InstallResult {
    while (true) {
        val result = results.receive()
        when (result.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmation = IntentCompat.getParcelableExtra(result, Intent.EXTRA_INTENT, Intent::class.java)
                    ?: return InstallResult.Failed
                onConfirmation(confirmation)
            }
            PackageInstaller.STATUS_SUCCESS -> return InstallResult.Installed
            PackageInstaller.STATUS_FAILURE_ABORTED -> return InstallResult.Canceled
            else -> return InstallResult.Failed
        }
    }
}
