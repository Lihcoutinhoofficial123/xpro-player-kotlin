package com.streamplayer.app.integrations

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.streamplayer.app.integrations.db.AppDb
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Downloads de filmes/episódios via WorkManager, de verdade:
 * sobrevivem ao fechamento do app, sobem pra primeiro plano com notificação
 * de progresso e botão Cancelar, RETOMAM de onde pararam (Range) quando o
 * servidor aceita, conferem o tamanho final antes de marcar pronto e só
 * marcam "failed" depois de esgotar as retentativas (erro 4xx não repete).
 * Estados: queued | running | done | failed | cancelled.
 */
class DownloadWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val url = inputData.getString(KEY_URL) ?: return Result.failure()
        val key = inputData.getString(KEY_DOWNLOAD_KEY) ?: return Result.failure()
        val fileName = inputData.getString(KEY_FILE_NAME) ?: "video.mp4"
        val db = AppDb.get(applicationContext)
        val dir = downloadsDir(applicationContext)
        val target = File(dir, fileName)
        val partial = File(dir, "$fileName.part")

        return withContext(Dispatchers.IO) {
            try {
                download(db, key, url, target, partial)
                Result.success()
            } catch (e: CancellationException) {
                withContext(NonCancellable) {
                    updateProgress(db, key, totalBytes = -1, doneBytes = partial.length(), status = STATUS_CANCELLED, path = null)
                    DownloadNotifications.cancel(applicationContext, key)
                }
                Result.success()
            } catch (e: DownloadHttpException) {
                if (e.code in HTTP_CLIENT_ERROR_RANGE) {
                    updateProgress(db, key, -1, partial.length(), STATUS_FAILED, null)
                    DownloadNotifications.finished(applicationContext, key, db, success = false)
                    Result.success()
                } else {
                    retryOrFail(db, key, partial)
                }
            } catch (e: Exception) {
                retryOrFail(db, key, partial)
            }
        }
    }

    /** Baixa (retomando o `.part` quando dá) e fecha o arquivo final conferido. */
    private suspend fun download(
        db: AppDb,
        key: String,
        url: String,
        target: File,
        partial: File,
    ) {
        val existing = db.downloads().getByKey(key)
        promoteToForeground(key, existing?.name ?: target.name, existing?.downloadedBytes ?: 0, existing?.totalBytes ?: 0)
        updateProgress(db, key, existing?.totalBytes ?: 0, partial.length(), STATUS_RUNNING, null)

        val resumeFrom = if (partial.exists()) partial.length() else 0L
        val builder =
            Request
                .Builder()
                .url(url)
                .header("User-Agent", RecordingEngine.USER_AGENT)
                .get()
        if (resumeFrom > 0) builder.header("Range", "bytes=$resumeFrom-")

        val client =
            OkHttpClient
                .Builder()
                .connectTimeout(CONNECT_TIMEOUT_SEC, TimeUnit.SECONDS)
                .readTimeout(READ_TIMEOUT_SEC, TimeUnit.SECONDS)
                .build()
        client.newCall(builder.build()).execute().use { resp ->
            if (resp.code == HTTP_RANGE_NOT_SATISFIABLE && resumeFrom > 0) {
                // O parcial já tem o arquivo inteiro: fecha sem baixar de novo.
                finishFile(db, key, target, partial)
                return
            }
            if (!resp.isSuccessful) throw DownloadHttpException(resp.code)
            val body = resp.body ?: throw IOException("resposta vazia")
            val appending = resp.code == HTTP_PARTIAL_CONTENT && resumeFrom > 0
            val total =
                when {
                    appending && body.contentLength() > 0 -> resumeFrom + body.contentLength()
                    !appending -> body.contentLength()
                    else -> existing?.totalBytes ?: 0
                }
            var done = if (appending) resumeFrom else 0L
            var lastUpdateAtMs = 0L
            body.byteStream().use { input ->
                FileOutputStream(partial, appending).use { output ->
                    val buffer = ByteArray(COPY_BUFFER_BYTES)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (read == 0) continue
                        output.write(buffer, 0, read)
                        done += read
                        val nowMs = System.currentTimeMillis()
                        if (nowMs - lastUpdateAtMs >= PROGRESS_INTERVAL_MS) {
                            lastUpdateAtMs = nowMs
                            updateProgress(db, key, total, done, STATUS_RUNNING, null)
                            DownloadNotifications.progress(
                                applicationContext,
                                key,
                                existing?.name ?: target.name,
                                done,
                                total,
                                id,
                            )
                        }
                    }
                }
            }
            if (total > 0 && done != total) {
                throw IOException("download incompleto: $done de $total bytes")
            }
            finishFile(db, key, target, partial)
        }
    }

    /** Renomeia o parcial pro final e marca pronto (só com o arquivo conferido). */
    private suspend fun finishFile(
        db: AppDb,
        key: String,
        target: File,
        partial: File,
    ) {
        if (target.exists()) target.delete()
        val renamed = runCatching { partial.renameTo(target) }.getOrDefault(false)
        val finalFile = if (renamed) target else partial
        updateProgress(db, key, finalFile.length(), finalFile.length(), STATUS_DONE, finalFile.absolutePath)
        DownloadNotifications.finished(applicationContext, key, db, success = true)
    }

    private suspend fun retryOrFail(
        db: AppDb,
        key: String,
        partial: File,
    ): Result =
        if (runAttemptCount < MAX_ATTEMPTS) {
            updateProgress(db, key, -1, partial.length(), STATUS_QUEUED, null)
            Result.retry()
        } else {
            updateProgress(db, key, -1, partial.length(), STATUS_FAILED, null)
            DownloadNotifications.finished(applicationContext, key, db, success = false)
            Result.success()
        }

    /**
     * Atualiza o progresso SEM ressuscitar download apagado: se a linha não
     * existe mais, não cria outra. totalBytes -1 = mantém o total conhecido.
     */
    private suspend fun updateProgress(
        db: AppDb,
        key: String,
        totalBytes: Long,
        doneBytes: Long,
        status: String,
        path: String?,
    ) {
        val existing = runCatching { db.downloads().getByKey(key) }.getOrNull() ?: return
        runCatching {
            db.downloads().upsert(
                existing.copy(
                    totalBytes = if (totalBytes >= 0) totalBytes else existing.totalBytes,
                    downloadedBytes = doneBytes,
                    status = status,
                    localPath = path ?: existing.localPath,
                ),
            )
        }
    }

    private suspend fun promoteToForeground(
        key: String,
        name: String,
        doneBytes: Long,
        totalBytes: Long,
    ) {
        val notification = DownloadNotifications.progressNotification(applicationContext, key, name, doneBytes, totalBytes, id)
        val info =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ForegroundInfo(
                    DownloadNotifications.notificationId(key),
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                )
            } else {
                ForegroundInfo(DownloadNotifications.notificationId(key), notification)
            }
        runCatching { setForeground(info) }
    }

    companion object {
        const val KEY_URL: String = "url"
        const val KEY_DOWNLOAD_KEY: String = "download_key"
        const val KEY_FILE_NAME: String = "file_name"
        const val STATUS_QUEUED: String = "queued"
        const val STATUS_RUNNING: String = "running"
        const val STATUS_DONE: String = "done"
        const val STATUS_FAILED: String = "failed"
        const val STATUS_CANCELLED: String = "cancelled"

        private const val MAX_ATTEMPTS: Int = 5
        private const val CONNECT_TIMEOUT_SEC: Long = 30
        private const val READ_TIMEOUT_SEC: Long = 60
        private const val COPY_BUFFER_BYTES: Int = 64 * 1024
        private const val PROGRESS_INTERVAL_MS: Long = 2_000
        private const val HTTP_PARTIAL_CONTENT: Int = 206
        private const val HTTP_RANGE_NOT_SATISFIABLE: Int = 416
        private const val HTTP_CLIENT_ERROR_MIN: Int = 400
        private const val HTTP_CLIENT_ERROR_MAX: Int = 499
        private val HTTP_CLIENT_ERROR_RANGE: IntRange = HTTP_CLIENT_ERROR_MIN..HTTP_CLIENT_ERROR_MAX
        private const val BACKOFF_SECONDS: Long = 30
        private const val FILE_NAME_MAX_CHARS: Int = 70

        /** Pasta dos downloads (armazenamento do app, sem pedir permissão). */
        fun downloadsDir(context: Context): File {
            val dir = context.applicationContext.getExternalFilesDir("downloads") ?: File(context.applicationContext.filesDir, "downloads")
            if (!dir.exists()) dir.mkdirs()
            return dir
        }

        fun workName(downloadKey: String): String = "xpro-download-${downloadKey.hashCode()}"

        /** Agenda o download (único por chave: tocar de novo não duplica). */
        fun enqueue(
            context: Context,
            entity: com.streamplayer.app.integrations.db.DownloadEntity,
        ) {
            val data =
                Data
                    .Builder()
                    .putString(KEY_URL, entity.sourceUrl)
                    .putString(KEY_DOWNLOAD_KEY, entity.downloadKey)
                    .putString(KEY_FILE_NAME, fileNameFor(entity))
                    .build()
            val request =
                OneTimeWorkRequestBuilder<DownloadWorker>()
                    .setInputData(data)
                    .setConstraints(
                        Constraints
                            .Builder()
                            .setRequiredNetworkType(NetworkType.CONNECTED)
                            .build(),
                    ).setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_SECONDS, TimeUnit.SECONDS)
                    .addTag("xpro-download")
                    .build()
            WorkManager
                .getInstance(context.applicationContext)
                .enqueueUniqueWork(workName(entity.downloadKey), ExistingWorkPolicy.KEEP, request)
        }

        /** Cancela o download em andamento (o parcial fica pra retomar depois). */
        fun cancel(
            context: Context,
            downloadKey: String,
        ) {
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork(workName(downloadKey))
        }

        /**
         * Nome do arquivo com um pedaço da chave: baixar o mesmo filme duas
         * vezes não sobrescreve o arquivo do outro registro.
         */
        fun fileNameFor(entity: com.streamplayer.app.integrations.db.DownloadEntity): String {
            val suffix = (entity.downloadKey.hashCode() and Int.MAX_VALUE).toString()
            return sanitizeFileName(entity.name) + "-" + suffix + extensionOf(entity.sourceUrl)
        }

        private fun sanitizeFileName(name: String): String =
            name
                .replace(Regex("[^A-Za-z0-9À-ÿ _-]"), "_")
                .trim()
                .take(FILE_NAME_MAX_CHARS)
                .ifEmpty { "video" }

        private fun extensionOf(url: String): String {
            val ext =
                com.streamplayer.core.StreamClassifier
                    .extFromUrl(url)
            return if (ext.isEmpty()) ".mp4" else ".$ext"
        }
    }
}

