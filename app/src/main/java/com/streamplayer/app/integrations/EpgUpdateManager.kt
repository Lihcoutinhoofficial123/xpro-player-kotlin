package com.streamplayer.app.integrations

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.streamplayer.app.XProApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/**
 * MODOS DE ATUALIZAÇÃO DO GUIA (EPG) funcionando de verdade (v2.3), um por um
 * do [EpgUpdateMode] das Configurações:
 *
 * - [EpgUpdateMode.ON_OPEN]: ao abrir o app, baixa o guia (XMLTV) em segundo
 *   plano. Trava anti-repetição de [ON_OPEN_MIN_INTERVAL_MS]: reabrir o app
 *   toda hora não baixa o guia inteiro toda hora — respeita o
 *   `epgLastUpdateMs` gravado.
 * - [EpgUpdateMode.H6] / [EpgUpdateMode.H12] / [EpgUpdateMode.H24]: trabalho
 *   periódico do WorkManager no intervalo escolhido, com o primeiro disparo
 *   calculado a partir da última atualização (se já venceu, roda já; se
 *   falta, espera o que falta). Exige rede.
 * - [EpgUpdateMode.MANUAL]: nenhum trabalho automático — cancela o periódico
 *   e não baixa ao abrir. Só o botão "Atualizar guia agora" atualiza.
 *
 * O carimbo `epgLastUpdateMs` só é gravado quando o guia baixa DE VERDADE
 * (antes carimbava até em falha). O acerto de hora (`epgTimeShiftHours`)
 * continua aplicado na leitura do guia (CatalogViewModel), então horário
 * exibido, lembrete e gravação usam o mesmo relógio.
 *
 * Quem chama: [CatalogRefreshWorker.schedule] (abertura do app, via XProApp)
 * aplica o modo; o worker de catálogo reaplica a cada ciclo (troca de modo
 * nas Configurações entra em vigor sozinha, sem reabrir o app); telas podem
 * chamar [applyMode] ao trocar o modo e [refreshNow] no botão manual.
 */
object EpgUpdateManager {
    private const val PERIODIC_WORK_NAME: String = "epg-refresh"
    private const val NOW_WORK_NAME: String = "epg-refresh-now"
    private const val ON_OPEN_MIN_INTERVAL_MS: Long = 30 * 60 * 1000
    private const val MILLIS_PER_HOUR: Long = 60 * 60 * 1000
    private const val BACKOFF_MINUTES: Long = 30
    private const val DUE_TOLERANCE_MS: Long = 5 * 60 * 1000
    private const val HOURS_6: Long = 6
    private const val HOURS_12: Long = 12
    private const val HOURS_24: Long = 24

    /** Abertura do app: aplica o modo e, se for ON_OPEN e estiver vencido, atualiza. */
    fun onAppOpen(context: Context) {
        launchApply(context, fromAppOpen = true)
    }

    /** Reaplica o modo (ex.: logo depois de trocar nas Configurações). */
    fun applyMode(context: Context) {
        launchApply(context, fromAppOpen = false)
    }

