package com.streamplayer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Diagnóstico v2.2: relatório pendente, vigias e formato sem vazar credencial. */
class DiagnosticsTest {
    @Test
    fun `relatorio pendente so com cabecalho valido`() {
        assertTrue(Diagnostics.isPendingReport(Diagnostics.REPORT_HEADER + "\nTipo: crash"))
        assertFalse(Diagnostics.isPendingReport(null))
        assertFalse(Diagnostics.isPendingReport(""))
        assertFalse(Diagnostics.isPendingReport("texto qualquer"))
    }

    @Test
    fun `vigia da thread principal`() {
        assertFalse(Diagnostics.isUiStalled(lastHeartbeatMs = 10_000, nowMs = 14_000))
        assertTrue(Diagnostics.isUiStalled(lastHeartbeatMs = 10_000, nowMs = 16_000))
        // Sem heartbeat ainda (abertura) não é travamento.
        assertFalse(Diagnostics.isUiStalled(lastHeartbeatMs = 0, nowMs = 999_999))
    }

    @Test
    fun `reproducao congelada so tocando e sem buffering`() {
        assertTrue(Diagnostics.isPlaybackStalled(playWhenReady = true, buffering = false, msSincePositionAdvanced = 7_000))
        assertFalse(Diagnostics.isPlaybackStalled(playWhenReady = false, buffering = false, msSincePositionAdvanced = 60_000))
        assertFalse(Diagnostics.isPlaybackStalled(playWhenReady = true, buffering = true, msSincePositionAdvanced = 60_000))
        assertFalse(Diagnostics.isPlaybackStalled(playWhenReady = true, buffering = false, msSincePositionAdvanced = 2_000))
    }

    @Test
    fun `formato do stream nunca expoe a url`() {
        // URL Xtream carrega usuário/senha: o rótulo é SÓ o formato.
        assertEquals("MKV", Diagnostics.streamFormatLabel("http://servidor.exemplo/movie/usuario123/senha456/789.mkv"))
        assertEquals("HLS (m3u8)", Diagnostics.streamFormatLabel("http://servidor.exemplo/live/u/p/1.m3u8?token=abc"))
        assertEquals("MPEG-TS (ts)", Diagnostics.streamFormatLabel("http://servidor.exemplo/live/u/p/1.ts"))
        assertEquals("desconhecido", Diagnostics.streamFormatLabel(null))
        assertEquals("desconhecido", Diagnostics.streamFormatLabel("http://servidor.exemplo/sem-extensao"))
    }

    @Test
    fun `decoder classificado em linguagem clara`() {
        assertTrue(Diagnostics.decoderLabel("ffmpegAudio").startsWith("FFmpeg"))
        assertTrue(Diagnostics.decoderLabel("c2.qti.avc.decoder").startsWith("Hardware"))
        assertTrue(Diagnostics.decoderLabel("OMX.google.h264.decoder").startsWith("Hardware"))
        assertEquals("nenhum (não inicializou)", Diagnostics.decoderLabel(null))
    }

    @Test
    fun `v2_9 - recuperacao ao vivo - borda, recarga, hardware - software nunca primeiro`() {
        val live = Diagnostics.RecoveryContext(isLive = true, decoderError = false)
        // 1º: borda ao vivo no mesmo motor (nada de Software num 4K).
        assertEquals(Diagnostics.RecoveryAction.SEEK_TO_EDGE, Diagnostics.nextRecoveryAction(live))
        // 2º: recarregar na borda, até o teto.
        assertEquals(
            Diagnostics.RecoveryAction.RELOAD_ITEM,
            Diagnostics.nextRecoveryAction(live.copy(seekEdgeTried = true)),
        )
        assertEquals(
            Diagnostics.RecoveryAction.RELOAD_ITEM,
            Diagnostics.nextRecoveryAction(live.copy(seekEdgeTried = true, reloadAttempts = 1)),
        )
        // 3º: reconstruir Hardware com teto de trilha.
        assertEquals(
            Diagnostics.RecoveryAction.REBUILD_HARDWARE,
            Diagnostics.nextRecoveryAction(
                live.copy(seekEdgeTried = true, reloadAttempts = Diagnostics.MAX_RECOVERY_RELOADS),
            ),
        )
        // Sem erro de decoder, Software NUNCA entra ao vivo: desiste.
        assertEquals(
            Diagnostics.RecoveryAction.GIVE_UP,
            Diagnostics.nextRecoveryAction(
                live.copy(
                    seekEdgeTried = true,
                    reloadAttempts = Diagnostics.MAX_RECOVERY_RELOADS,
                    hardwareRebuildTried = true,
                ),
            ),
        )
        // Com erro de decoder ao vivo, Software é o ÚLTIMO estágio.
        assertEquals(
            Diagnostics.RecoveryAction.SOFTWARE_REBUILD,
            Diagnostics.nextRecoveryAction(
                live.copy(
                    decoderError = true,
                    seekEdgeTried = true,
                    reloadAttempts = Diagnostics.MAX_RECOVERY_RELOADS,
                    hardwareRebuildTried = true,
                ),
            ),
        )
    }