/** Erro HTTP do servidor de download, com o código pra decidir retry. */
private class DownloadHttpException(
    val code: Int,
) : IOException("HTTP $code")

/** Notificações dos downloads: progresso com Cancelar e aviso de pronto/falha. */
internal object DownloadNotifications {
    private const val CHANNEL_ID: String = "xpro_downloads"
    private const val ID_BASE: Int = 73_000
    private const val ID_MODULO: Int = 90_000
    private const val PERCENT_MAX: Int = 100

    fun notificationId(downloadKey: String): Int = ID_BASE + ((downloadKey.hashCode() and Int.MAX_VALUE) % ID_MODULO)

    fun progressNotification(
        context: Context,
        downloadKey: String,
        name: String,
        doneBytes: Long,
        totalBytes: Long,
        workId: UUID?,
    ): Notification {
        ensureChannel(context)
        val builder =
            NotificationCompat
                .Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("⬇ Baixando: $name")
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(openAppIntent(context, notificationId(downloadKey)))
        if (totalBytes > 0) {
            val percent = (doneBytes * PERCENT_MAX / totalBytes).toInt().coerceIn(0, PERCENT_MAX)
            builder.setContentText("$percent%")
            builder.setProgress(PERCENT_MAX, percent, false)
        } else {
            builder.setContentText("Baixando…")
            builder.setProgress(0, 0, true)
        }
        if (workId != null) {
            val cancelIntent = WorkManager.getInstance(context.applicationContext).createCancelPendingIntent(workId)
            builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancelar", cancelIntent)
        }
        return builder.build()
    }

