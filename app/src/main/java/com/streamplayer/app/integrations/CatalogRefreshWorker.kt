package com.streamplayer.app.integrations

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.streamplayer.app.XProApp
import com.streamplayer.app.integrations.db.accountKeyOf
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

/**
 * WorkManager (pilha USADA de verdade): a cada 6h, com rede, atualiza em
 * segundo plano o cache do catálogo (canais/filmes/séries) da conta ativa —
 * o cliente abre o app e as listas já estão frescas, sem esperar baixar.
 *
 * O GUIA (EPG) tem o próprio ritmo ([EpgUpdateManager], conforme o modo das
 * Configurações) e não anda mais carona neste ciclo: modo MANUAL não baixa
 * guia sozinho, e H12/H24 não baixam a cada 6h. Este worker só reaplica o
 * modo a cada ciclo (troca nas Configurações entra em vigor sozinha) e
 * reconcilia as gravações agendadas (rede de segurança do agendamento).
 */
class CatalogRefreshWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    @Suppress("ReturnCount") // sem app/conta ativa, nada a atualizar
    override suspend fun doWork(): Result {
        val app = applicationContext as? XProApp ?: return Result.success()
        // Rede de segurança: gravação agendada sem trabalho ou presa em
        // "recording" se conserta sozinha, mesmo se ninguém abrir o app.
        runCatching { RecordingManager.reconcile(applicationContext) }
        runCatching { EpgUpdateManager.applyModeNow(applicationContext) }
        val session = activeSession(applicationContext) ?: return Result.success()
        val refreshed =
            runCatching {
                // As chamadas de lista já gravam o cache (CatalogRepository).
                app.catalog.liveStreams(session)
                app.catalog.vodStreams(session)
                app.catalog.seriesList(session)
            }.isSuccess
        return if (refreshed || runAttemptCount >= MAX_ATTEMPTS) Result.success() else Result.retry()
    }

    companion object {
        const val REFRESH_INTERVAL_HOURS: Long = 6
        private const val MAX_ATTEMPTS: Int = 3
        private const val BACKOFF_MINUTES: Long = 30
        private const val WORK_NAME: String = "catalog-refresh"

        /**
         * Chamado na abertura do app (XProApp): agenda o ciclo do catálogo e
         * aplica o modo de atualização do guia (inclusive o ON_OPEN).
         */
        fun schedule(context: Context) {
            val request =
                PeriodicWorkRequestBuilder<CatalogRefreshWorker>(REFRESH_INTERVAL_HOURS, TimeUnit.HOURS)
                    .setConstraints(
                        Constraints
                            .Builder()
                            .setRequiredNetworkType(NetworkType.CONNECTED)
                            .build(),
                    ).setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_MINUTES, TimeUnit.MINUTES)
                    .build()
            WorkManager
                .getInstance(context.applicationContext)
                .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
            EpgUpdateManager.onAppOpen(context)
        }

        /** Sessão da conta ativa salva, ou null se nenhuma conta está ativa. */
        @Suppress("ReturnCount") // sem app, sem conta ativa ou sem conta salva
        internal suspend fun activeSession(context: Context): Session? {
            val app = context.applicationContext as? XProApp ?: return null
            val activeKey = runCatching { app.settings.activeAccountKey.first() }.getOrNull() ?: return null
            val account =
                runCatching { app.db.accounts().all() }
                    .getOrDefault(emptyList())
                    .firstOrNull { accountKeyOf(it.host, it.user) == activeKey }
                    ?: return null
            return Session(account.host, account.user, account.pass)
        }
    }
}
