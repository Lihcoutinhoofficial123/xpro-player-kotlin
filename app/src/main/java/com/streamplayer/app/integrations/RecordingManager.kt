package com.streamplayer.app.integrations

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.streamplayer.app.XProApp
import com.streamplayer.app.integrations.db.AppDb
import com.streamplayer.app.integrations.db.RecordingEntity
import com.streamplayer.app.integrations.db.accountKeyOf
import com.streamplayer.app.integrations.db.effectiveStartMs
import com.streamplayer.app.integrations.db.effectiveStopMs
import kotlinx.coroutines.flow.first
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * API PÚBLICA DAS GRAVAÇÕES (v2.3) — é por aqui que qualquer tela grava.
 *
 * - [scheduleProgramme]: agenda a gravação de um programa do guia, já com a
 *   MARGEM das Configurações (começa antes, termina depois). O WorkManager
 *   acorda na hora certa mesmo com o app fechado.
 * - [startNow] / [startNowUrl]: grava um canal AGORA, pela duração escolhida
 *   (0 = até parar, com teto de segurança de 12h).
 * - [scheduleReminder]: só avisa no horário do programa (não grava).
 * - [stopRecording]: para uma gravação em andamento (o parcial vira arquivo
 *   assistível). [cancelScheduled] cancela agendamento/lembrete.
 *   [deleteRecording] apaga registro + arquivo.
 * - [reconcile]: conserta estados presos (app morto no meio, agendamento sem
 *   trabalho no WorkManager) — chamar ao abrir Guia/Gravações; o worker de
 *   atualização também chama sozinho.
 *
 * Todas devolvem o id da gravação, ou -1 se o pedido não faz sentido
 * (programa já terminou, janela inválida). Erro de servidor/rede NÃO lança:
 * vira estado "failed" com o motivo em pt-BR na própria gravação.
 *
 * FONTE/CONTA (Stalker/M3U/segunda lista): quem chama passa o [Channel] com
 * a conta de ORIGEM, o id ORIGINAL do canal e a URL já resolvida pelo
 * CatalogViewModel (`resolveLivePlayUrl`, com create_link quando precisa).
 * Ninguém monta URL Xtream na mão: na hora de gravar, o worker RE-resolve a
 * URL pela conta de origem (create_link fresco) e só usa a URL guardada
 * como reserva.
 */
object RecordingManager {
    const val STATUS_SCHEDULED: String = "scheduled"
    const val STATUS_RECORDING: String = "recording"
    const val STATUS_DONE: String = "done"
    const val STATUS_FAILED: String = "failed"
    const val STATUS_REMINDER: String = "reminder"
    const val KIND_RECORDING: String = "recording"
    const val KIND_REMINDER: String = "reminder"

    /**
     * Canal a gravar, já resolvido por quem chama: [accountKey] é a conta de
     * origem (LiveStreamDto.accountKey), [channelId] o id original nela
     * (LiveStreamDto.sourceId) e [sourceUrl] a URL de reprodução resolvida
     * (CatalogViewModel.resolveLivePlayUrl). Lembrete não precisa de URL.
     */
    data class Channel(
        val accountKey: String,
        val channelId: String,
        val channelName: String,
        val sourceUrl: String = "",
        val image: String? = null,
    )

    private const val MILLIS_PER_MINUTE: Long = 60_000
    private const val MAX_MANUAL_MINUTES: Int = 12 * 60
    private const val WORK_TAG: String = "xpro-recording"
    const val DEFAULT_DURATION_MIN: Int = 60

