package com.streamplayer.app.integrations

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.streamplayer.core.ParentalGate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import java.io.IOException

private val Context.dataStore by preferencesDataStore(
    name = "xpro_settings",
    // Abertura à prova de estado ruim (v2.1): arquivo de preferências
    // corrompido é SUBSTITUÍDO por preferências vazias (padrões) — nunca
    // vira crash em loop na abertura.
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/** Temas visuais selecionáveis (recurso novo do lançamento). */
enum class AppTheme(
    val label: String,
) {
    XPRO("X PRO"),
    NETFLIX("Estilo Netflix"),
    PRIME("Estilo Prime Video"),
    DISNEY("Estilo Disney+"),
    VERDE("Verde"),
}

/** Idioma do app (v41: Português / English / Español). */
enum class AppLanguage(
    val label: String,
    val code: String,
) {
    PT("Português", "pt"),
    EN("English", "en"),
    ES("Español", "es"),
}

/** Formato dos canais ao vivo: HLS (padrão, .m3u8) ou MPEG-TS (.ts). */
enum class LiveFormat(
    val label: String,
    val extension: String,
) {
    HLS("HLS", "m3u8"),
    MPEG_TS("MPEG-TS", "ts"),
}

/** Tamanho do buffer do player (obrigatória nº 1 da pesquisa dos apps grandes). */
enum class BufferSize(
    val label: String,
) {
    PEQUENO("Pequeno (abre rápido)"),
    MEDIO("Médio (equilíbrio)"),
    GRANDE("Grande (internet fraca)"),
}

/** Decoder do player: automático, por hardware ou por software (extensão FFmpeg). */
enum class DecoderMode(
    val label: String,
) {
    AUTO("Automático"),
    HARDWARE("Hardware"),
    SOFTWARE("Software"),
}

/** Teto de qualidade do vídeo (paridade com o painel da LG 1.1.0); 0 = sem teto. */
@Suppress("MagicNumber") // Os números SÃO a especificação: 1280×720 (HD) e 854×480 (SD).
enum class VideoQuality(
    val label: String,
    val maxWidth: Int,
    val maxHeight: Int,
) {
    AUTO("Automática", 0, 0),
    MAXIMA("Máxima", 0, 0),
    HD("Até 720p", 1280, 720),
    SD("Até 480p", 854, 480),
}

/**
 * Layout/visual do PLAYER (escolha do usuário — destaque do Willian):
 * muda cores e o visual dos controles de verdade. X Pro é o padrão.
 */
enum class PlayerSkin(
    val label: String,
) {
    XPRO("X Pro"),
    NETFLIX("Estilo Netflix"),
    PRIME("Estilo Prime Video"),
}

/** Quando o guia (EPG) atualiza sozinho. */
enum class EpgUpdateMode(
    val label: String,
) {
    ON_OPEN("Ao abrir o app"),
    H6("A cada 6 horas"),
    H12("A cada 12 horas"),
    H24("A cada 24 horas"),
    MANUAL("Só manual"),
}

@Suppress("MagicNumber") // tabela de tamanhos da legenda (fração do tamanho padrão)
enum class CaptionSize(
    val label: String,
    val fraction: Float,
) {
    PEQUENA("Pequena", 0.75f),
    MEDIA("Média", 1.0f),
    GRANDE("Grande", 1.35f),
}

/**
 * Fotografia de TODAS as configurações (v2.3) — base do backup completo e
 * da sincronização entre aparelhos. Campo null = "não veio" (backup antigo
 * ou aparelho que não tinha a chave): ao aplicar, MANTÉM o valor atual.
 * O PIN parental viaja só como hash+sal (nunca em claro), igual ao DataStore.
 */
@Serializable
data class SettingsSnapshot(
    val theme: String? = null,
    val accentArgb: Int? = null,
    // accentArgb null pode ser "sem cor de destaque" OU "não veio":
    // hasAccent=true diz que o campo veio (mesmo valendo null).
    val hasAccent: Boolean = false,
    val activeAccount: String? = null,
    val parentalEnabled: Boolean? = null,
    val parentalHash: String? = null,
    val parentalSalt: String? = null,
    val adultHidden: Boolean? = null,
    val sportsApiKey: String? = null,
    val liveFormat: String? = null,
    val showSportsOnHome: Boolean? = null,
    val bufferSize: String? = null,
    val decoderMode: String? = null,
    val playerSkin: String? = null,
    val autoNextEpisode: Boolean? = null,
    val sleepTimerMin: Int? = null,
    val captionSize: String? = null,
    val captionColorArgb: Int? = null,
    val captionBgArgb: Int? = null,
    val prefAudioLang: String? = null,
    val prefSubLang: String? = null,
    val epgUpdateMode: String? = null,
    val epgTimeShiftHours: Int? = null,
    val epgLastUpdateMs: Long? = null,
    val refreshOnOpen: Boolean? = null,
    val lockSettings: Boolean? = null,
    val hiddenCategories: String? = null,
    val lastLiveChannelId: String? = null,
    val openLastChannel: Boolean? = null,
    val videoQuality: String? = null,
    val recordingMarginMin: Int? = null,
    val appLanguage: String? = null,
    val accountExpDateEpochSeconds: Long? = null,
    val horizontalMode: Boolean? = null,
    val recentServers: List<String>? = null,
    val channelOrder: List<String>? = null,
    val navHistory: List<String>? = null,
    val secondAccountKey: String? = null,
    val secondListEnabled: Boolean? = null,
    val syncEnabled: Boolean? = null,
    val syncCode: String? = null,
    val settingsUpdatedAtMs: Long = 0,
)

/** Configurações do app (DataStore) — tema/cor, player, parental, conta ativa. */
@Suppress("TooManyFunctions") // Fachada única da frente (três fontes/duas listas): dividir espalharia o estado.
class SettingsStore(
    private val context: Context,
) {
    init {
        instance = this
    }

    private object Keys {
        val THEME = stringPreferencesKey("theme")
        val ACCENT = intPreferencesKey("accent_argb")
        val ACTIVE_ACCOUNT = stringPreferencesKey("active_account") // host|user
        val PARENTAL_ENABLED = booleanPreferencesKey("parental_enabled")
        val PARENTAL_HASH = stringPreferencesKey("parental_hash")
        val PARENTAL_SALT = stringPreferencesKey("parental_salt")
        val ADULT_HIDDEN = booleanPreferencesKey("adult_hidden")
        val LAST_LIVE_CATEGORY = stringPreferencesKey("last_live_category")
        val SPORTS_API_KEY = stringPreferencesKey("sports_api_key")
        val LIVE_FORMAT = stringPreferencesKey("live_format")
        val SHOW_SPORTS_HOME = booleanPreferencesKey("show_sports_home")
        val BUFFER_SIZE = stringPreferencesKey("buffer_size")
        val DECODER_MODE = stringPreferencesKey("decoder_mode")
        val PLAYER_SKIN = stringPreferencesKey("player_skin")
        val AUTO_NEXT_EPISODE = booleanPreferencesKey("auto_next_episode")
        val SLEEP_TIMER_MIN = intPreferencesKey("sleep_timer_min")
        val CAPTION_SIZE = stringPreferencesKey("caption_size")
        val CAPTION_COLOR = intPreferencesKey("caption_color_argb")
        val CAPTION_BG = intPreferencesKey("caption_bg_argb")
        val PREF_AUDIO_LANG = stringPreferencesKey("pref_audio_lang")
        val PREF_SUB_LANG = stringPreferencesKey("pref_sub_lang")
        val EPG_UPDATE_MODE = stringPreferencesKey("epg_update_mode")
        val EPG_TIME_SHIFT = intPreferencesKey("epg_time_shift_hours")
        val EPG_LAST_UPDATE = longPreferencesKey("epg_last_update_ms")
        val REFRESH_ON_OPEN = booleanPreferencesKey("refresh_lists_on_open")
        val LOCK_SETTINGS = booleanPreferencesKey("lock_settings_with_pin")
        val HIDDEN_CATS = stringPreferencesKey("hidden_categories")
        val LAST_LIVE_CHANNEL = stringPreferencesKey("last_live_channel")
        val OPEN_LAST_CHANNEL = booleanPreferencesKey("open_last_channel")
        val VIDEO_QUALITY = stringPreferencesKey("video_quality")
        val RECORDING_MARGIN_MIN = intPreferencesKey("recording_margin_min")
        val APP_LANGUAGE = stringPreferencesKey("app_language")

        // v2.3 — dados/contas/listas
        val ACCOUNT_EXP_DATE = longPreferencesKey("account_exp_date_epoch_s")
        val HORIZONTAL_MODE = booleanPreferencesKey("horizontal_mode")
        val RECENT_SERVERS = stringPreferencesKey("recent_servers")
        val CHANNEL_ORDER = stringPreferencesKey("channel_order")
        val NAV_HISTORY = stringPreferencesKey("nav_history")
        val SECOND_ACCOUNT = stringPreferencesKey("second_account")
        val SECOND_LIST_ENABLED = booleanPreferencesKey("second_list_enabled")
        val SYNC_ENABLED = booleanPreferencesKey("sync_enabled")
        val SYNC_CODE = stringPreferencesKey("sync_code")
        val SETTINGS_UPDATED_MS = longPreferencesKey("settings_updated_at_ms")
    }

    /**
     * Leituras à prova de estado ruim (v2.1): corrupção ou erro de leitura do
     * arquivo vira "preferências vazias" (padrões) em vez de exceção —
     * configuração ilegível NUNCA impede o app de abrir. Segunda rede: o
     * delegate já substitui o arquivo corrompido (CorruptionHandler).
     */
    private val safeData: Flow<Preferences> =
        context.dataStore.data.catch { e ->
            if (e is IOException || e is CorruptionException) {
                emit(emptyPreferences())
            } else {
                throw e
            }
        }

    /**
     * Escrita de CONFIGURAÇÃO carimba [Keys.SETTINGS_UPDATED_MS] — é o
     * relógio da sincronização (configuração mais recente vence).
     * Escrita meta (vencimento, recentes, histórico, segunda lista, sync)
     * e aplicar snapshot usam [editPrefsRaw]: não fingem alteração nova
     * nem fazem um aparelho "vencer" o outro sem ter mudado ajuste nenhum.
     */
    private suspend fun editPrefs(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        context.dataStore.edit { prefs ->
            block(prefs)
            prefs[Keys.SETTINGS_UPDATED_MS] = System.currentTimeMillis()
        }
    }

    private suspend fun editPrefsRaw(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        context.dataStore.edit { prefs -> block(prefs) }
    }

    /** Quando as configurações mudaram pela última vez (ms) — relógio do sync. */
    val settingsUpdatedAtMs: Flow<Long> = safeData.map { it[Keys.SETTINGS_UPDATED_MS] ?: 0L }

    val theme: Flow<AppTheme> =
        safeData.map { prefs ->
            runCatching { AppTheme.valueOf(prefs[Keys.THEME] ?: AppTheme.XPRO.name) }.getOrDefault(AppTheme.XPRO)
        }

    /** Idioma do app (Configurações → Idioma, igual ao v41). */
    val appLanguage: Flow<AppLanguage> =
        safeData.map { prefs ->
            runCatching { AppLanguage.valueOf(prefs[Keys.APP_LANGUAGE] ?: AppLanguage.PT.name) }
                .getOrDefault(AppLanguage.PT)
        }

    suspend fun setAppLanguage(language: AppLanguage) {
        editPrefs { it[Keys.APP_LANGUAGE] = language.name }
    }

    /** Cor de destaque em ARGB; null = cor do tema. */
    val accentArgb: Flow<Int?> = safeData.map { it[Keys.ACCENT] }

    val activeAccountKey: Flow<String?> = safeData.map { it[Keys.ACTIVE_ACCOUNT] }

    val parentalEnabled: Flow<Boolean> = safeData.map { it[Keys.PARENTAL_ENABLED] ?: false }

    val adultHidden: Flow<Boolean> = safeData.map { it[Keys.ADULT_HIDDEN] ?: true }

    /** Chave do provedor esportivo (TheSportsDB). Padrão "3" = chave gratuita pública de testes. */
    val sportsApiKey: Flow<String> = safeData.map { it[Keys.SPORTS_API_KEY] ?: "3" }

    suspend fun setSportsApiKey(key: String) {
        editPrefs { it[Keys.SPORTS_API_KEY] = key }
    }

    /** Formato dos canais ao vivo (configuração do Player): HLS (.m3u8) ou MPEG-TS (.ts). */
    val liveFormat: Flow<LiveFormat> =
        safeData.map { prefs ->
            runCatching { LiveFormat.valueOf(prefs[Keys.LIVE_FORMAT] ?: LiveFormat.HLS.name) }.getOrDefault(LiveFormat.HLS)
        }

    suspend fun setLiveFormat(format: LiveFormat) {
        editPrefs { it[Keys.LIVE_FORMAT] = format.name }
    }

    /** Mostrar a faixa "Jogos de hoje" na tela inicial (configuração da Interface). */
    val showSportsOnHome: Flow<Boolean> = safeData.map { it[Keys.SHOW_SPORTS_HOME] ?: true }

    suspend fun setShowSportsOnHome(show: Boolean) {
        editPrefs { it[Keys.SHOW_SPORTS_HOME] = show }
    }

    // ---------- Player (pesquisa dos apps grandes: obrigatórias) ----------

    val bufferSize: Flow<BufferSize> =
        safeData.map { prefs ->
            runCatching { BufferSize.valueOf(prefs[Keys.BUFFER_SIZE] ?: BufferSize.MEDIO.name) }.getOrDefault(BufferSize.MEDIO)
        }

    suspend fun setBufferSize(size: BufferSize) {
        editPrefs { it[Keys.BUFFER_SIZE] = size.name }
    }

    val decoderMode: Flow<DecoderMode> =
        safeData.map { prefs ->
            runCatching { DecoderMode.valueOf(prefs[Keys.DECODER_MODE] ?: DecoderMode.AUTO.name) }.getOrDefault(DecoderMode.AUTO)
        }

    suspend fun setDecoderMode(mode: DecoderMode) {
        editPrefs { it[Keys.DECODER_MODE] = mode.name }
    }

    /** Teto de qualidade do vídeo aplicado nas trilhas do player (sem reconstruir o motor). */
    val videoQuality: Flow<VideoQuality> =
        safeData.map { prefs ->
            runCatching { VideoQuality.valueOf(prefs[Keys.VIDEO_QUALITY] ?: VideoQuality.AUTO.name) }
                .getOrDefault(VideoQuality.AUTO)
        }

    suspend fun setVideoQuality(quality: VideoQuality) {
        editPrefs { it[Keys.VIDEO_QUALITY] = quality.name }
    }

    /** Margem das gravações agendadas pelo guia, em minutos (0/5/10/15) — paridade com a LG 1.1.0. */
    val recordingMarginMin: Flow<Int> = safeData.map { (it[Keys.RECORDING_MARGIN_MIN] ?: 0).coerceIn(0, MAX_RECORDING_MARGIN_MIN) }

    suspend fun setRecordingMarginMin(min: Int) {
        editPrefs { it[Keys.RECORDING_MARGIN_MIN] = min.coerceIn(0, MAX_RECORDING_MARGIN_MIN) }
    }

    /** Layout do player — X Pro é o PADRÃO ao instalar (regra do Willian). */
    val playerSkin: Flow<PlayerSkin> =
        safeData.map { prefs ->
            runCatching { PlayerSkin.valueOf(prefs[Keys.PLAYER_SKIN] ?: PlayerSkin.XPRO.name) }.getOrDefault(PlayerSkin.XPRO)
        }

    suspend fun setPlayerSkin(skin: PlayerSkin) {
        editPrefs { it[Keys.PLAYER_SKIN] = skin.name }
    }

    val autoNextEpisode: Flow<Boolean> = safeData.map { it[Keys.AUTO_NEXT_EPISODE] ?: true }

    suspend fun setAutoNextEpisode(on: Boolean) {
        editPrefs { it[Keys.AUTO_NEXT_EPISODE] = on }
    }

    /** Sleep timer do player em minutos; 0 = desligado. */
    val sleepTimerMin: Flow<Int> = safeData.map { it[Keys.SLEEP_TIMER_MIN] ?: 0 }

    suspend fun setSleepTimerMin(min: Int) {
        editPrefs { it[Keys.SLEEP_TIMER_MIN] = min }
    }

    // ---------- Legendas e trilhas ----------

    val captionSize: Flow<CaptionSize> =
        safeData.map { prefs ->
            runCatching { CaptionSize.valueOf(prefs[Keys.CAPTION_SIZE] ?: CaptionSize.MEDIA.name) }.getOrDefault(CaptionSize.MEDIA)
        }

    suspend fun setCaptionSize(size: CaptionSize) {
        editPrefs { it[Keys.CAPTION_SIZE] = size.name }
    }

    /** Cor do texto da legenda (ARGB); padrão branco. */
    val captionColorArgb: Flow<Int> = safeData.map { it[Keys.CAPTION_COLOR] ?: DEFAULT_CAPTION_COLOR }

    suspend fun setCaptionColor(argb: Int) {
        editPrefs { it[Keys.CAPTION_COLOR] = argb }
    }

    /** Cor do fundo da legenda (ARGB); padrão preto translúcido. */
    val captionBgArgb: Flow<Int> = safeData.map { it[Keys.CAPTION_BG] ?: DEFAULT_CAPTION_BG }

    suspend fun setCaptionBg(argb: Int) {
        editPrefs { it[Keys.CAPTION_BG] = argb }
    }

    /** Idioma preferido de áudio lembrado (código ISO, ex.: "por"); "" = sem preferência. */
    val prefAudioLang: Flow<String> = safeData.map { it[Keys.PREF_AUDIO_LANG] ?: "" }

    suspend fun setPrefAudioLang(code: String) {
        editPrefs { it[Keys.PREF_AUDIO_LANG] = code }
    }

    /** Idioma preferido de legenda lembrado; "" = sem preferência; "off" = legendas desligadas. */
    val prefSubLang: Flow<String> = safeData.map { it[Keys.PREF_SUB_LANG] ?: "" }

    suspend fun setPrefSubLang(code: String) {
        editPrefs { it[Keys.PREF_SUB_LANG] = code }
    }

    // ---------- Guia de TV (EPG) ----------

    val epgUpdateMode: Flow<EpgUpdateMode> =
        safeData.map { prefs ->
            runCatching { EpgUpdateMode.valueOf(prefs[Keys.EPG_UPDATE_MODE] ?: EpgUpdateMode.ON_OPEN.name) }.getOrDefault(EpgUpdateMode.ON_OPEN)
        }

    suspend fun setEpgUpdateMode(mode: EpgUpdateMode) {
        editPrefs { it[Keys.EPG_UPDATE_MODE] = mode.name }
    }

    /** Acerto de hora do guia, em horas (-12..+12). */
    val epgTimeShiftHours: Flow<Int> = safeData.map { it[Keys.EPG_TIME_SHIFT] ?: 0 }

    suspend fun setEpgTimeShiftHours(hours: Int) {
        editPrefs { it[Keys.EPG_TIME_SHIFT] = hours.coerceIn(EPG_SHIFT_MIN_HOURS, EPG_SHIFT_MAX_HOURS) }
    }

    val epgLastUpdateMs: Flow<Long> = safeData.map { it[Keys.EPG_LAST_UPDATE] ?: 0L }

    suspend fun setEpgLastUpdateMs(ms: Long) {
        editPrefs { it[Keys.EPG_LAST_UPDATE] = ms }
    }

    // ---------- Listas e acesso ----------

    /** Recarregar as listas (canais/filmes/séries) sempre que entrar no app. */
    val refreshOnOpen: Flow<Boolean> = safeData.map { it[Keys.REFRESH_ON_OPEN] ?: true }

    suspend fun setRefreshOnOpen(on: Boolean) {
        editPrefs { it[Keys.REFRESH_ON_OPEN] = on }
    }

    /** Exigir o PIN parental pra abrir as Configurações (TiviMate/Sparkle têm). */
    val lockSettings: Flow<Boolean> = safeData.map { it[Keys.LOCK_SETTINGS] ?: false }

    suspend fun setLockSettings(lock: Boolean) {
        editPrefs { it[Keys.LOCK_SETTINGS] = lock }
    }

    /**
     * Categorias escondidas pelo usuário ("Gerenciar categorias"): conjunto de
     * chaves "secao:id" (secao = live|movie|series), separadas por vírgula.
     */
    val hiddenCategories: Flow<Set<String>> =
        safeData.map { prefs ->
            (prefs[Keys.HIDDEN_CATS] ?: "")
                .split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toSet()
        }

    suspend fun setCategoryHidden(
        section: String,
        categoryId: String,
        hidden: Boolean,
    ) {
        editPrefs { prefs ->
            val current =
                (prefs[Keys.HIDDEN_CATS] ?: "")
                    .split(',')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .toMutableSet()
            val key = "$section:$categoryId"
            if (hidden) current.add(key) else current.remove(key)
            prefs[Keys.HIDDEN_CATS] = current.joinToString(",")
        }
    }

    /** Último canal ao vivo assistido (pra "abrir no último canal" depois do Entrar). */
    val lastLiveChannelId: Flow<String?> = safeData.map { it[Keys.LAST_LIVE_CHANNEL] }

    suspend fun setLastLiveChannel(id: String) {
        editPrefs { it[Keys.LAST_LIVE_CHANNEL] = id }
    }

    val openLastChannel: Flow<Boolean> = safeData.map { it[Keys.OPEN_LAST_CHANNEL] ?: false }

    suspend fun setOpenLastChannel(on: Boolean) {
        editPrefs { it[Keys.OPEN_LAST_CHANNEL] = on }
    }

    companion object {
        /**
         * Instância viva do app (registrada na criação). Existe pro
         * BackupManager, cuja construção antiga só recebe o banco, ainda
         * exportar/restaurar as configurações; código novo deve receber o
         * SettingsStore explicitamente.
         */
        @Volatile var instance: SettingsStore? = null
            private set

        const val MAX_RECORDING_MARGIN_MIN: Int = 60
        const val MAX_RECENT_SERVERS: Int = 10
        const val MAX_NAV_HISTORY: Int = 30
        const val EPG_SHIFT_MIN_HOURS: Int = -12
        const val EPG_SHIFT_MAX_HOURS: Int = 12
        const val DEFAULT_CAPTION_COLOR: Int = -1 // branco (0xFFFFFFFF)
        const val DEFAULT_CAPTION_BG: Int = -0x4d000000 // preto translúcido (0xB3000000)
    }

    suspend fun setTheme(theme: AppTheme) {
        editPrefs { it[Keys.THEME] = theme.name }
    }

    suspend fun setAccent(argb: Int?) {
        editPrefs { prefs ->
            if (argb == null) prefs.remove(Keys.ACCENT) else prefs[Keys.ACCENT] = argb
        }
    }

    suspend fun setActiveAccount(
        host: String,
        user: String,
    ) {
        editPrefs { it[Keys.ACTIVE_ACCOUNT] = "$host|$user" }
    }

    suspend fun setAdultHidden(hidden: Boolean) {
        editPrefs { it[Keys.ADULT_HIDDEN] = hidden }
    }

    suspend fun setParentalPin(pin: String) {
        val salt =
            java.util.UUID
                .randomUUID()
                .toString()
        editPrefs { prefs ->
            prefs[Keys.PARENTAL_SALT] = salt
            prefs[Keys.PARENTAL_HASH] = ParentalGate.hashPin(pin, salt)
            prefs[Keys.PARENTAL_ENABLED] = true
        }
    }

    suspend fun disableParental() {
        editPrefs { prefs ->
            prefs[Keys.PARENTAL_ENABLED] = false
            prefs.remove(Keys.PARENTAL_HASH)
            prefs.remove(Keys.PARENTAL_SALT)
        }
    }

    // ---------- v2.3: vencimento, modo horizontal, recentes, ordem, histórico ----------

    /** Vencimento da conta ativa (exp_date do Xtream), epoch em SEGUNDOS; null = sem vencimento/desconhecido. */
    val accountExpDate: Flow<Long?> = safeData.map { it[Keys.ACCOUNT_EXP_DATE] }

    suspend fun setAccountExpDate(epochSeconds: Long?) {
        editPrefsRaw { prefs ->
            if (epochSeconds == null || epochSeconds <= 0) {
                prefs.remove(Keys.ACCOUNT_EXP_DATE)
            } else {
                prefs[Keys.ACCOUNT_EXP_DATE] = epochSeconds
            }
        }
    }

    /** Modo horizontal (paisagem forçada) ligado pelo usuário. */
    val horizontalMode: Flow<Boolean> = safeData.map { it[Keys.HORIZONTAL_MODE] ?: false }

    suspend fun setHorizontalMode(enabled: Boolean) {
        editPrefs { it[Keys.HORIZONTAL_MODE] = enabled }
    }

    /** Servidores usados recentemente (mais recente primeiro, sem duplicar). */
    val recentServers: Flow<List<String>> = safeData.map { decodeList(it[Keys.RECENT_SERVERS]) }

    suspend fun addRecentServer(server: String) {
        val clean = server.trim()
        if (clean.isEmpty()) return
        editPrefsRaw { prefs ->
            val next =
                (listOf(clean) + decodeList(prefs[Keys.RECENT_SERVERS]).filterNot { it == clean })
                    .take(MAX_RECENT_SERVERS)
            prefs[Keys.RECENT_SERVERS] = encodeList(next)
        }
    }

    /** Ordem personalizada dos canais ao vivo (ids como texto, na ordem escolhida). */
    val channelOrder: Flow<List<String>> = safeData.map { decodeList(it[Keys.CHANNEL_ORDER]) }

    suspend fun setChannelOrder(ids: List<String>) {
        editPrefs { it[Keys.CHANNEL_ORDER] = encodeList(ids.map { id -> id.trim() }.filter { id -> id.isNotEmpty() }.distinct()) }
    }

    /** Histórico de navegação (entradas livres da UI, mais recente primeiro). */
    val navHistory: Flow<List<String>> = safeData.map { decodeList(it[Keys.NAV_HISTORY]) }

    suspend fun pushNavHistory(entry: String) {
        val clean = entry.trim()
        if (clean.isEmpty()) return
        editPrefsRaw { prefs ->
            val next =
                (listOf(clean) + decodeList(prefs[Keys.NAV_HISTORY]).filterNot { it == clean })
                    .take(MAX_NAV_HISTORY)
            prefs[Keys.NAV_HISTORY] = encodeList(next)
        }
    }

    suspend fun clearNavHistory() {
        editPrefsRaw { it.remove(Keys.NAV_HISTORY) }
    }

    // ---------- v2.3: segunda lista ao mesmo tempo ----------

    /** Conta da segunda lista ("host|user"), ou null se nenhuma foi escolhida. */
    val secondAccountKey: Flow<String?> = safeData.map { it[Keys.SECOND_ACCOUNT] }

    suspend fun setSecondAccountKey(accountKey: String?) {
        editPrefsRaw { prefs ->
            if (accountKey.isNullOrBlank()) prefs.remove(Keys.SECOND_ACCOUNT) else prefs[Keys.SECOND_ACCOUNT] = accountKey
        }
    }

    /** Segunda lista ligada (catálogos mesclados) ou desligada (só a principal). */
    val secondListEnabled: Flow<Boolean> = safeData.map { it[Keys.SECOND_LIST_ENABLED] ?: false }

    suspend fun setSecondListEnabled(enabled: Boolean) {
        editPrefsRaw { it[Keys.SECOND_LIST_ENABLED] = enabled }
    }

    // ---------- v2.3: sincronização entre aparelhos (/sync/<código>) ----------

    val syncEnabled: Flow<Boolean> = safeData.map { it[Keys.SYNC_ENABLED] ?: false }

    suspend fun setSyncEnabled(enabled: Boolean) {
        editPrefsRaw { it[Keys.SYNC_ENABLED] = enabled }
    }

    /** Código de sincronização deste aparelho (o mesmo nos aparelhos do cliente). */
    val syncCode: Flow<String?> = safeData.map { it[Keys.SYNC_CODE] }

    suspend fun setSyncCode(code: String?) {
        editPrefsRaw { prefs ->
            if (code.isNullOrBlank()) prefs.remove(Keys.SYNC_CODE) else prefs[Keys.SYNC_CODE] = code.trim().uppercase()
        }
    }

    // Listas de texto no DataStore: um item por linha (servidor/id/entrada
    // nunca contém quebra de linha).
    private fun encodeList(items: List<String>): String = items.joinToString("\n")

    private fun decodeList(raw: String?): List<String> = (raw ?: "").split('\n').map { it.trim() }.filter { it.isNotEmpty() }

    // ---------- v2.3: fotografia completa (backup + sync) ----------

    /** Todas as configurações atuais, pra backup completo/sincronização. */
    suspend fun snapshot(): SettingsSnapshot {
        val p = safeData.first()
        return SettingsSnapshot(
            theme = p[Keys.THEME],
            accentArgb = p[Keys.ACCENT],
            hasAccent = true, // fotografia completa: accentArgb null = sem cor de destaque
            activeAccount = p[Keys.ACTIVE_ACCOUNT],
            parentalEnabled = p[Keys.PARENTAL_ENABLED],
            parentalHash = p[Keys.PARENTAL_HASH],
            parentalSalt = p[Keys.PARENTAL_SALT],
            adultHidden = p[Keys.ADULT_HIDDEN],
            sportsApiKey = p[Keys.SPORTS_API_KEY],
            liveFormat = p[Keys.LIVE_FORMAT],
            showSportsOnHome = p[Keys.SHOW_SPORTS_HOME],
            bufferSize = p[Keys.BUFFER_SIZE],
            decoderMode = p[Keys.DECODER_MODE],
            playerSkin = p[Keys.PLAYER_SKIN],
            autoNextEpisode = p[Keys.AUTO_NEXT_EPISODE],
            sleepTimerMin = p[Keys.SLEEP_TIMER_MIN],
            captionSize = p[Keys.CAPTION_SIZE],
            captionColorArgb = p[Keys.CAPTION_COLOR],
            captionBgArgb = p[Keys.CAPTION_BG],
            prefAudioLang = p[Keys.PREF_AUDIO_LANG],
            prefSubLang = p[Keys.PREF_SUB_LANG],
            epgUpdateMode = p[Keys.EPG_UPDATE_MODE],
            epgTimeShiftHours = p[Keys.EPG_TIME_SHIFT],
            epgLastUpdateMs = p[Keys.EPG_LAST_UPDATE],
            refreshOnOpen = p[Keys.REFRESH_ON_OPEN],
            lockSettings = p[Keys.LOCK_SETTINGS],
            hiddenCategories = p[Keys.HIDDEN_CATS],
            lastLiveChannelId = p[Keys.LAST_LIVE_CHANNEL],
            openLastChannel = p[Keys.OPEN_LAST_CHANNEL],
            videoQuality = p[Keys.VIDEO_QUALITY],
            recordingMarginMin = p[Keys.RECORDING_MARGIN_MIN],
            appLanguage = p[Keys.APP_LANGUAGE],
            accountExpDateEpochSeconds = p[Keys.ACCOUNT_EXP_DATE],
            horizontalMode = p[Keys.HORIZONTAL_MODE],
            recentServers = decodeList(p[Keys.RECENT_SERVERS]),
            channelOrder = decodeList(p[Keys.CHANNEL_ORDER]),
            navHistory = decodeList(p[Keys.NAV_HISTORY]),
            secondAccountKey = p[Keys.SECOND_ACCOUNT],
            secondListEnabled = p[Keys.SECOND_LIST_ENABLED],
            syncEnabled = p[Keys.SYNC_ENABLED],
            syncCode = p[Keys.SYNC_CODE],
            settingsUpdatedAtMs = p[Keys.SETTINGS_UPDATED_MS] ?: 0L,
        )
    }

    /**
     * Aplica uma fotografia: campo null MANTÉM o valor atual (backup antigo
     * não apaga o que ele não conhecia). [includeParental] = false no sync
     * (hash do PIN não sai do aparelho pela sincronização; no backup do
     * próprio usuário, vai). Não carimba alteração nova: o relógio passa a
     * ser o da fotografia.
     */
    suspend fun applySnapshot(
        snapshot: SettingsSnapshot,
        includeParental: Boolean = true,
    ) {
        editPrefsRaw { p ->
            snapshot.theme?.let { p[Keys.THEME] = it }
            if (snapshot.hasAccent) {
                if (snapshot.accentArgb == null) p.remove(Keys.ACCENT) else p[Keys.ACCENT] = snapshot.accentArgb
            }
            snapshot.activeAccount?.let { p[Keys.ACTIVE_ACCOUNT] = it }
            if (includeParental) {
                snapshot.parentalEnabled?.let { p[Keys.PARENTAL_ENABLED] = it }
                snapshot.parentalHash?.let { p[Keys.PARENTAL_HASH] = it }
                snapshot.parentalSalt?.let { p[Keys.PARENTAL_SALT] = it }
            }
            snapshot.adultHidden?.let { p[Keys.ADULT_HIDDEN] = it }
            snapshot.sportsApiKey?.let { p[Keys.SPORTS_API_KEY] = it }
            snapshot.liveFormat?.let { p[Keys.LIVE_FORMAT] = it }
            snapshot.showSportsOnHome?.let { p[Keys.SHOW_SPORTS_HOME] = it }
            snapshot.bufferSize?.let { p[Keys.BUFFER_SIZE] = it }
            snapshot.decoderMode?.let { p[Keys.DECODER_MODE] = it }
            snapshot.playerSkin?.let { p[Keys.PLAYER_SKIN] = it }
            snapshot.autoNextEpisode?.let { p[Keys.AUTO_NEXT_EPISODE] = it }
            snapshot.sleepTimerMin?.let { p[Keys.SLEEP_TIMER_MIN] = it }
            snapshot.captionSize?.let { p[Keys.CAPTION_SIZE] = it }
            snapshot.captionColorArgb?.let { p[Keys.CAPTION_COLOR] = it }
            snapshot.captionBgArgb?.let { p[Keys.CAPTION_BG] = it }
            snapshot.prefAudioLang?.let { p[Keys.PREF_AUDIO_LANG] = it }
            snapshot.prefSubLang?.let { p[Keys.PREF_SUB_LANG] = it }
            snapshot.epgUpdateMode?.let { p[Keys.EPG_UPDATE_MODE] = it }
            snapshot.epgTimeShiftHours?.let { p[Keys.EPG_TIME_SHIFT] = it }
            snapshot.epgLastUpdateMs?.let { p[Keys.EPG_LAST_UPDATE] = it }
            snapshot.refreshOnOpen?.let { p[Keys.REFRESH_ON_OPEN] = it }
            snapshot.lockSettings?.let { p[Keys.LOCK_SETTINGS] = it }
            snapshot.hiddenCategories?.let { p[Keys.HIDDEN_CATS] = it }
            snapshot.lastLiveChannelId?.let { p[Keys.LAST_LIVE_CHANNEL] = it }
            snapshot.openLastChannel?.let { p[Keys.OPEN_LAST_CHANNEL] = it }
            snapshot.videoQuality?.let { p[Keys.VIDEO_QUALITY] = it }
            snapshot.recordingMarginMin?.let { p[Keys.RECORDING_MARGIN_MIN] = it }
            snapshot.appLanguage?.let { p[Keys.APP_LANGUAGE] = it }
            snapshot.accountExpDateEpochSeconds?.let { p[Keys.ACCOUNT_EXP_DATE] = it }
            snapshot.horizontalMode?.let { p[Keys.HORIZONTAL_MODE] = it }
            snapshot.recentServers?.let { p[Keys.RECENT_SERVERS] = encodeList(it) }
            snapshot.channelOrder?.let { p[Keys.CHANNEL_ORDER] = encodeList(it) }
            snapshot.navHistory?.let { p[Keys.NAV_HISTORY] = encodeList(it) }
            snapshot.secondAccountKey?.let { p[Keys.SECOND_ACCOUNT] = it }
            snapshot.secondListEnabled?.let { p[Keys.SECOND_LIST_ENABLED] = it }
            snapshot.syncEnabled?.let { p[Keys.SYNC_ENABLED] = it }
            snapshot.syncCode?.let { p[Keys.SYNC_CODE] = it }
            if (snapshot.settingsUpdatedAtMs > 0) p[Keys.SETTINGS_UPDATED_MS] = snapshot.settingsUpdatedAtMs
        }
    }

    suspend fun checkParentalPin(pin: String): Boolean {
        val prefs = safeData.first()
        val hash = prefs[Keys.PARENTAL_HASH] ?: return false
        val salt = prefs[Keys.PARENTAL_SALT] ?: return false
        return ParentalGate.verify(pin, salt, hash)
    }
}
