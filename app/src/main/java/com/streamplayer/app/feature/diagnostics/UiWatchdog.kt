package com.streamplayer.app.feature.diagnostics

import android.os.Handler
import android.os.Looper
import com.streamplayer.core.Diagnostics

/**
 * Vigia de travamento da thread principal (v2.2): heartbeat postado na main
 * a cada segundo; uma thread vigia confere se o heartbeat envelheceu além do
 * limite (tela sem responder — Home, abertura ou reprodução). Ao detectar,
 * avisa UMA vez por episódio de travamento pra gravar o relatório.
 */
internal object UiWatchdog {
    private const val HEARTBEAT_MS: Long = 1_000
    private const val WATCHDOG_TICK_MS: Long = 1_000

    @Volatile private var lastHeartbeatMs: Long = 0

    @Volatile private var stallReportedForHeartbeat: Long = 0

    @Volatile private var started: Boolean = false

    fun start(onStalled: () -> Unit) {
        if (started) return
        started = true
        val mainHandler = Handler(Looper.getMainLooper())
        lastHeartbeatMs = android.os.SystemClock.elapsedRealtime()
        val beat =
            object : Runnable {
                override fun run() {
                    lastHeartbeatMs = android.os.SystemClock.elapsedRealtime()
                    mainHandler.postDelayed(this, HEARTBEAT_MS)
                }
            }
        mainHandler.postDelayed(beat, HEARTBEAT_MS)
        val thread =
            Thread(
                {
                    while (true) {
                        try {
                            Thread.sleep(WATCHDOG_TICK_MS)
                        } catch (_: InterruptedException) {
                            return@Thread
                        }
                        val heartbeat = lastHeartbeatMs
                        val now = android.os.SystemClock.elapsedRealtime()
                        if (Diagnostics.isUiStalled(heartbeat, now) && stallReportedForHeartbeat != heartbeat) {
                            stallReportedForHeartbeat = heartbeat
                            runCatching { onStalled() }
                        }
                    }
                },
                "xpro-watchdog",
            )
        thread.isDaemon = true
        thread.start()
    }
}