    /** Agenda a gravação de um programa do guia (horários do programa, sem margem). */
    @Suppress("ReturnCount") // validações com saída antecipada clara
    suspend fun scheduleProgramme(
        context: Context,
        channel: Channel,
        programmeTitle: String?,
        startMs: Long,
        stopMs: Long,
    ): Long {
        val now = System.currentTimeMillis()
        if (stopMs <= now || stopMs <= startMs || channel.channelId.isBlank()) return -1
        val db = db(context)
        val existing =
            db.recordings().all().firstOrNull {
                it.kind == KIND_RECORDING &&
                    it.accountKey == channel.accountKey &&
                    it.channelId == channel.channelId &&
                    it.startMs == startMs &&
                    it.stopMs == stopMs &&
                    (it.status == STATUS_SCHEDULED || it.status == STATUS_RECORDING)
            }
        if (existing != null) {
            enqueueRecordingWork(context, existing, expedited = false)
            return existing.id
        }
        val margin = marginMin(context)
        val entity =
            RecordingEntity(
                accountKey = channel.accountKey,
                channelId = channel.channelId,
                channelName = channel.channelName,
                programmeTitle = programmeTitle,
                startMs = startMs,
                stopMs = stopMs,
                sourceUrl = channel.sourceUrl,
                localPath = null,
                status = STATUS_SCHEDULED,
                kind = KIND_RECORDING,
                marginMin = margin,
                recordStartMs = startMs - margin * MILLIS_PER_MINUTE,
                recordStopMs = stopMs + margin * MILLIS_PER_MINUTE,
                image = channel.image,
            )
        val id = db.recordings().upsert(entity)
        enqueueRecordingWork(context, entity.copy(id = id), expedited = false)
        return id
    }

    /** Grava um canal AGORA, por [durationMin] minutos (0 = até parar). */
    suspend fun startNow(
        context: Context,
        channel: Channel,
        durationMin: Int = DEFAULT_DURATION_MIN,
        programmeTitle: String? = null,
    ): Long {
        if (channel.channelId.isBlank() && channel.sourceUrl.isBlank()) return -1
        return startNowInternal(
            context = context,
            accountKey = channel.accountKey,
            channelId = channel.channelId,
            channelName = channel.channelName,
            programmeTitle = programmeTitle,
            sourceUrl = channel.sourceUrl,
            durationMin = durationMin,
            image = channel.image,
        )
    }

    /** Grava AGORA qualquer URL de stream ao vivo (HLS .m3u8 ou MPEG-TS .ts). */
    suspend fun startNowUrl(
        context: Context,
        sourceUrl: String,
        title: String,
        durationMin: Int = DEFAULT_DURATION_MIN,
        channelName: String = title,
        accountKey: String = "",
        channelId: String = "",
    ): Long {
        if (sourceUrl.isBlank()) return -1
        return startNowInternal(
            context = context,
            accountKey = accountKey,
            channelId = channelId,
            channelName = channelName,
            programmeTitle = title,
            sourceUrl = sourceUrl,
            durationMin = durationMin,
            image = null,
        )
    }

    private suspend fun startNowInternal(
        context: Context,
        accountKey: String,
        channelId: String,
        channelName: String,
        programmeTitle: String?,
        sourceUrl: String,
        durationMin: Int,
        image: String?,
    ): Long {
        // Toque duplo não grava o mesmo canal duas vezes (plano de 1 tela
        // recusaria a segunda e as duas falhariam juntas).
        if (channelId.isNotBlank()) {
            val active =
                db(context).recordings().all().firstOrNull {
                    it.kind == KIND_RECORDING &&
                        it.accountKey == accountKey &&
                        it.channelId == channelId &&
                        (it.status == STATUS_SCHEDULED || it.status == STATUS_RECORDING) &&
                        it.effectiveStopMs > System.currentTimeMillis()
                }
            if (active != null) return active.id
        }
        val now = System.currentTimeMillis()
        val minutes = if (durationMin <= 0) MAX_MANUAL_MINUTES else minOf(durationMin, MAX_MANUAL_MINUTES)
        val entity =
            RecordingEntity(
                accountKey = accountKey,
                channelId = channelId,
                channelName = channelName,
                programmeTitle = programmeTitle,
                startMs = now,
                stopMs = now + minutes * MILLIS_PER_MINUTE,
                sourceUrl = sourceUrl,
                localPath = null,
                status = STATUS_SCHEDULED,
                kind = KIND_RECORDING,
                marginMin = 0,
                recordStartMs = now,
                recordStopMs = now + minutes * MILLIS_PER_MINUTE,
                image = image,
            )
        val id = db(context).recordings().upsert(entity)
        enqueueRecordingWork(context, entity.copy(id = id), expedited = true)
        return id
    }