    fun progress(
        context: Context,
        downloadKey: String,
        name: String,
        doneBytes: Long,
        totalBytes: Long,
        workId: UUID?,
    ) {
        notify(context, notificationId(downloadKey), progressNotification(context, downloadKey, name, doneBytes, totalBytes, workId))
    }

    suspend fun finished(
        context: Context,
        downloadKey: String,
        db: AppDb,
        success: Boolean,
    ) {
        ensureChannel(context)
        val name = runCatching { db.downloads().getByKey(downloadKey)?.name }.getOrNull() ?: "Download"
        val notification =
            NotificationCompat
                .Builder(context, CHANNEL_ID)
                .setSmallIcon(
                    if (success) android.R.drawable.stat_sys_download_done else android.R.drawable.stat_notify_error,
                ).setContentTitle(if (success) "✅ Download pronto: $name" else "⚠️ Download falhou: $name")
                .setContentText(
                    if (success) "Toque pra assistir offline em Downloads" else "Toque pra tentar de novo em Downloads",
                ).setAutoCancel(true)
                .setContentIntent(openAppIntent(context, notificationId(downloadKey)))
                .build()
        notify(context, notificationId(downloadKey), notification)
    }

    fun cancel(
        context: Context,
        downloadKey: String,
    ) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        manager?.cancel(notificationId(downloadKey))
    }

    private fun notify(
        context: Context,
        id: Int,
        notification: Notification,
    ) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        runCatching { manager?.notify(id, notification) }
    }

    private fun openAppIntent(
        context: Context,
        requestCode: Int,
    ): PendingIntent? {
        val intent =
            context.packageManager
                .getLaunchIntentForPackage(context.packageName)
                ?.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                ?: return null
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Downloads", NotificationManager.IMPORTANCE_LOW),
        )
    }
}
