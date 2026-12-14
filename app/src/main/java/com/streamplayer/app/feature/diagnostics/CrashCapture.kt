package com.streamplayer.app.feature.diagnostics

import android.content.Context
import android.os.Build
import com.streamplayer.core.Diagnostics
import java.io.File
import java.io.FileOutputStream
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * CAPTURA DE PROVA NO APARELHO (v2.2 — mudança de método).
 *
 * A v2.1 falhou no aparelho do Willian (abriu, imagem parada, travou, não
 * abre mais) e a blindagem não alcançou a causa — sem logcat acessível, não
 * havia prova nenhuma. Agora o app grava a prova ele mesmo:
 * - CRASH: handler global grava stack trace + contexto (tela, última ação,
 *   versão, aparelho) em arquivo interno ANTES de o processo morrer.
 * - ERRO DO PLAYER sem recuperação e TRAVAMENTO (vigia da thread principal):
 *   mesmo relatório.
 * - Eventos recuperados (ex.: fallback de decoder funcionou) vão pro registro
 *   de eventos e entram no próximo relatório.
 * Na abertura seguinte, relatório pendente tem PRIORIDADE: o app abre na tela
 * "Relatório de erro" (print pro chat) e só entra no app pelo botão de limpar.
 * Nunca entra em loop: mostrar o relatório não depende de banco, rede ou player.
 *
 * Segurança: nenhum relatório contém URL de stream (carrega usuário/senha) —
 * só formato, decoder, tela e ação.
 */
private const val REPORT_FILE: String = "relatorio-erro.txt"
private const val EVENTS_FILE: String = "eventos-diagnostico.txt"
private const val MAX_DETAIL_CHARS: Int = 16_000
private const val MAX_EVENTS_CHARS: Int = 24_000
private const val MAX_TRACE_ENTRIES: Int = 400
private const val RESUME_GRACE_MS: Long = 6_000

@Suppress("TooManyFunctions") // captura + trilha de uso num dono só
object CrashCapture {
    @Volatile
    var currentScreen: String = "Abertura"
        private set

    @Volatile
    var lastAction: String = "abrir o app"
        private set

    /** Estado do player em texto seguro (quem registra é o PlayerHolder). */
    @Volatile
    var playerStateProvider: (() -> String)? = null

    /**
     * Conteúdo tocando agora em texto seguro ("canal ao vivo: X" / "filme:
     * X", quem registra é o PlayerHolder) — v2.9: o evento de congelamento
     * chegava sem dizer QUAL canal travou.
     */
    @Volatile
    var contentProvider: (() -> String?)? = null

    private fun contentLabel(): String? = runCatching { contentProvider?.invoke() }.getOrNull()?.ifBlank { null }

    @Volatile private var appContext: Context? = null

    @Volatile private var installed: Boolean = false

    /**
     * App em primeiro plano? (v2.8) O vigia de travamento só acusa com o app
     * visível: em segundo plano/tela apagada o heartbeat para legitimamente
     * e a volta gerava "travamento na abertura" falso (log de 2026-12-11).
     */
    @Volatile
    var foreground: Boolean = true
        private set

    @Volatile private var resumedAtMs: Long = 0

    /**
     * [source] diz QUAL activity mudou (v2.9): a tela cheia é activity
     * própria com foreground próprio — antes só a MainActivity marcava, e
     * durante toda a tela cheia o app constava "segundo plano". Na trilha,
     * a sequência MainActivity → PlayerActivity distingue troca de tela de
     * segundo plano de verdade (Home/bloqueio).
     */
    fun setForeground(
        value: Boolean,
        source: String,
    ) {
        foreground = value
        if (value) {
            resumedAtMs = android.os.SystemClock.elapsedRealtime()
            trace("App", "voltou pra primeiro plano ($source)")
        } else {
            trace("App", "foi pra segundo plano ($source)")
        }
    }

    /** Carência pós-retorno: a main tem alguns segundos pra respirar. */
    fun inResumeGrace(nowMs: Long = android.os.SystemClock.elapsedRealtime()): Boolean = resumedAtMs > 0 && nowMs - resumedAtMs < RESUME_GRACE_MS

    // Trilha de uso (v2.8): TUDO que o usuário faz — aba, seleção, rolada,
    // toque, voltar, play/pause. Anel em memória (sem escrever disco a cada
    // rolada); entra no relatório e no log copiável do Diagnóstico.
    private val traceLock = Any()
    private val traceEntries = ArrayDeque<String>()

    fun trace(
        category: String,
        detail: String = "",
    ) {
        runCatching {
            val entry = Diagnostics.formatTraceEntry(timestampNow(), currentScreen, category, detail)
            synchronized(traceLock) {
                traceEntries.addLast(entry)
                while (traceEntries.size > MAX_TRACE_ENTRIES) traceEntries.removeFirst()
            }
            if (category != "Rolada") lastAction = if (detail.isBlank()) category else "$category: $detail"
        }
    }

    fun traceText(): String = synchronized(traceLock) { traceEntries.joinToString("\n") }