    /** Lembrete do guia: notifica no começo do programa, sem gravar nada. */
    @Suppress("ReturnCount") // validações com saída antecipada clara
    suspend fun scheduleReminder(
        context: Context,
        channel: Channel,
        programmeTitle: String?,
        startMs: Long,
        stopMs: Long,
    ): Long {
        val now = System.currentTimeMillis()
        if (stopMs <= now || channel.channelId.isBlank()) return -1
        val db = db(context)
        val existing =
            db.recordings().all().firstOrNull {
                it.kind == KIND_REMINDER &&
                    it.accountKey == channel.accountKey &&
                    it.channelId == channel.channelId &&
                    it.startMs == startMs &&
                    it.status == STATUS_REMINDER
            }
        if (existing != null) {
            enqueueReminderWork(context, existing)
            return existing.id
        }
        val entity =
            RecordingEntity(
                accountKey = channel.accountKey,
                channelId = channel.channelId,
                channelName = channel.channelName,
                programmeTitle = programmeTitle,
                startMs = startMs,
                stopMs = stopMs,
                sourceUrl = "",
                localPath = null,
                status = STATUS_REMINDER,
                kind = KIND_REMINDER,
                image = channel.image,
            )
        val id = db.recordings().upsert(entity)
        enqueueReminderWork(context, entity.copy(id = id))
        return id
    }

    /** Para a gravação em andamento; o arquivo parcial é fechado e fica assistível. */
    fun stopRecording(
        context: Context,
        id: Long,
    ) {
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(recordingWorkName(id))
    }

    /** Cancela um agendamento ou lembrete que ainda não começou (apaga o registro). */
    suspend fun cancelScheduled(
        context: Context,
        id: Long,
    ) {
        val work = WorkManager.getInstance(context.applicationContext)
        work.cancelUniqueWork(recordingWorkName(id))
        work.cancelUniqueWork(reminderWorkName(id))
        val db = db(context)
        db.recordings().getById(id)?.let { deleteFiles(context, it) }
        db.recordings().deleteById(id)
    }

    /** Apaga a gravação de vez: cancela o trabalho, apaga arquivo e registro. */
    suspend fun deleteRecording(
        context: Context,
        id: Long,
    ) {
        cancelScheduled(context, id)
    }

    /** Tenta de novo uma gravação que falhou, se a janela ainda não passou. */
    @Suppress("ReturnCount") // validações com saída antecipada clara
    suspend fun retryRecording(
        context: Context,
        id: Long,
    ): Boolean {
        val db = db(context)
        val recording = db.recordings().getById(id) ?: return false
        if (recording.kind != KIND_RECORDING || recording.effectiveStopMs <= System.currentTimeMillis()) {
            return false
        }
        deleteFiles(context, recording)
        val reset =
            recording.copy(
                status = STATUS_SCHEDULED,
                localPath = null,
                sizeBytes = 0,
                durationMs = 0,
                errorMessage = null,
            )
        db.recordings().upsert(reset)
        enqueueRecordingWork(context, reset, expedited = recording.effectiveStartMs <= System.currentTimeMillis())
        return true
    }

    /**
     * Conserta o que ficou preso e garante trabalho no WorkManager pra tudo
     * que está agendado: gravação "recording" sem trabalho vivo vira pronta
     * (parcial válido) ou falha; agendamento vencido sem gravar vira falha
     * com motivo; lembrete vencido some; gravação pronta sem arquivo vira
     * falha. Seguro chamar toda vez que Guia/Gravações abrem.
     */
    suspend fun reconcile(context: Context) {
        val db = db(context)
        val now = System.currentTimeMillis()
        for (recording in db.recordings().all()) {
            when {
                recording.kind == KIND_REMINDER -> {
                    if (recording.stopMs <= now) {
                        db.recordings().deleteById(recording.id)
                    } else {
                        enqueueReminderWork(context, recording)
                    }
                }
                recording.status == STATUS_RECORDING && !hasActiveWork(context, recordingWorkName(recording.id)) ->
                    finalizeStuckRecording(context, recording, now)
                recording.status == STATUS_SCHEDULED && recording.effectiveStopMs <= now -> {
                    WorkManager.getInstance(context.applicationContext).cancelUniqueWork(recordingWorkName(recording.id))
                    db.recordings().upsert(
                        recording.copy(
                            status = STATUS_FAILED,
                            errorMessage = "O horário passou sem gravar (aparelho desligado ou sem internet).",
                        ),
                    )
                }
                recording.status == STATUS_SCHEDULED ->
                    enqueueRecordingWork(context, recording, expedited = false)
                recording.status == STATUS_DONE && !finalFile(context, recording).exists() ->
                    db.recordings().upsert(
                        recording.copy(
                            status = STATUS_FAILED,
                            errorMessage = "O arquivo da gravação não está mais no aparelho.",
                        ),
                    )
            }
        }
    }

