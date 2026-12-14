package com.streamplayer.app.integrations

import com.streamplayer.app.integrations.db.AppDb
import com.streamplayer.app.integrations.db.FavoriteEntity
import com.streamplayer.app.integrations.db.ResumeEntity
import com.streamplayer.core.ActivationCode
import com.streamplayer.core.SyncFavorite
import com.streamplayer.core.SyncPolicy
import com.streamplayer.core.SyncResume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.SecureRandom

/**
 * Sincronização entre aparelhos (v2.3) — lado do app PRONTO.
 *
 * Mesmo padrão REST da ativação por QR, caminho irmão: /sync/<código> no
 * Firebase RTDB. O código é o mesmo nos aparelhos do cliente (gerado uma
 * vez, digitado nos outros). Sincroniza favoritos, continuar assistindo e
 * configurações essenciais (tema/cor/player/legendas/EPG/ordem de canais/
 * ocultos — NUNCA contas/senhas nem o hash do PIN parental).
 *
 * Resolução de conflito simples (SyncPolicy): por item, o mais recente
 * vence; configurações, o conjunto mais recente vence.
 *
 * DEPENDÊNCIA: a regra /sync ainda NÃO está liberada no console do
 * Firebase (o Willian libera). Enquanto isso o servidor responde
 * 401/403 e o app falha GRACIOSAMENTE: sem crash, mensagem clara em
 * pt-BR, e tudo o mais funciona. Quando liberar, sincroniza sozinho.
 * A ativação por QR (/activations) NÃO é tocada.
 */