    private fun launchApply(
        context: Context,
        fromAppOpen: Boolean,
    ) {
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching { applyModeNow(appContext, fromAppOpen) }
        }
    }

    /** Aplica o modo escolhido: agenda/cancela o periódico e dispara o ON_OPEN. */
    suspend fun applyModeNow(
        context: Context,
        fromAppOpen: Boolean = false,
    ) {
        val app = context.applicationContext as? XProApp ?: return
        val mode = runCatching { app.settings.epgUpdateMode.first() }.getOrDefault(EpgUpdateMode.ON_OPEN)
        val lastUpdateMs = runCatching { app.settings.epgLastUpdateMs.first() }.getOrDefault(0L)
        val work = WorkManager.getInstance(context.applicationContext)
        when (mode) {
            EpgUpdateMode.MANUAL -> work.cancelUniqueWork(PERIODIC_WORK_NAME)
            EpgUpdateMode.ON_OPEN -> {
                work.cancelUniqueWork(PERIODIC_WORK_NAME)
                val due = System.currentTimeMillis() - lastUpdateMs >= ON_OPEN_MIN_INTERVAL_MS
                if (fromAppOpen && due) enqueueRefreshNow(context)
            }
            EpgUpdateMode.H6, EpgUpdateMode.H12, EpgUpdateMode.H24 ->
                schedulePeriodic(context, mode, lastUpdateMs)
        }
    }

    /** "Atualizar guia agora": baixa já, em qualquer modo (é o manual de verdade). */
    fun refreshNow(context: Context) {
        enqueueRefreshNow(context)
    }

    private fun enqueueRefreshNow(context: Context) {
        val request =
            OneTimeWorkRequestBuilder<EpgRefreshWorker>()
                .setInputData(
                    Data
                        .Builder()
                        .putBoolean(EpgRefreshWorker.KEY_FORCE, true)
                        .build(),
                ).setConstraints(networkConstraints())
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()
        WorkManager
            .getInstance(context.applicationContext)
            .enqueueUniqueWork(NOW_WORK_NAME, ExistingWorkPolicy.KEEP, request)
    }

    private fun schedulePeriodic(
        context: Context,
        mode: EpgUpdateMode,
        lastUpdateMs: Long,
    ) {
        val intervalMs = intervalMs(mode)
        val intervalHours = intervalMs / MILLIS_PER_HOUR
        val initialDelayMs =
            if (lastUpdateMs <= 0L) {
                0L
            } else {
                (lastUpdateMs + intervalMs - System.currentTimeMillis()).coerceAtLeast(0)
            }
        val request =
            PeriodicWorkRequestBuilder<EpgRefreshWorker>(intervalHours, TimeUnit.HOURS)
                .setInitialDelay(initialDelayMs, TimeUnit.MILLISECONDS)
                .setConstraints(networkConstraints())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_MINUTES, TimeUnit.MINUTES)
                .build()
        WorkManager
            .getInstance(context.applicationContext)
            .enqueueUniquePeriodicWork(PERIODIC_WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    private fun networkConstraints(): Constraints =
        Constraints
            .Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

    /** Intervalo do modo em ms; 0 = sem atualização automática por intervalo. */
    internal fun intervalMs(mode: EpgUpdateMode): Long =
        when (mode) {
            EpgUpdateMode.H6 -> HOURS_6 * MILLIS_PER_HOUR
            EpgUpdateMode.H12 -> HOURS_12 * MILLIS_PER_HOUR
            EpgUpdateMode.H24 -> HOURS_24 * MILLIS_PER_HOUR
            EpgUpdateMode.ON_OPEN, EpgUpdateMode.MANUAL -> 0L
        }

    /** O guia já venceu pro intervalo do modo? (Com tolerância pro disparo adiantado.) */
    internal fun isDue(
        mode: EpgUpdateMode,
        lastUpdateMs: Long,
        nowMs: Long,
    ): Boolean {
        val interval = intervalMs(mode)
        return when {
            interval <= 0L -> false
            lastUpdateMs <= 0L -> true
            else -> nowMs - lastUpdateMs >= interval - DUE_TOLERANCE_MS
        }
    }
}

/**
 * Worker que baixa o guia completo (XMLTV) da conta ativa e carimba
 * `epgLastUpdateMs` só em caso de sucesso. No disparo periódico, confere o
 * modo de novo: se o usuário trocou pra MANUAL/ON_OPEN, não baixa e se
 * cancela; se ainda não venceu, espera o próximo ciclo.
 */
class EpgRefreshWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    @Suppress("ReturnCount") // cada saída é um estado do modo do guia
    override suspend fun doWork(): Result {
        val app = applicationContext as? XProApp ?: return Result.success()
        val force = inputData.getBoolean(KEY_FORCE, false)
        val mode = runCatching { app.settings.epgUpdateMode.first() }.getOrDefault(EpgUpdateMode.ON_OPEN)
        val lastUpdateMs = runCatching { app.settings.epgLastUpdateMs.first() }.getOrDefault(0L)
        if (!force && !EpgUpdateManager.isDue(mode, lastUpdateMs, System.currentTimeMillis())) {
            return Result.success()
        }
        val session = CatalogRefreshWorker.activeSession(applicationContext) ?: return Result.success()
        val guide = runCatching { app.catalog.fullGuide(session) }.getOrNull()
        if (guide == null) {
            return if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.failure()
        }
        runCatching { app.settings.setEpgLastUpdateMs(System.currentTimeMillis()) }
        return Result.success()
    }

    companion object {
        const val KEY_FORCE: String = "force"
        private const val MAX_ATTEMPTS: Int = 3
    }
}