    /** Gravação que ficou "recording" sem trabalho vivo: fecha o parcial ou marca falha. */
    private suspend fun finalizeStuckRecording(
        context: Context,
        recording: RecordingEntity,
        now: Long,
    ) {
        val db = db(context)
        val partial = partialFile(context, recording)
        val target = finalFile(context, recording)
        val source =
            when {
                target.exists() && target.length() > 0 -> target
                partial.exists() && partial.length() > 0 -> partial
                else -> null
            }
        if (source == null) {
            db.recordings().upsert(
                recording.copy(
                    status = STATUS_FAILED,
                    errorMessage = "A gravação foi interrompida antes de gravar vídeo.",
                ),
            )
            return
        }
        if (source == partial) {
            if (target.exists()) target.delete()
            partial.renameTo(target)
        }
        val recordedUntil = minOf(now, recording.effectiveStopMs)
        db.recordings().upsert(
            recording.copy(
                status = STATUS_DONE,
                localPath = target.absolutePath,
                sizeBytes = target.length(),
                durationMs = (recordedUntil - recording.effectiveStartMs).coerceAtLeast(0),
                errorMessage = "Gravação interrompida (o app foi fechado); o trecho gravado foi guardado.",
            ),
        )
    }

    /** Pasta das gravações (armazenamento do app, sem pedir permissão). */
    fun recordingsDir(context: Context): File {
        val base = context.applicationContext.getExternalFilesDir("recordings") ?: File(context.applicationContext.filesDir, "recordings")
        if (!base.exists()) base.mkdirs()
        return base
    }

    /** Arquivo final (.ts) da gravação, pelo caminho guardado ou pelo id. */
    fun finalFile(
        context: Context,
        recording: RecordingEntity,
    ): File =
        recording.localPath?.takeIf { it.isNotBlank() }?.let { File(it) }
            ?: File(recordingsDir(context), "gravacao-${recording.id}.ts")

    /** Arquivo em gravação (.ts.part); vira o final ao terminar/parar. */
    fun partialFile(
        context: Context,
        recording: RecordingEntity,
    ): File = File(recordingsDir(context), "gravacao-${recording.id}.ts.part")

    internal fun recordingWorkName(id: Long): String = "xpro-recording-$id"

    internal fun reminderWorkName(id: Long): String = "xpro-reminder-$id"

    internal fun enqueueRecordingWork(
        context: Context,
        recording: RecordingEntity,
        expedited: Boolean,
    ) {
        val delayMs = (recording.effectiveStartMs - System.currentTimeMillis()).coerceAtLeast(0)
        val builder =
            OneTimeWorkRequestBuilder<RecordingWorker>()
                .setInputData(
                    Data
                        .Builder()
                        .putLong(RecordingWorker.KEY_RECORDING_ID, recording.id)
                        .build(),
                ).setConstraints(
                    Constraints
                        .Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build(),
                ).addTag(WORK_TAG)
        if (expedited && delayMs == 0L) {
            builder.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        } else if (delayMs > 0) {
            builder.setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
        }
        WorkManager
            .getInstance(context.applicationContext)
            .enqueueUniqueWork(recordingWorkName(recording.id), ExistingWorkPolicy.KEEP, builder.build())
    }

