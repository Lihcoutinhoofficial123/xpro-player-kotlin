package com.streamplayer.app.integrations

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.streamplayer.app.integrations.db.AppDb
import com.streamplayer.app.integrations.db.RecordingEntity
import com.streamplayer.app.integrations.db.effectiveStartMs
import com.streamplayer.app.integrations.db.effectiveStopMs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Worker da gravação: acorda na hora da janela (programa ± margem), sobe pra
 * primeiro plano com notificação fixa e botão Parar, grava com o
 * [RecordingEngine] e fecha o arquivo `.ts` assistível.
 *
 * Sem retry do WorkManager: se a janela passar, repetir não recupera o
 * programa — a insistência acontece DENTRO do motor (reconexão, outro
 * formato) e o resultado final (pronta/falhou + motivo) fica na gravação.
 */
class RecordingWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    @Suppress("ReturnCount") // cada saída é um estado da gravação/lembrete
    override suspend fun doWork(): Result {
        val id = inputData.getLong(KEY_RECORDING_ID, -1)
        if (id <= 0) return Result.success()
        val db = AppDb.get(applicationContext)
        val recording = runCatching { db.recordings().getById(id) }.getOrNull() ?: return Result.success()
        if (recording.kind != RecordingManager.KIND_RECORDING) return Result.success()
        if (recording.status == RecordingManager.STATUS_DONE || recording.status == RecordingManager.STATUS_FAILED) {
            return Result.success()
        }
        val now = System.currentTimeMillis()
        if (recording.effectiveStopMs <= now) {
            markFailed(db, recording, "O horário passou sem gravar (aparelho desligado ou sem internet).")
            return Result.success()
        }
        // Agendado com folga (reconcile/ensure): espera a janela abrir sem
        // segurar notificação — o delay do WorkManager é o caminho normal.
        val waitMs = recording.effectiveStartMs - now
        if (waitMs > 0) {
            try {
                delay(waitMs)
            } catch (e: CancellationException) {
                return Result.success()
            }
        }
        recordNow(db, recording)
        return Result.success()
    }

    /** Grava a janela inteira e fecha o estado final da gravação. */
    private suspend fun recordNow(
        db: AppDb,
        scheduled: RecordingEntity,
    ) {
        val startedAtMs = System.currentTimeMillis()
        val target = RecordingManager.finalFile(applicationContext, scheduled)
        val partial = RecordingManager.partialFile(applicationContext, scheduled)
        var recording =
            scheduled.copy(
                status = RecordingManager.STATUS_RECORDING,
                localPath = target.absolutePath,
                errorMessage = null,
            )
        runCatching { db.recordings().upsert(recording) }
        promoteToForeground(recording, 0)

        var lastDbUpdateAtMs = 0L
        val onProgress: suspend (Long) -> Unit = { bytes ->
            val nowMs = System.currentTimeMillis()
            if (nowMs - lastDbUpdateAtMs >= DB_PROGRESS_INTERVAL_MS) {
                lastDbUpdateAtMs = nowMs
                recording = recording.copy(sizeBytes = bytes, durationMs = nowMs - startedAtMs)
                runCatching { db.recordings().upsert(recording) }
                RecordingNotifications.notifyOngoing(applicationContext, recording, id, bytes)
            }
        }

        val urls = RecordingManager.resolveSourceUrls(applicationContext, scheduled)
        var lastError: String? = null
        var result: RecordingEngine.Result? = null
        var stoppedByUser = false
        if (urls.isEmpty()) {
            lastError = "Não achei o endereço do canal pra gravar (conta removida?)."
        }
        for (url in urls) {
            if (System.currentTimeMillis() >= scheduled.effectiveStopMs) break
            try {
                result =
                    RecordingEngine().record(url, partial, scheduled.effectiveStopMs, onProgress)
                lastError = result.interruptedReason
                break
            } catch (e: CancellationException) {
                stoppedByUser = true
                break
            } catch (e: RecordingException) {
                lastError = e.message
                // Só tenta o outro formato se nada foi gravado; parcial válido
                // de um formato não se mistura com bytes do outro.
                if (partial.exists() && partial.length() > 0) break
            } catch (e: Exception) {
                lastError = RecordingEngine.friendlyError(e)
                if (partial.exists() && partial.length() > 0) break
            }
        }

        // Fechamento em NonCancellable: parar a gravação cancela a coroutine,
        // mas o arquivo e o estado final TÊM que ser gravados mesmo assim.
        withContext(NonCancellable) {
            finalizeRecording(db, recording, partial, target, startedAtMs, result, lastError, stoppedByUser)
        }
    }

    /** Fecha arquivo e estado: pronta (mesmo parcial válido), falha ou apagada no meio. */
    private suspend fun finalizeRecording(
        db: AppDb,
        recording: RecordingEntity,
        partial: File,
        target: File,
        startedAtMs: Long,
        result: RecordingEngine.Result?,
        lastError: String?,
        stoppedByUser: Boolean,
    ) {
        RecordingNotifications.cancelOngoing(applicationContext, recording.id)
        // Se o usuário apagou a gravação enquanto gravava, não ressuscita.
        val stillExists = runCatching { db.recordings().getById(recording.id) }.getOrNull()
        if (stillExists == null) {
            runCatching { partial.delete() }
            runCatching { target.delete() }
            return
        }
        val partialBytes = if (partial.exists()) partial.length() else 0L
        val durationMs = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0)
        if (partialBytes > 0) {
            if (target.exists()) target.delete()
            val renamed = runCatching { partial.renameTo(target) }.getOrDefault(false)
            val finalFile = if (renamed) target else partial
            val note =
                when {
                    stoppedByUser -> "Parada pelo usuário; o trecho gravado foi guardado."
                    result?.interruptedReason != null -> "Interrompida: ${result.interruptedReason} O trecho gravado foi guardado."
                    else -> null
                }
            val done =
                recording.copy(
                    status = RecordingManager.STATUS_DONE,
                    localPath = finalFile.absolutePath,
                    sizeBytes = finalFile.length(),
                    durationMs = durationMs,
                    errorMessage = note,
                )
            runCatching { db.recordings().upsert(done) }
            RecordingNotifications.finishedNotification(applicationContext, done, success = true)
        } else {
            runCatching { partial.delete() }
            val reason =
                when {
                    stoppedByUser -> "Parada pelo usuário antes de gravar vídeo."
                    !lastError.isNullOrBlank() -> lastError
                    else -> "Nada foi gravado."
                }
            val failed =
                recording.copy(
                    status = RecordingManager.STATUS_FAILED,
                    sizeBytes = 0,
                    durationMs = durationMs,
                    errorMessage = reason,
                )
            runCatching { db.recordings().upsert(failed) }
            if (!stoppedByUser) {
                RecordingNotifications.finishedNotification(applicationContext, failed, success = false)
            }
        }
    }

    private suspend fun markFailed(
        db: AppDb,
        recording: RecordingEntity,
        reason: String,
    ) {
        val failed = recording.copy(status = RecordingManager.STATUS_FAILED, errorMessage = reason)
        runCatching { db.recordings().upsert(failed) }
        RecordingNotifications.finishedNotification(applicationContext, failed, success = false)
    }

    /**
     * Sobe pra serviço em primeiro plano (gravação longa não pode morrer no
     * limite de ~10 min do worker comum). Se o sistema recusar (app em
     * segundo plano em Android novo), grava mesmo assim sem o serviço —
     * melhor tentar do que não gravar.
     */
    private suspend fun promoteToForeground(
        recording: RecordingEntity,
        bytesWritten: Long,
    ) {
        val notification = RecordingNotifications.recordingNotification(applicationContext, recording, id, bytesWritten)
        val info =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ForegroundInfo(
                    RecordingNotifications.ongoingId(recording.id),
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                )
            } else {
                ForegroundInfo(RecordingNotifications.ongoingId(recording.id), notification)
            }
        runCatching { setForeground(info) }
    }

    companion object {
        const val KEY_RECORDING_ID: String = "recording_id"
        private const val DB_PROGRESS_INTERVAL_MS: Long = 5_000
    }
}

/** Worker do lembrete do guia: notifica no começo do programa e se apaga. */
class ReminderWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    @Suppress("ReturnCount") // cada saída é um estado da gravação/lembrete
    override suspend fun doWork(): Result {
        val id = inputData.getLong(KEY_RECORDING_ID, -1)
        if (id <= 0) return Result.success()
        val db = AppDb.get(applicationContext)
        val recording = runCatching { db.recordings().getById(id) }.getOrNull() ?: return Result.success()
        if (recording.kind != RecordingManager.KIND_REMINDER) return Result.success()
        if (recording.stopMs > System.currentTimeMillis()) {
            RecordingNotifications.reminderNotification(applicationContext, recording)
        }
        runCatching { db.recordings().deleteById(id) }
        return Result.success()
    }

    companion object {
        const val KEY_RECORDING_ID: String = "recording_id"
    }
}