    @Test
    fun `v2_9 - recuperacao VOD - software so com erro de decoder`() {
        val vodDecoder = Diagnostics.RecoveryContext(isLive = false, decoderError = true)
        assertEquals(Diagnostics.RecoveryAction.SOFTWARE_REBUILD, Diagnostics.nextRecoveryAction(vodDecoder))
        assertEquals(
            Diagnostics.RecoveryAction.RELOAD_ITEM,
            Diagnostics.nextRecoveryAction(vodDecoder.copy(softwareTried = true)),
        )
        // Motor já em Software: pula pra recarga.
        assertEquals(
            Diagnostics.RecoveryAction.RELOAD_ITEM,
            Diagnostics.nextRecoveryAction(vodDecoder.copy(alreadySoftware = true)),
        )
        // Congelado sem erro de decoder: recarga → Hardware → desiste.
        val vodStall = Diagnostics.RecoveryContext(isLive = false, decoderError = false)
        assertEquals(Diagnostics.RecoveryAction.RELOAD_ITEM, Diagnostics.nextRecoveryAction(vodStall))
        assertEquals(
            Diagnostics.RecoveryAction.REBUILD_HARDWARE,
            Diagnostics.nextRecoveryAction(vodStall.copy(reloadAttempts = Diagnostics.MAX_RECOVERY_RELOADS)),
        )
        assertEquals(
            Diagnostics.RecoveryAction.GIVE_UP,
            Diagnostics.nextRecoveryAction(
                vodStall.copy(reloadAttempts = Diagnostics.MAX_RECOVERY_RELOADS, hardwareRebuildTried = true),
            ),
        )
    }

    @Test
    fun `v2_9 - evento do player traz o nome do conteudo sem url`() {
        val event =
            Diagnostics.formatPlayerEvent(
                event = "imagem/posição congelada",
                errorCodeName = null,
                causeChain = null,
                videoDecoder = "c2.qti.avc.decoder",
                audioDecoder = null,
                streamFormat = "HLS (m3u8)",
                positionMs = 40_000,
                durationMs = 50_000,
                contentTitle = "Telecine Premium 4K",
                contentKind = "live",
            )
        assertTrue(event.contains("Conteúdo: canal ao vivo: Telecine Premium 4K"))
        assertEquals("filme: Duna", Diagnostics.contentLabel("movie", "Duna"))
        assertEquals("episódio: Ep 3", Diagnostics.contentLabel("episode", "Ep 3"))
        // Título com URL embutida não vaza credencial; título longo corta.
        val leaked = Diagnostics.contentLabel("live", "Canal http://servidor/live/u/senha/1.m3u8")
        assertFalse(leaked!!.contains("senha"))
        assertTrue(Diagnostics.sanitizeContentTitle("x".repeat(300))!!.length <= 120)
        assertEquals(null, Diagnostics.contentLabel("live", "  "))
    }