    internal fun enqueueReminderWork(
        context: Context,
        recording: RecordingEntity,
    ) {
        val delayMs = (recording.startMs - System.currentTimeMillis()).coerceAtLeast(0)
        val request =
            OneTimeWorkRequestBuilder<ReminderWorker>()
                .setInputData(
                    Data
                        .Builder()
                        .putLong(ReminderWorker.KEY_RECORDING_ID, recording.id)
                        .build(),
                ).setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                .addTag(WORK_TAG)
                .build()
        WorkManager
            .getInstance(context.applicationContext)
            .enqueueUniqueWork(reminderWorkName(recording.id), ExistingWorkPolicy.KEEP, request)
    }

    /**
     * URLs pra tentar, na ordem, SEM montar URL Xtream na mão:
     * 1. URL re-resolvida NA HORA pela conta de origem, via repositório do
     *    catálogo (Xtream monta, M3U devolve a do registro, Stalker faz
     *    create_link fresco — link resolvido dias antes pode ter vencido);
     * 2. o outro formato ao vivo (HLS ↔ MPEG-TS), quando a fonte é Xtream;
     * 3. a URL resolvida guardada no agendamento, como reserva.
     */
    internal suspend fun resolveSourceUrls(
        context: Context,
        recording: RecordingEntity,
    ): List<String> {
        val urls = mutableListOf<String>()
        val account =
            if (recording.accountKey.isNotBlank() && recording.channelId.isNotBlank()) {
                runCatching { db(context).accounts().all() }
                    .getOrDefault(emptyList())
                    .firstOrNull { accountKeyOf(it.host, it.user) == recording.accountKey }
            } else {
                null
            }
        val app = context.applicationContext as? XProApp
        if (account != null && app != null) {
            val session = Session(account.host, account.user, account.pass)
            val primary = liveExtension(context)
            val alternate = if (primary == "m3u8") "ts" else "m3u8"
            val resolved =
                runCatching { app.catalog.resolvePlayUrl(session, "live", recording.channelId, primary) }
                    .getOrNull()
            if (!resolved.isNullOrBlank()) urls += resolved
            val alternateUrl =
                runCatching { app.catalog.directPlayUrl(session, "live", recording.channelId, alternate) }
                    .getOrNull()
            if (!alternateUrl.isNullOrBlank() && alternateUrl !in urls) urls += alternateUrl
        }
        if (recording.sourceUrl.isNotBlank() && recording.sourceUrl !in urls) {
            urls += recording.sourceUrl
            if (recording.sourceUrl.contains("/live/")) {
                alternateExtensionUrl(recording.sourceUrl)?.let { if (it !in urls) urls += it }
            }
        }
        return urls
    }

    private fun alternateExtensionUrl(url: String): String? {
        val path = url.substringBefore('?')
        val query = url.substringAfter('?', "")
        val swapped =
            when {
                path.endsWith(".m3u8", ignoreCase = true) -> path.dropLast(".m3u8".length) + ".ts"
                path.endsWith(".ts", ignoreCase = true) -> path.dropLast(".ts".length) + ".m3u8"
                else -> return null
            }
        return if (query.isEmpty()) swapped else "$swapped?$query"
    }

    private suspend fun hasActiveWork(
        context: Context,
        uniqueName: String,
    ): Boolean =
        runCatching {
            WorkManager
                .getInstance(context.applicationContext)
                .getWorkInfosForUniqueWorkFlow(uniqueName)
                .first()
                .any {
                    it.state == WorkInfo.State.ENQUEUED ||
                        it.state == WorkInfo.State.RUNNING ||
                        it.state == WorkInfo.State.BLOCKED
                }
        }.getOrDefault(false)

    private fun deleteFiles(
        context: Context,
        recording: RecordingEntity,
    ) {
        runCatching { finalFile(context, recording).delete() }
        runCatching { partialFile(context, recording).delete() }
        recording.localPath?.let { runCatching { File(it).delete() } }
    }

    private fun db(context: Context): AppDb = AppDb.get(context.applicationContext)

    private fun settings(context: Context): SettingsStore? = (context.applicationContext as? XProApp)?.settings

    private suspend fun marginMin(context: Context): Int = settings(context)?.let { runCatching { it.recordingMarginMin.first() }.getOrNull() } ?: 0

    private suspend fun liveExtension(context: Context): String =
        settings(context)?.let { runCatching { it.liveFormat.first().extension }.getOrNull() } ?: "m3u8"
}