    /** Instala handler de crash + vigia. Chamar o mais cedo possível (XProApp). */
    fun install(context: Context) {
        if (installed) return
        installed = true
        appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                writeReport(
                    kind = "Fechamento inesperado (crash)",
                    detail = "Thread: ${thread.name}\n\n${stackTraceOf(error)}",
                )
            }
            // O processo morre do jeito normal — só gravamos a prova antes.
            if (previous != null) {
                previous.uncaughtException(thread, error)
            } else {
                android.os.Process.killProcess(android.os.Process.myPid())
            }
        }
        UiWatchdog.start {
            // Segundo plano / retorno recente não é travamento (v2.8).
            if (foreground && !inResumeGrace()) {
                val playerState = runCatching { playerStateProvider?.invoke() }.getOrNull()
                recordEvent(
                    kind = "Travamento (tela sem responder)",
                    detail =
                        buildString {
                            appendLine("A tela parou de responder por mais de ${Diagnostics.UI_STALL_THRESHOLD_MS / 1000}s.")
                            if (!playerState.isNullOrBlank()) appendLine(playerState)
                        }.trim(),
                    promoteToReport = true,
                )
            }
        }
    }

    /** Migalha de contexto: tela atual e última ação, pro relatório. */
    fun breadcrumb(
        screen: String,
        action: String? = null,
    ) {
        val changed = currentScreen != screen
        currentScreen = screen
        if (action != null) lastAction = action
        if (changed) trace("Aba/tela", screen)
    }

    fun action(action: String) {
        lastAction = action
    }

    /**
     * Evento do player/diagnóstico. [promoteToReport]=true grava o relatório
     * pendente (mostrado na próxima abertura); false só registra no histórico
     * de eventos (recuperação automática que funcionou).
     */
    fun recordEvent(
        kind: String,
        detail: String,
        promoteToReport: Boolean,
    ) {
        runCatching {
            appendEvent(kind, detail)
            if (promoteToReport) {
                writeReport(kind = kind, detail = detail)
            }
        }
    }

    /** Relatório pendente pra mostrar na abertura, ou null se não houver. */
    fun pendingReport(context: Context): String? =
        runCatching {
            val file = File(context.applicationContext.filesDir, REPORT_FILE)
            if (!file.exists()) return@runCatching null
            val text = file.readText()
            if (Diagnostics.isPendingReport(text)) text else null
        }.getOrNull()

    /** Limpa o relatório (botão "Limpar e entrar no app"). */
    fun clearReport(context: Context) {
        runCatching { File(context.applicationContext.filesDir, REPORT_FILE).delete() }
    }

    /** Histórico de eventos (tela de Diagnóstico das Configurações). */
    fun eventsText(context: Context): String =
        runCatching {
            val file = File(context.applicationContext.filesDir, EVENTS_FILE)
            val events = if (file.exists()) file.readText().takeLast(MAX_EVENTS_CHARS) else ""
            val trail = traceText()
            buildString {
                if (events.isNotBlank()) append(events.trim())
                if (trail.isNotBlank()) {
                    if (isNotEmpty()) appendLine().appendLine()
                    appendLine("---- Trilha de uso (aba, seleção, rolada, toque) ----")
                    append(trail)
                }
            }
        }.getOrDefault("")

    // ---------- Escrita do relatório ----------

    private fun writeReport(
        kind: String,
        detail: String,
    ) {
        val context = appContext ?: return
        val events = eventsText(context)
        val fullDetail =
            buildString {
                contentLabel()?.let {
                    appendLine("Conteúdo: $it")
                    appendLine()
                }
                append(detail.trim().take(MAX_DETAIL_CHARS))
                if (events.isNotBlank()) {
                    appendLine()
                    appendLine()
                    appendLine("---- Eventos recentes ----")
                    append(events.trim().takeLast(MAX_EVENTS_CHARS / 2))
                }
            }
        val report =
            Diagnostics.formatReport(
                kind = kind,
                timestamp = timestampNow(),
                appVersion = appVersion(context),
                device = deviceLabel(),
                screen = currentScreen,
                lastAction = lastAction,
                detail = fullDetail,
            )
        // Escrita síncrona com flush+sync: no crash, o processo morre logo
        // depois — o relatório tem que estar no disco antes.
        FileOutputStream(File(context.filesDir, REPORT_FILE)).use { out ->
            out.write(report.toByteArray(Charsets.UTF_8))
            out.flush()
            runCatching { out.fd.sync() }
        }
    }

    private fun appendEvent(
        kind: String,
        detail: String,
    ) {
        val context = appContext ?: return
        val file = File(context.filesDir, EVENTS_FILE)
        val content = contentLabel()?.let { " · conteúdo: $it" } ?: ""
        val entry = "[${timestampNow()}] $kind — tela: $currentScreen · ação: $lastAction$content\n${detail.trim()}\n\n"
        val previous = if (file.exists()) runCatching { file.readText() }.getOrDefault("") else ""
        val next = (previous + entry).takeLast(MAX_EVENTS_CHARS)
        FileOutputStream(file).use { out ->
            out.write(next.toByteArray(Charsets.UTF_8))
            out.flush()
        }
    }
}

private fun stackTraceOf(error: Throwable): String {
    val writer = StringWriter()
    error.printStackTrace(PrintWriter(writer))
    return writer.toString().trim().take(MAX_DETAIL_CHARS)
}

private fun timestampNow(): String = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())

private fun appVersion(context: Context): String =
    runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        "${info.versionName} (${info.longVersionCode})"
    }.getOrDefault("desconhecida")

private fun deviceLabel(): String = "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