class SyncManager(
    private val db: AppDb,
    private val settings: SettingsStore,
    private val client: OkHttpClient = FirebaseActivation.defaultClient(),
) {
    @Serializable
    data class SyncPayload(
        val version: Int = 1,
        val updatedAtMs: Long = 0,
        val favorites: List<SyncFavoriteDto> = emptyList(),
        val resume: List<SyncResumeDto> = emptyList(),
        val settings: SettingsSnapshot? = null,
    )

    @Serializable
    data class SyncFavoriteDto(
        val accountKey: String,
        val kind: String,
        val itemId: String,
        val name: String,
        val image: String? = null,
        val category: String? = null,
        val addedAtMs: Long = 0,
    )

    @Serializable
    data class SyncResumeDto(
        val accountKey: String,
        val kind: String,
        val itemId: String,
        val seriesId: String? = null,
        val name: String,
        val image: String? = null,
        val positionMs: Long = 0,
        val durationMs: Long = 0,
        val updatedAtMs: Long = 0,
    )

    /** Resultado de uma sincronização, pronto pra tela mostrar. */
    data class SyncReport(
        val ok: Boolean,
        val message: String,
        val favorites: Int = 0,
        val resume: Int = 0,
        val settingsApplied: Boolean = false,
    )

    private val json = Json { ignoreUnknownKeys = true }

    private fun nodeUrl(code: String): String = "${FirebaseActivation.DB_URL}/sync/$code.json"

    /**
     * Sincroniza agora (baixar -> mesclar -> aplicar -> enviar o mesclado).
     * Nunca lança: qualquer falha vira [SyncReport] com mensagem limpa.
     */
    suspend fun syncNow(code: String): SyncReport {
        val cleanCode = normalizeCode(code)
        if (cleanCode.isEmpty()) {
            return SyncReport(false, "Informe o código de sincronização (o mesmo nos seus aparelhos).")
        }
        return runCatching { doSync(cleanCode) }
            .getOrElse { SyncReport(false, "Não foi possível sincronizar agora. Tente de novo em instantes.") }
    }

    private suspend fun doSync(code: String): SyncReport {
        // 1) Baixa o que está no servidor.
        val remoteResult = fetchRemote(code)
        val remote = remoteResult.payload
        if (remoteResult.denied) {
            return SyncReport(
                false,
                "A sincronização ainda não foi liberada no servidor. " +
                    "Seus favoritos e configurações continuam salvos neste aparelho.",
            )
        }
        if (remoteResult.networkError) {
            return SyncReport(false, "Sem conexão com o servidor de sincronização. Confira a internet e tente de novo.")
        }

        // 2) Mescla com o local (mais recente vence por item).
        val localFavorites = localFavorites()
        val localResume = localResume()
        val mergedFavorites =
            SyncPolicy.mergeFavorites(
                localFavorites,
                remote?.favorites.orEmpty().map {
                    SyncFavorite(it.accountKey, it.kind, it.itemId, it.name, it.image, it.category, it.addedAtMs)
                },
            )
        val mergedResume =
            SyncPolicy.mergeResume(
                localResume,
                remote?.resume.orEmpty().map {
                    SyncResume(
                        it.accountKey,
                        it.kind,
                        it.itemId,
                        it.seriesId,
                        it.name,
                        it.image,
                        it.positionMs,
                        it.durationMs,
                        it.updatedAtMs,
                    )
                },
            )

        // 3) Aplica o mesclado neste aparelho.
        applyFavorites(mergedFavorites)
        applyResume(mergedResume)
        var settingsApplied = false
        val localSnapshot = settings.snapshot()
        val remoteSettings = remote?.settings
        if (remoteSettings != null &&
            SyncPolicy.remoteSettingsWin(localSnapshot.settingsUpdatedAtMs, remoteSettings.settingsUpdatedAtMs)
        ) {
            // Essenciais apenas: sem contas, sem PIN, sem código de sync.
            settings.applySnapshot(essentialOnly(remoteSettings), includeParental = false)
            settingsApplied = true
        }

        // 4) Envia o mesclado (o outro aparelho recebe tudo na próxima sync).
        val outgoing =
            SyncPayload(
                updatedAtMs = System.currentTimeMillis(),
                favorites =
                    mergedFavorites.map {
                        SyncFavoriteDto(it.accountKey, it.kind, it.itemId, it.name, it.image, it.category, it.addedAtMs)
                    },
                resume =
                    mergedResume.map {
                        SyncResumeDto(
                            it.accountKey,
                            it.kind,
                            it.itemId,
                            it.seriesId,
                            it.name,
                            it.image,
                            it.positionMs,
                            it.durationMs,
                            it.updatedAtMs,
                        )
                    },
                settings = essentialOnly(settings.snapshot()),
            )
        val pushed = pushRemote(code, outgoing)
        return if (pushed) {
            SyncReport(
                ok = true,
                message = "Sincronizado: ${mergedFavorites.size} favorito(s) e ${mergedResume.size} item(ns) pra continuar.",
                favorites = mergedFavorites.size,
                resume = mergedResume.size,
                settingsApplied = settingsApplied,
            )
        } else {
            SyncReport(
                false,
                "Baixei os dados, mas não consegui enviar os seus. Tente de novo em instantes.",
                favorites = mergedFavorites.size,
                resume = mergedResume.size,
                settingsApplied = settingsApplied,
            )
        }
    }

    /**
     * Configurações essenciais pro sync: fora contas/senhas (não estão na
     * fotografia), PIN parental, chave esportiva, conta ativa, vencimento
     * e o próprio código/estado do sync.
     */
    private fun essentialOnly(snapshot: SettingsSnapshot): SettingsSnapshot =
        snapshot.copy(
            activeAccount = null,
            parentalEnabled = null,
            parentalHash = null,
            parentalSalt = null,
            sportsApiKey = null,
            accountExpDateEpochSeconds = null,
            secondAccountKey = null,
            secondListEnabled = null,
            recentServers = null,
            navHistory = null,
            syncEnabled = null,
            syncCode = null,
            epgLastUpdateMs = null,
            lastLiveChannelId = null,
        )

    private suspend fun localFavorites(): List<SyncFavorite> {
        val out = mutableListOf<SyncFavorite>()
        for (acc in db.accounts().all()) {
            val key = "${acc.host}|${acc.user}"
            db.favorites().observeFor(key).first().forEach {
                out.add(SyncFavorite(it.accountKey, it.kind, it.itemId, it.name, it.image, it.category, it.addedAtMs))
            }
        }
        return out
    }

    private suspend fun localResume(): List<SyncResume> {
        val out = mutableListOf<SyncResume>()
        for (acc in db.accounts().all()) {
            val key = "${acc.host}|${acc.user}"
            db.resume().observeFor(key).first().forEach {
                out.add(
                    SyncResume(
                        it.accountKey,
                        it.kind,
                        it.itemId,
                        it.seriesId,
                        it.name,
                        it.image,
                        it.positionMs,
                        it.durationMs,
                        it.updatedAtMs,
                    ),
                )
            }
        }
        return out
    }

    private suspend fun applyFavorites(favorites: List<SyncFavorite>) {
        for (fav in favorites) {
            runCatching {
                db.favorites().add(
                    FavoriteEntity(fav.accountKey, fav.kind, fav.itemId, fav.name, fav.image, fav.category, fav.addedAtMs),
                )
            }
        }
    }

    private suspend fun applyResume(resume: List<SyncResume>) {
        for (item in resume) {
            runCatching {
                db.resume().upsert(
                    ResumeEntity(
                        item.accountKey,
                        item.kind,
                        item.itemId,
                        item.seriesId,
                        item.name,
                        item.image,
                        item.positionMs,
                        item.durationMs,
                        item.updatedAtMs,
                    ),
                )
            }
        }
    }

    private data class RemoteResult(
        val payload: SyncPayload? = null,
        val denied: Boolean = false,
        val networkError: Boolean = false,
    )

    private suspend fun fetchRemote(code: String): RemoteResult =
        withContext(Dispatchers.IO) {
            runCatching {
                val req =
                    Request
                        .Builder()
                        .url(nodeUrl(code))
                        .get()
                        .build()
                client.newCall(req).execute().use { resp ->
                    when {
                        resp.code == 401 || resp.code == 403 -> RemoteResult(denied = true)
                        !resp.isSuccessful -> RemoteResult(networkError = true)
                        else -> {
                            val body = resp.body?.string()
                            if (body.isNullOrBlank() || body == "null") {
                                RemoteResult(payload = null)
                            } else {
                                RemoteResult(payload = runCatching { json.decodeFromString<SyncPayload>(body) }.getOrNull())
                            }
                        }
                    }
                }
            }.getOrElse { RemoteResult(networkError = true) }
        }

    private suspend fun pushRemote(
        code: String,
        payload: SyncPayload,
    ): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                val body = json.encodeToString(SyncPayload.serializer(), payload)
                val req =
                    Request
                        .Builder()
                        .url(nodeUrl(code))
                        .put(body.toRequestBody(JSON_MEDIA))
                        .build()
                client.newCall(req).execute().use { it.isSuccessful }
            }.getOrDefault(false)
        }

    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        /** Código de sync: 8 caracteres do mesmo alfabeto legível da ativação. */
        fun generateCode(): String {
            val random = SecureRandom()
            return buildString {
                repeat(8) {
                    append(ActivationCode.CHARSET[random.nextInt(ActivationCode.CHARSET.length)])
                }
            }
        }

        /** Normaliza o código digitado (maiúsculas, sem espaços/hífens). */
        fun normalizeCode(raw: String): String = raw.trim().uppercase().filter { it.isLetterOrDigit() }
    }
}