/** Notificações das gravações e lembretes (canais próprios, em pt-BR). */
internal object RecordingNotifications {
    private const val CHANNEL_RECORDING: String = "xpro_gravacoes"
    private const val CHANNEL_ALERTS: String = "xpro_lembretes"
    private const val ONGOING_ID_BASE: Int = 71_000
    private const val ALERT_ID_BASE: Int = 72_000
    private const val ID_MODULO: Int = 90_000
    private const val BYTES_PER_MB: Double = 1024.0 * 1024.0

    fun ongoingId(recordingId: Long): Int = ONGOING_ID_BASE + (recordingId % ID_MODULO).toInt()

    private fun alertId(recordingId: Long): Int = ALERT_ID_BASE + (recordingId % ID_MODULO).toInt()

    /** Notificação fixa da gravação em andamento, com botão Parar de verdade. */
    fun recordingNotification(
        context: Context,
        recording: RecordingEntity,
        workId: UUID?,
        bytesWritten: Long,
    ): Notification {
        ensureChannels(context)
        val title = recording.programmeTitle?.takeIf { it.isNotBlank() } ?: recording.channelName
        val sizeMb = bytesWritten / BYTES_PER_MB
        val text =
            if (bytesWritten > 0) {
                "${recording.channelName} • ${"%.0f".format(sizeMb)} MB gravados"
            } else {
                "${recording.channelName} • começando…"
            }
        val builder =
            NotificationCompat
                .Builder(context, CHANNEL_RECORDING)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("⏺ Gravando: $title")
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(openAppIntent(context, ongoingId(recording.id)))
        if (workId != null) {
            val stopIntent = WorkManager.getInstance(context.applicationContext).createCancelPendingIntent(workId)
            builder.addAction(android.R.drawable.ic_media_pause, "Parar", stopIntent)
        }
        return builder.build()
    }

    /** Avisa que a gravação terminou (ou falhou), com o motivo quando houver. */
    fun finishedNotification(
        context: Context,
        recording: RecordingEntity,
        success: Boolean,
    ) {
        ensureChannels(context)
        val title = recording.programmeTitle?.takeIf { it.isNotBlank() } ?: recording.channelName
        val notification =
            NotificationCompat
                .Builder(context, CHANNEL_ALERTS)
                .setSmallIcon(
                    if (success) android.R.drawable.stat_sys_download_done else android.R.drawable.stat_notify_error,
                ).setContentTitle(if (success) "✅ Gravação pronta: $title" else "⚠️ Gravação falhou: $title")
                .setContentText(
                    if (success) {
                        "${recording.channelName} • toque pra assistir em Gravações"
                    } else {
                        recording.errorMessage ?: recording.channelName
                    },
                ).setAutoCancel(true)
                .setContentIntent(openAppIntent(context, alertId(recording.id)))
                .build()
        notify(context, alertId(recording.id), notification)
    }

    /** Lembrete do guia: o programa está começando. */
    fun reminderNotification(
        context: Context,
        recording: RecordingEntity,
    ) {
        ensureChannels(context)
        val title = recording.programmeTitle?.takeIf { it.isNotBlank() } ?: recording.channelName
        val notification =
            NotificationCompat
                .Builder(context, CHANNEL_ALERTS)
                .setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle("🔔 Começando agora: $title")
                .setContentText(recording.channelName)
                .setAutoCancel(true)
                .setContentIntent(openAppIntent(context, alertId(recording.id)))
                .build()
        notify(context, alertId(recording.id), notification)
    }

    fun notifyOngoing(
        context: Context,
        recording: RecordingEntity,
        workId: UUID?,
        bytesWritten: Long,
    ) {
        notify(context, ongoingId(recording.id), recordingNotification(context, recording, workId, bytesWritten))
    }

    fun cancelOngoing(
        context: Context,
        recordingId: Long,
    ) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        manager?.cancel(ongoingId(recordingId))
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

    private fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_RECORDING, "Gravações em andamento", NotificationManager.IMPORTANCE_LOW),
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ALERTS, "Lembretes e gravações prontas", NotificationManager.IMPORTANCE_DEFAULT),
        )
    }
}