    @Test
    fun `v2_3 - sem primeiro frame so acusa com trilha de video - radio nao`() {
        val base =
            Diagnostics.isNoFirstFrameStall(
                ready = true,
                playWhenReady = true,
                firstFrameRendered = false,
                hasVideoTrack = true,
                msSinceLoad = 7_000,
            )
        assertTrue(base)
        // Rádio (sem trilha de vídeo) nunca renderiza frame: não é defeito.
        assertFalse(
            Diagnostics.isNoFirstFrameStall(
                ready = true,
                playWhenReady = true,
                firstFrameRendered = false,
                hasVideoTrack = false,
                msSinceLoad = 60_000,
            ),
        )
        // Trilhas ainda desconhecidas: espera a prova, não acusa.
        assertFalse(
            Diagnostics.isNoFirstFrameStall(
                ready = true,
                playWhenReady = true,
                firstFrameRendered = false,
                hasVideoTrack = null,
                msSinceLoad = 60_000,
            ),
        )
        // Frame já renderizou ou ainda dentro do limite: sem acusação.
        assertFalse(
            Diagnostics.isNoFirstFrameStall(
                ready = true,
                playWhenReady = true,
                firstFrameRendered = true,
                hasVideoTrack = true,
                msSinceLoad = 60_000,
            ),
        )
        assertFalse(
            Diagnostics.isNoFirstFrameStall(
                ready = true,
                playWhenReady = true,
                firstFrameRendered = false,
                hasVideoTrack = true,
                msSinceLoad = 2_000,
            ),
        )
    }

    @Test
    fun `v2_3 - stats do player sem url`() {
        val stats =
            Diagnostics.formatPlayerStats(
                videoDecoder = "c2.qti.avc.decoder",
                audioDecoder = "ffmpegAudio",
                videoWidth = 1920,
                videoHeight = 1080,
                videoBitrateBps = 5_500_000,
                audioBitrateBps = 192_000,
                bufferedMs = 12_000,
                streamFormat = "HLS (m3u8)",
                playbackSpeed = 1.0f,
            )
        assertTrue(stats.contains("1920×1080"))
        assertTrue(stats.contains("5.5 Mbps"))
        assertTrue(stats.contains("192 kbps"))
        assertTrue(stats.contains("HLS (m3u8)"))
        assertFalse(stats.contains("http"))
    }

    @Test
    fun `relatorio montado com contexto`() {
        val report =
            Diagnostics.formatReport(
                kind = "Travamento",
                timestamp = "2026-12-10 10:00:00",
                appVersion = "1.1.2-kotlin (4)",
                device = "motorola moto edge 50 fusion · Android 15",
                screen = "Detalhe do filme",
                lastAction = "Assistir (filme)",
                detail = "Evento: posição parada",
            )
        assertTrue(Diagnostics.isPendingReport(report))
        assertTrue(report.contains("Tela: Detalhe do filme"))
        assertTrue(report.contains("Evento: posição parada"))
    }

    @Test
    fun `v2_8 - buffering longo tambem e congelamento`() {
        assertTrue(Diagnostics.isBufferingStalled(playWhenReady = true, buffering = true, msSincePositionAdvanced = 13_000))
        assertFalse(Diagnostics.isBufferingStalled(playWhenReady = true, buffering = true, msSincePositionAdvanced = 5_000))
        assertFalse(Diagnostics.isBufferingStalled(playWhenReady = false, buffering = true, msSincePositionAdvanced = 60_000))
        assertFalse(Diagnostics.isBufferingStalled(playWhenReady = true, buffering = false, msSincePositionAdvanced = 60_000))
    }

    @Test
    fun `v2_8 - trilha de uso registra tudo sem vazar url`() {
        val entry = Diagnostics.formatTraceEntry("2026-12-11 13:13:05", "Ao Vivo", "Seleção", "Assistir (live): Telecine")
        assertTrue(entry.contains("Seleção"))
        assertTrue(entry.contains("Ao Vivo"))
        assertTrue(entry.contains("Telecine"))
        val leaked = Diagnostics.formatTraceEntry("t", "Filmes", "Seleção", "http://servidor/movie/u/senha/1.mkv")
        assertFalse(leaked.contains("senha"))
        assertFalse(leaked.contains("http"))
    }

    @Test
    fun `payload de log sanitiza url e escapa json`() {
        val json = Diagnostics.logPayloadJson(
            "X Pro Android",
            "linha \"um\"\nstream http://servidor.exemplo/usuario/senha/filme.mp4 caiu",
        )
        assertTrue(json.startsWith("{\"app\":\"X Pro Android\",\"entries\":["))
        assertFalse(json.contains("servidor.exemplo"))
        assertFalse(json.contains("senha"))
        assertTrue(json.contains("[endereço do servidor]"))
    }
}
