package com.streamplayer.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.streamplayer.app.XProApp
import com.streamplayer.app.designsystem.CoverPrefetch
import com.streamplayer.app.feature.diagnostics.CrashCapture
import com.streamplayer.app.integrations.CategoryDto
import com.streamplayer.app.integrations.LiveStreamDto
import com.streamplayer.app.integrations.SeriesInfoResponse
import com.streamplayer.app.integrations.SeriesItemDto
import com.streamplayer.app.integrations.Session
import com.streamplayer.app.integrations.ShortEpgResponse
import com.streamplayer.app.integrations.VodInfoResponse
import com.streamplayer.app.integrations.VodStreamDto
import com.streamplayer.app.integrations.db.FavoriteEntity
import com.streamplayer.app.integrations.db.ResumeEntity
import com.streamplayer.app.integrations.db.accountKeyOf
import com.streamplayer.core.CoverSizing
import com.streamplayer.core.SavedAccount
import com.streamplayer.core.SlimEpisode
import com.streamplayer.core.StreamClassifier
import com.streamplayer.core.TitleCleaner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class SectionState<T>(
    val loading: Boolean = false,
    val categories: List<CategoryDto> = emptyList(),
    val items: List<T> = emptyList(),
    // null = todas
    val selectedCategory: String? = null,
    val error: String? = null,
)

data class SeriesDetailState(
    val loading: Boolean = false,
    val fromCache: Boolean = false,
    val info: SeriesInfoResponse? = null,
    val cachedSeasons: Map<String, List<SlimEpisode>>? = null,
    val selectedSeason: String? = null,
    val error: String? = null,
)

/** Destaque do herói da Home. */
data class HomeHeroItem(
    val title: String,
    val image: String?,
    val kind: String,
    val id: String,
    val subtitle: String,
    val plot: String = "",
    // v2.3 (duas listas): conta de origem + id original nela.
    val accountKey: String = "",
    val originalId: String = "",
)

/** Item de fileira da Home (capa + título abaixo). */
data class HomeRowItem(
    val title: String,
    val image: String?,
    val kind: String,
    val id: String,
    val accountKey: String = "",
    val originalId: String = "",
)

/** Fileiras da Home derivadas do catálogo (uma computação só, fora da main). */
data class HomeRows(
    val heroes: List<HomeHeroItem> = emptyList(),
    val top10: List<HomeRowItem> = emptyList(),
    val paraVoce: List<HomeRowItem> = emptyList(),
    val emAlta: List<HomeRowItem> = emptyList(),
    val recentes: List<HomeRowItem> = emptyList(),
    val filmes: List<HomeRowItem> = emptyList(),
    val series: List<HomeRowItem> = emptyList(),
    val canais: List<LiveStreamDto> = emptyList(),
    val jogosDoDia: List<LiveStreamDto> = emptyList(),
)

@Suppress("TooManyFunctions") // Fachada única da frente (três fontes/duas listas): dividir espalharia o estado.
class CatalogViewModel(
    app: Application,
) : AndroidViewModel(app) {
    private companion object {
        const val SECONDS_PER_HOUR: Long = 3600
        const val PREFETCH_COUNT: Int = 15
        const val STACKED_PORTRAIT_MAX_DP: Int = 600
        const val GRID_PANE_FRACTION: Double = 0.76

        const val SYNC_DEBOUNCE_MS: Long = 3_000
        const val RESUME_LIMIT: Int = 30
        const val ROW_SIZE: Int = 15
        const val HERO_PER_KIND: Int = 5
        const val HERO_TOTAL: Int = 8
        const val TOP_SIZE: Int = 10
        const val COMBINED_TOP: Int = 18
        const val GAMES_SIZE: Int = 12
        const val HERO_PLOT_CHARS: Int = 160
        const val PARA_VOCE_SKIP: Int = 3
        const val EPG_DAY_LIMIT: Int = 60
        const val EPG_CACHE_MS: Long = 15 * 60 * 1000
        const val MILLIS_PER_SECOND: Long = 1000
        const val SECONDS_PER_DAY: Long = 86_400
    }

    private val xpro = app as XProApp

    // Getters (v2.1): acompanham a instância atual do banco/repositório
    // mesmo depois de uma cura da guarda de abertura.
    private val repo get() = xpro.catalog
    private val db get() = xpro.db

    val live = MutableStateFlow(SectionState<LiveStreamDto>())
    val movies = MutableStateFlow(SectionState<VodStreamDto>())
    val series = MutableStateFlow(SectionState<SeriesItemDto>())
    val seriesDetail = MutableStateFlow(SeriesDetailState())
    val vodDetail = MutableStateFlow<VodInfoResponse?>(null)
    val homeRows = MutableStateFlow(HomeRows())

    private var liveLoadedFor: String? = null
    private var moviesLoadedFor: String? = null
    private var seriesLoadedFor: String? = null
    private var homeRowsJob: Job? = null

    // Uma carga por seção: trocar de lista/categoria oculta cancela a carga
    // anterior — resultado velho NUNCA sobrescreve o catálogo novo.
    private var liveJob: Job? = null
    private var moviesJob: Job? = null
    private var seriesJob: Job? = null
    private var vodDetailJob: Job? = null
    private var seriesDetailJob: Job? = null
    private val favoriteMutex = Mutex()

    // Busca de cada grade vive no ViewModel: abrir detalhe e VOLTAR não
    // apaga o que a pessoa digitou (a tela sai de composição no detalhe).
    val liveQuery = MutableStateFlow("")
    val moviesQuery = MutableStateFlow("")
    val seriesQuery = MutableStateFlow("")
    val searchQuery = MutableStateFlow("")

    // ---------- v2.3: duas listas ao mesmo tempo + origem dos itens ----------

    /** Sessão principal atual (última que carregou o catálogo). */
    @Volatile private var primarySession: Session? = null

    private val secondSessionState = MutableStateFlow<Session?>(null)

    /** Segunda lista ativa (null = só a principal). */
    val secondSession: StateFlow<Session?> = secondSessionState

    private val secondListEnabledState = MutableStateFlow(false)

    /** Segunda lista ligada? (persistido nas configurações) */
    val secondListEnabled: StateFlow<Boolean> = secondListEnabledState

    // Sessões conhecidas por chave de conta (principal + segunda).
    private val knownSessions = java.util.concurrent.ConcurrentHashMap<String, Session>()

    // Índice de origem: "kind:idExibido" -> (sessão, id original).
    // É o que faz favorito/continuar/reprodução caírem SEMPRE na conta
    // certa, mesmo com ids remapeados na mescla das duas listas.
    private data class Origin(
        val session: Session,
        val originalId: String,
    )

    private val originIndex = java.util.concurrent.ConcurrentHashMap<String, Origin>()

    // Conexões já registradas (vencimento + servidor recente), por conta.
    private val recordedConnections = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private var syncJob: Job? = null

    // Formato ao vivo atual (HLS/MPEG-TS das Configurações) — lido na hora de montar a URL.
    @Volatile private var liveExtension: String = "m3u8"

    // Acerto de hora do guia (Configurações → Guia de TV), em segundos.
    @Volatile private var epgShiftSec: Long = 0

    private val epgDayCache = mutableMapOf<String, Pair<Long, List<ShortEpgResponse.ShortEpgItem>>>()

    init {
        viewModelScope.launch {
            xpro.settings.liveFormat.collect { liveExtension = it.extension }
        }
        viewModelScope.launch {
            xpro.settings.epgTimeShiftHours.collect {
                epgShiftSec = it * SECONDS_PER_HOUR
                // Acerto de hora novo vale na hora: o cache do guia guardava
                // os horários já deslocados pelo ajuste antigo.
                synchronized(epgDayCache) { epgDayCache.clear() }
            }
        }
        // Sync ligado nas configurações (a tela só alterna a chave/código):
        // sincroniza ao ligar e quando o código muda, sem botão morto.
        viewModelScope.launch {
            combine(xpro.settings.syncEnabled, xpro.settings.syncCode) { enabled, code -> enabled to code }
                .collect { (enabled, code) ->
                    if (enabled && !code.isNullOrBlank()) scheduleSync()
                }
        }
        viewModelScope.launch {
            xpro.settings.secondListEnabled.collect { enabled ->
                if (secondListEnabledState.value != enabled) {
                    secondListEnabledState.value = enabled
                    reloadAllSections()
                }
            }
        }
    }

    /**
     * Registro da conexão (v2.3): grava o vencimento da conta
     * (accountExpDate) e o servidor nos recentes. Chamado ao conectar —
     * internamente pelos load* e disponível pra tela de login chamar
     * direto no sucesso. Uma vez por conta/sessão do app.
     */
    fun onConnected(session: Session) {
        primarySession = session
        knownSessions[session.accountKey] = session
        val expMarker = session.expDateEpochSeconds ?: -1L
        if (recordedConnections.put(session.accountKey, expMarker) == expMarker) return
        viewModelScope.launch {
            runCatching {
                xpro.settings.setAccountExpDate(session.expDateEpochSeconds)
                // Recente é o servidor de verdade (sem o prefixo de fonte).
                val server =
                    when (session.sourceKind) {
                        com.streamplayer.core.AccountSource.STALKER ->
                            com.streamplayer.core.AccountsPolicy
                                .stalkerPortal(session.host)
                        com.streamplayer.core.AccountSource.M3U_URL ->
                            com.streamplayer.core.AccountsPolicy
                                .m3uPlaylistUrl(session.host)
                        com.streamplayer.core.AccountSource.M3U_LOCAL -> ""
                        com.streamplayer.core.AccountSource.XTREAM -> session.host
                    }
                if (server.isNotEmpty()) xpro.settings.addRecentServer(server)
                repo.ensurePlayableRegistry(session)
            }
        }
    }

    /** Sessão conhecida pela chave da conta (principal ou segunda). */
    fun sessionFor(accountKey: String): Session? = knownSessions[accountKey]

    /**
     * Id EXIBIDO de um registro guardado (favorito/continuar) na conta de
     * origem dele, registrando a origem: abrir favorito da segunda lista
     * cai no detalhe/estrela/conta certos, não na principal.
     */
    fun displayedIdFor(
        accountKey: String,
        kind: String,
        originalId: String,
    ): String {
        val session = knownSessions[accountKey]
        val primary = primarySession
        val merged = session != null && primary != null && effectiveSecond(primary) != null
        val displayed =
            if (session != null && merged) {
                when (kind) {
                    "episode" -> "${tagOf(session)}:$originalId"
                    else -> repo.stableId("${session.accountKey}|$kind|$originalId").toString()
                }
            } else {
                originalId
            }
        if (session != null) registerOrigin(kind, displayed, session, originalId)
        return displayed
    }

    /** Conta de origem + id original de um id exibido conhecido (null = desconhecido). */
    fun originOfDisplayed(
        kind: String,
        displayedId: String,
    ): Pair<String, String>? = originIndex["$kind:$displayedId"]?.let { it.session.accountKey to it.originalId }

    /** Recarrega as três seções da conta atual (ajuste que muda o catálogo). */
    fun refreshCatalog() = reloadAllSections()

    /**
     * Logout/troca de lista: catálogo da conta anterior some da tela —
     * a próxima conta nunca vê (nem toca) item da lista que saiu, mesmo
     * se a carga nova falhar.
     */
    fun resetSessionState() {
        liveJob?.cancel()
        moviesJob?.cancel()
        seriesJob?.cancel()
        vodDetailJob?.cancel()
        seriesDetailJob?.cancel()
        homeRowsJob?.cancel()
        liveLoadedFor = null
        moviesLoadedFor = null
        seriesLoadedFor = null
        primarySession = null
        live.value = SectionState()
        movies.value = SectionState()
        series.value = SectionState()
        seriesDetail.value = SeriesDetailState()
        vodDetail.value = null
        homeRows.value = HomeRows()
        liveQuery.value = ""
        moviesQuery.value = ""
        seriesQuery.value = ""
        searchQuery.value = ""
    }

    private fun sessionOf(
        fallback: Session,
        accountKey: String,
    ): Session = knownSessions[accountKey] ?: fallback

    private fun registerOrigin(
        kind: String,
        displayedId: String,
        session: Session,
        originalId: String,
    ) {
        originIndex["$kind:$displayedId"] = Origin(session, originalId)
    }

    /** Traduz (kind, id exibido) pra conta/id verdadeiros. */
    private fun originOf(
        fallback: Session,
        kind: String,
        displayedId: String,
    ): Origin = originIndex["$kind:$displayedId"] ?: Origin(fallback, displayedId)

    /** Segunda lista efetiva pra mesclar (ligada, presente e diferente da principal). */
    private fun effectiveSecond(primary: Session): Session? {
        if (!secondListEnabledState.value) return null
        val second = secondSessionState.value ?: return null
        return second.takeIf { it.accountKey != primary.accountKey }
    }

    private fun effectiveKey(primary: Session): String {
        val second = effectiveSecond(primary)
        return if (second == null) key(primary) else "${key(primary)}+${key(second)}"
    }

    private fun reloadAllSections() {
        val primary = primarySession ?: return
        liveLoadedFor = null
        moviesLoadedFor = null
        seriesLoadedFor = null
        loadLive(primary)
        loadMovies(primary)
        loadSeries(primary)
    }

    /**
     * Liga/desliga a SEGUNDA LISTA (v2.3). Como a UI ativa:
     * 1) cliente escolhe outra conta salva e a tela autentica
     *    (connectStalker, importM3u, repo.authenticate) ou chama
     *    [restoreSecondList] pra reusar a escolha guardada;
     * 2) `setSecondList(sessao)` mescla os catálogos na hora — cada item
     *    carrega accountKey/originalId da conta de origem e reprodução,
     *    favorito e continuar usam a conta certa sozinhos;
     * 3) `setSecondList(null)` volta pra lista única.
     * A escolha fica persistida (secondAccountKey + secondListEnabled).
     */
    fun setSecondList(session: Session?) {
        secondSessionState.value = session
        if (session != null) knownSessions[session.accountKey] = session
        viewModelScope.launch {
            runCatching {
                xpro.settings.setSecondAccountKey(session?.accountKey)
                xpro.settings.setSecondListEnabled(session != null)
            }
        }
        secondListEnabledState.value = session != null
        reloadAllSections()
    }

    /** Autentica uma conta salva e a liga como SEGUNDA lista (mescla na hora). */
    suspend fun connectSecondAccount(account: com.streamplayer.core.SavedAccount): Result<Session> =
        repo.authenticate(account.host, account.user, account.pass).onSuccess { setSecondList(it) }

    /** Liga/desliga a mescla mantendo a segunda conta escolhida. */
    fun setSecondListEnabled(enabled: Boolean) {
        secondListEnabledState.value = enabled
        viewModelScope.launch { runCatching { xpro.settings.setSecondListEnabled(enabled) } }
        reloadAllSections()
    }

    /**
     * Restaura a segunda lista guardada (após o cliente entrar na
     * principal — SEM auto-login: só roda quando a UI chama). Autentica a
     * conta salva escolhida e liga a mescla. Null = nada guardado/falhou.
     */
    suspend fun restoreSecondList(): Session? {
        val enabled = runCatching { xpro.settings.secondListEnabled.first() }.getOrDefault(false)
        val accountKey = runCatching { xpro.settings.secondAccountKey.first() }.getOrNull() ?: return null
        if (!enabled) return null
        val account =
            runCatching { db.accounts().all() }
                .getOrDefault(emptyList())
                .firstOrNull { "${it.host}|${it.user}" == accountKey } ?: return null
        val session = repo.authenticate(account.host, account.user, account.pass).getOrNull() ?: return null
        secondSessionState.value = session
        knownSessions[session.accountKey] = session
        secondListEnabledState.value = true
        reloadAllSections()
        return session
    }

    // ---------- v2.3: conectar Stalker / M3U genérico ----------

    /** Conecta num portal Stalker (portal + MAC). Sucesso = sessão pronta pro catálogo. */
    suspend fun connectStalker(
        portalUrl: String,
        mac: String,
    ): Result<Session> = repo.authenticateStalker(portalUrl, mac).onSuccess { onConnected(it) }

    /** Conecta numa playlist M3U genérica por link (sem credencial Xtream). */
    suspend fun importM3uUrl(playlistUrl: String): Result<Session> = repo.authenticateM3uUrl(playlistUrl).onSuccess { onConnected(it) }

    /** Importa playlist M3U de texto colado pelo cliente. */
    suspend fun importM3uText(text: String): Result<Session> = repo.importM3uText(text).onSuccess { onConnected(it) }

    /**
     * Importa playlist M3U de ARQUIVO: a UI abre o seletor (SAF) e passa a
     * Uri resolvida; aqui o texto é lido e importado como conta/fonte.
     * Assinatura: `suspend fun importM3uFile(uri: android.net.Uri): Result<Session>`
     */
    suspend fun importM3uFile(uri: android.net.Uri): Result<Session> {
        val text =
            withContext(Dispatchers.IO) {
                runCatching {
                    getApplication<Application>()
                        .contentResolver
                        .openInputStream(uri)
                        ?.bufferedReader()
                        ?.use { it.readText() }
                }.getOrNull()
            } ?: return Result.failure(
                com.streamplayer.app.integrations.CleanMessageException(
                    "Não consegui abrir esse arquivo. Escolha o arquivo .m3u da lista.",
                ),
            )
        return importM3uText(text)
    }

    /** Conta salva correspondente a uma sessão (pra UI persistir a fonte nova). */
    fun savedAccountOf(
        session: Session,
        name: String,
    ): SavedAccount = SavedAccount(session.host, session.user, session.pass, name.ifBlank { session.user })

    // ---------- v2.3: sincronização entre aparelhos ----------

    /**
     * Sincroniza agora com o código guardado (se ligado). Falha graciosa
     * enquanto a regra /sync não libera no Firebase: relatório com
     * mensagem clara, sem crash.
     */
    suspend fun syncNow(): com.streamplayer.app.integrations.SyncManager.SyncReport {
        val enabled = runCatching { xpro.settings.syncEnabled.first() }.getOrDefault(false)
        val code = runCatching { xpro.settings.syncCode.first() }.getOrNull()
        if (!enabled || code.isNullOrBlank()) {
            return com.streamplayer.app.integrations.SyncManager.SyncReport(
                false,
                "Sincronização desligada. Ligue nas configurações e use o mesmo código nos seus aparelhos.",
            )
        }
        return com.streamplayer.app.integrations
            .SyncManager(db, xpro.settings)
            .syncNow(code)
    }

    /** Liga/desliga o sync e guarda o código (gera um novo se vier vazio ao ligar). */
    suspend fun setSyncEnabled(
        enabled: Boolean,
        code: String? = null,
    ): String? {
        val current = runCatching { xpro.settings.syncCode.first() }.getOrNull()
        val effective =
            when {
                !code.isNullOrBlank() ->
                    com.streamplayer.app.integrations.SyncManager
                        .normalizeCode(code)
                !current.isNullOrBlank() -> current
                enabled ->
                    com.streamplayer.app.integrations.SyncManager
                        .generateCode()
                else -> null
            }
        xpro.settings.setSyncCode(effective)
        xpro.settings.setSyncEnabled(enabled)
        if (enabled) scheduleSync()
        return effective
    }

    /** Sync automático com debounce após favorito/continuar (silencioso). */
    private fun scheduleSync() {
        syncJob?.cancel()
        syncJob =
            viewModelScope.launch {
                delay(SYNC_DEBOUNCE_MS)
                runCatching { syncNow() }
            }
    }

    private fun key(s: Session) = accountKeyOf(s.host, s.user)

    /**
     * Filtros de visibilidade das listas (fora da main thread — catálogos
     * grandes não podem travar a tela):
     * - conteúdo adulto (configuração "ocultar adulto", ligada por padrão);
     * - categorias que o usuário escondeu em "Gerenciar categorias".
     */
    private suspend fun <T> applyAdultFilter(
        section: String,
        cats: List<CategoryDto>,
        items: List<T>,
        catIdOf: (T) -> String?,
    ): Pair<List<CategoryDto>, List<T>> {
        val hideAdult = runCatching { xpro.settings.adultHidden.first() }.getOrDefault(true)
        val userHidden =
            runCatching { xpro.settings.hiddenCategories.first() }
                .getOrDefault(emptySet())
                .filter { it.startsWith("$section:") }
                // Aceita o id cru e o id com etiqueta da mescla (tag|id):
                // ocultar categoria com duas listas tem que valer igual.
                .flatMap {
                    val raw = it.substringAfter(':')
                    listOf(raw, raw.substringAfterLast('|'))
                }.toSet()
        return withContext(Dispatchers.Default) {
            val hiddenIds =
                buildSet {
                    if (hideAdult) {
                        addAll(cats.filter { StreamClassifier.isAdultLabel(it.categoryName) }.map { it.categoryId })
                    }
                    addAll(userHidden)
                }
            if (hiddenIds.isEmpty()) {
                cats to items
            } else {
                cats.filterNot { it.categoryId in hiddenIds } to
                    items.filterNot { catIdOf(it) in hiddenIds }
            }
        }
    }

    /** "Atualizar listas ao abrir" ligado = ignora o cache da sessão e recarrega. */
    private suspend fun shouldSkipCache(
        loadedFor: String?,
        s: Session,
    ): Boolean {
        if (loadedFor != effectiveKey(s)) return false
        val refresh = runCatching { xpro.settings.refreshOnOpen.first() }.getOrDefault(true)
        return !refresh
    }

    /**
     * Pré-busca das primeiras capas no bucket real do cartão da grade DESTE
     * aparelho (v2.9: largura calculada da tela/densidade, sem 294px fixo —
     * a grade depois acompanha a rolagem pela PosterGrid).
     */
    private fun prefetchCovers(urls: List<String?>) {
        val app = getApplication<Application>()
        val config = app.resources.configuration
        val density = app.resources.displayMetrics.density
        val wide = !(config.screenHeightDp > config.screenWidthDp && config.screenWidthDp < STACKED_PORTRAIT_MAX_DP)
        val paneDp = if (wide) (config.screenWidthDp * GRID_PANE_FRACTION).toInt() else config.screenWidthDp
        val columns = CoverSizing.posterGridColumns(config.screenWidthDp, wide)
        val coverPx = CoverSizing.gridCardImageWidthPx(paneDp, columns, density)
        CoverPrefetch.prefetch(
            app,
            urls.filterNotNull().filter { it.isNotEmpty() }.take(PREFETCH_COUNT),
            coverPx,
        )
    }

    // ---------- v2.3: marcação de origem e mescla das duas listas ----------

    private fun tagOf(session: Session): String = repo.stableId(session.accountKey).toString()

    private fun tagCategory(
        cat: CategoryDto,
        session: Session,
        merged: Boolean,
    ): CategoryDto =
        cat.copy(
            categoryId = if (merged) "${tagOf(session)}|${cat.categoryId}" else cat.categoryId,
            accountKey = session.accountKey,
        )

    private fun tagLive(
        item: LiveStreamDto,
        session: Session,
        merged: Boolean,
    ): LiveStreamDto =
        item.copy(
            streamId = if (merged) repo.stableId("${session.accountKey}|live|${item.sourceId}") else item.streamId,
            categoryId = if (merged && item.categoryId != null) "${tagOf(session)}|${item.categoryId}" else item.categoryId,
            accountKey = session.accountKey,
            originalId = item.sourceId,
        )

    private fun tagMovie(
        item: VodStreamDto,
        session: Session,
        merged: Boolean,
    ): VodStreamDto =
        item.copy(
            streamId = if (merged) repo.stableId("${session.accountKey}|movie|${item.sourceId}") else item.streamId,
            categoryId = if (merged && item.categoryId != null) "${tagOf(session)}|${item.categoryId}" else item.categoryId,
            accountKey = session.accountKey,
            originalId = item.sourceId,
        )

    private fun tagSeries(
        item: SeriesItemDto,
        session: Session,
        merged: Boolean,
    ): SeriesItemDto =
        item.copy(
            seriesId = if (merged) repo.stableId("${session.accountKey}|series|${item.sourceId}") else item.seriesId,
            categoryId = if (merged && item.categoryId != null) "${tagOf(session)}|${item.categoryId}" else item.categoryId,
            accountKey = session.accountKey,
            originalId = item.sourceId,
        )

    /** Filtra (adulto/ocultos) e marca a origem de uma seção de UMA conta. */
    private suspend fun <T> prepareSection(
        session: Session,
        section: String,
        cats: List<CategoryDto>,
        items: List<T>,
        catIdOf: (T) -> String?,
        tagItem: (T, Session, Boolean) -> T,
        merged: Boolean,
    ): Pair<List<CategoryDto>, List<T>> {
        val (fc, fi) = applyAdultFilter(section, cats, items, catIdOf)
        return withContext(Dispatchers.Default) {
            fc.map { tagCategory(it, session, merged) } to fi.map { tagItem(it, session, merged) }
        }
    }

    /**
     * Registra a origem de TODOS os itens da seção. Fora da main thread
     * (v2.5): catálogo grande são dezenas de milhares de itens e este laço
     * roda 6× na abertura (cache + rede × 3 seções) — na main, somava
     * centenas de ms ao travamento da Home.
     */
    private suspend fun <T> registerOrigins(
        kind: String,
        items: List<T>,
        displayedIdOf: (T) -> String,
        originalIdOf: (T) -> String,
        accountKeyOf: (T) -> String,
    ) {
        withContext(Dispatchers.Default) {
            for (item in items) {
                val session = knownSessions[accountKeyOf(item)] ?: continue
                registerOrigin(kind, displayedIdOf(item), session, originalIdOf(item))
            }
        }
    }

    /**
     * Mostra o cache (arquivo) na hora — das DUAS listas quando mesclado;
     * devolve true se já exibiu algo. PROTEGIDO (v2.2): qualquer falha do
     * cache vira "sem cache" e a rede assume — cache nunca derruba a
     * abertura. Catálogo progressivo: cache primeiro, rede depois.
     */
    @Suppress("LongParameterList") // helper interno genérico
    private suspend inline fun <reified T> showCache(
        s: Session,
        catsSection: String,
        itemsSection: String,
        state: MutableStateFlow<SectionState<T>>,
        noinline catIdOf: (T) -> String?,
        section: String,
        kind: String,
        noinline tagItem: (T, Session, Boolean) -> T,
        noinline displayedIdOf: (T) -> String,
        noinline originalIdOf: (T) -> String,
        noinline accountKeyOf: (T) -> String,
        noinline postProcess: suspend (List<T>) -> List<T> = { it },
        preserveCategory: Boolean = false,
    ): Boolean =
        runCatching {
            val second = effectiveSecond(s)
            val merged = second != null

            val cachedOf: suspend (Session) -> Pair<List<CategoryDto>, List<T>> = { session ->
                val cats = repo.cachedCategories(key(session), catsSection)
                val items = repo.cachedList<T>(key(session), itemsSection)
                if (items.isEmpty() && cats.isEmpty()) {
                    emptyList<CategoryDto>() to emptyList()
                } else {
                    prepareSection(session, section, cats, items, catIdOf, tagItem, merged)
                }
            }
            val (primaryCats, primaryItems) = cachedOf(s)
            val (secondCats, secondItems) =
                if (second != null) cachedOf(second) else emptyList<CategoryDto>() to emptyList()
            val cats = primaryCats + secondCats
            val items = postProcess(primaryItems + secondItems)
            if (items.isEmpty() && cats.isEmpty()) return@runCatching false
            registerOrigins(kind, items, displayedIdOf, originalIdOf, accountKeyOf)
            // Voltar do detalhe recarrega a grade: a categoria escolhida
            // continua selecionada (só some se ela não existir mais).
            val keptCategory =
                state.value.selectedCategory?.takeIf { preserveCategory && cats.any { c -> c.categoryId == it } }
            state.value =
                SectionState(loading = false, categories = cats, items = items, selectedCategory = keptCategory)
            true
        }.getOrElse { if (it is CancellationException) throw it else false }

    /** Ordem personalizada dos canais (channelOrder) sobre a lista ao vivo. */
    private suspend fun applyChannelOrder(items: List<LiveStreamDto>): List<LiveStreamDto> {
        val order = runCatching { xpro.settings.channelOrder.first() }.getOrDefault(emptyList())
        if (order.isEmpty() || items.isEmpty()) return items
        val position = order.withIndex().associate { (index, id) -> id to index }
        return withContext(Dispatchers.Default) {
            items.sortedBy { item ->
                position[item.sourceId.toString()] ?: position[item.streamId.toString()] ?: Int.MAX_VALUE
            }
        }
    }

    /**
     * Busca uma seção na rede (principal + segunda quando mesclado, em
     * paralelo), filtrada e com origem marcada. Segunda lista fora do ar
     * NÃO derruba a principal: entra vazia e a principal segue.
     */
    private suspend fun <T> fetchSection(
        primary: Session,
        section: String,
        catIdOf: (T) -> String?,
        tagItem: (T, Session, Boolean) -> T,
        fetchCats: suspend (Session) -> List<CategoryDto>,
        fetchItems: suspend (Session) -> List<T>,
    ): Pair<List<CategoryDto>, List<T>> =
        kotlinx.coroutines.coroutineScope {
            val second = effectiveSecond(primary)
            val merged = second != null
            val primaryCatsDef = async { fetchCats(primary) }
            val primaryItemsDef = async { fetchItems(primary) }
            val secondCatsDef = second?.let { async { runCatching { fetchCats(it) }.getOrDefault(emptyList()) } }
            val secondItemsDef = second?.let { async { runCatching { fetchItems(it) }.getOrDefault(emptyList<T>()) } }
            val primaryPair =
                prepareSection(primary, section, primaryCatsDef.await(), primaryItemsDef.await(), catIdOf, tagItem, merged)
            if (second == null) {
                primaryPair
            } else {
                val secondPair =
                    prepareSection(
                        second,
                        section,
                        secondCatsDef?.await() ?: emptyList(),
                        secondItemsDef?.await() ?: emptyList(),
                        catIdOf,
                        tagItem,
                        merged,
                    )
                (primaryPair.first + secondPair.first) to (primaryPair.second + secondPair.second)
            }
        }

    // ---------- Home: fileiras numa computação só (desempenho v2.2) ----------

    /**
     * Deriva TODAS as fileiras da Home de uma vez, fora da main thread:
     * nota parseada uma vez por item, uma ordenação por seção reaproveitada
     * (herói/Top 10/Para você/Em alta), limpeza de título só nos itens
     * exibidos. Antes eram 5 derivações separadas remapeando o catálogo
     * inteiro a cada emissão (cache → rede) — jank na tela inicial.
     */
    private fun refreshHomeRows() {
        homeRowsJob?.cancel()
        val movieItems = movies.value.items
        val seriesItems = series.value.items
        val liveItems = live.value.items
        val liveCats = live.value.categories
        homeRowsJob =
            viewModelScope.launch(Dispatchers.Default) {
                val moviesByRating =
                    movieItems
                        .map { it to (it.rating?.toDoubleOrNull() ?: 0.0) }
                        .sortedByDescending { it.second }
                val seriesByRating =
                    seriesItems
                        .map { it to (it.rating?.toDoubleOrNull() ?: 0.0) }
                        .sortedByDescending { it.second }
                val heroes =
                    (
                        moviesByRating
                            .filter { !it.first.streamIcon.isNullOrEmpty() }
                            .take(HERO_PER_KIND)
                            .map {
                                HomeHeroItem(
                                    TitleCleaner.clean(it.first.name),
                                    it.first.streamIcon,
                                    "movie",
                                    it.first.streamId.toString(),
                                    "Filme em destaque",
                                    accountKey = it.first.accountKey,
                                    originalId = it.first.sourceId.toString(),
                                )
                            } +
                            seriesByRating
                                .filter { !it.first.cover.isNullOrEmpty() }
                                .take(HERO_PER_KIND)
                                .map {
                                    HomeHeroItem(
                                        TitleCleaner.clean(it.first.name),
                                        it.first.cover,
                                        "series",
                                        it.first.seriesId.toString(),
                                        "Série em destaque",
                                        it.first.plot?.take(HERO_PLOT_CHARS) ?: "",
                                        it.first.accountKey,
                                        it.first.sourceId.toString(),
                                    )
                                }
                    ).take(HERO_TOTAL)
                // Top combinado (filmes+séries) por nota: funde as duas listas
                // já ordenadas e pega só o necessário pras duas fileiras.
                val combinedTop = mergeTopByRating(moviesByRating, seriesByRating, COMBINED_TOP)
                val sportCatIds =
                    liveCats
                        .filter { c ->
                            val n = c.categoryName.lowercase()
                            listOf("futebol", "esporte", "sport", "soccer", "football", "futsal").any { n.contains(it) }
                        }.map { it.categoryId }
                        .toSet()
                homeRows.value =
                    HomeRows(
                        heroes = heroes,
                        top10 = combinedTop.take(TOP_SIZE),
                        paraVoce = combinedTop.drop(PARA_VOCE_SKIP).take(ROW_SIZE),
                        emAlta =
                            moviesByRating
                                .drop(TOP_SIZE)
                                .take(ROW_SIZE)
                                .map { movieRow(it.first) },
                        recentes =
                            movieItems
                                .map { it to (it.added?.toLongOrNull() ?: 0L) }
                                .sortedByDescending { it.second }
                                .take(ROW_SIZE)
                                .map { movieRow(it.first) },
                        filmes = movieItems.take(ROW_SIZE).map { movieRow(it) },
                        series = seriesItems.take(ROW_SIZE).map { seriesRow(it) },
                        canais = liveItems.take(ROW_SIZE),
                        jogosDoDia = liveItems.filter { it.categoryId in sportCatIds }.take(GAMES_SIZE),
                    )
            }
    }

    private fun movieRow(movie: VodStreamDto): HomeRowItem =
        HomeRowItem(
            TitleCleaner.clean(movie.name),
            movie.streamIcon,
            "movie",
            movie.streamId.toString(),
            movie.accountKey,
            movie.sourceId.toString(),
        )

    private fun seriesRow(show: SeriesItemDto): HomeRowItem =
        HomeRowItem(
            TitleCleaner.clean(show.name),
            show.cover,
            "series",
            show.seriesId.toString(),
            show.accountKey,
            show.sourceId.toString(),
        )

    /** Funde filmes e séries já ordenados por nota, pegando os [limit] primeiros. */
    private fun mergeTopByRating(
        moviesByRating: List<Pair<VodStreamDto, Double>>,
        seriesByRating: List<Pair<SeriesItemDto, Double>>,
        limit: Int,
    ): List<HomeRowItem> {
        val out = mutableListOf<HomeRowItem>()
        var m = 0
        var s = 0
        while (out.size < limit && (m < moviesByRating.size || s < seriesByRating.size)) {
            val movieRating = moviesByRating.getOrNull(m)?.second ?: Double.NEGATIVE_INFINITY
            val seriesRating = seriesByRating.getOrNull(s)?.second ?: Double.NEGATIVE_INFINITY
            if (movieRating >= seriesRating) {
                out += movieRow(moviesByRating[m].first)
                m++
            } else {
                out += seriesRow(seriesByRating[s].first)
                s++
            }
        }
        return out
    }

    // ---------- Ao vivo ----------

    /** Canais ocultos pelo usuário ("ch:<id>") + ordem personalizada. */
    private suspend fun finishLive(items: List<LiveStreamDto>): List<LiveStreamDto> {
        val hiddenCh = runCatching { xpro.settings.hiddenCategories.first() }.getOrDefault(emptySet())
        val visible =
            if (hiddenCh.isEmpty()) {
                items
            } else {
                withContext(Dispatchers.Default) {
                    items.filterNot { "ch:${it.sourceId}" in hiddenCh || "ch:${it.streamId}" in hiddenCh }
                }
            }
        return applyChannelOrder(visible)
    }

    fun loadLive(s: Session) {
        onConnected(s)
        liveJob?.cancel()
        liveJob =
            viewModelScope.launch {
                if (live.value.items.isNotEmpty() && shouldSkipCache(liveLoadedFor, s)) return@launch
                // Mesmo catálogo (voltar do detalhe/atualizar): mantém a
                // categoria selecionada. Catálogo novo: seleção zera.
                val preserveCategory = liveLoadedFor == effectiveKey(s)
                liveLoadedFor = effectiveKey(s)
                // OFFLINE-FIRST progressivo: cache (das duas listas) na hora,
                // rede atualiza atrás — sem espera longa em tela nenhuma.
                val hadCache =
                    showCache(
                        s,
                        "live_cats",
                        "live_items",
                        live,
                        { it.categoryId },
                        "live",
                        "live",
                        ::tagLive,
                        { it.streamId.toString() },
                        { it.sourceId.toString() },
                        { it.accountKey },
                        postProcess = { finishLive(it) },
                        preserveCategory = preserveCategory,
                    )
                if (hadCache) refreshHomeRows()
                if (!hadCache) live.value = live.value.copy(loading = true, error = null)
                runCatching {
                    val (fc, fi0) =
                        fetchSection<LiveStreamDto>(s, "live", { it.categoryId }, ::tagLive, { repo.liveCategories(it) }, { repo.liveStreams(it) })
                    val fi = finishLive(fi0)
                    registerOrigins("live", fi, { it.streamId.toString() }, { it.sourceId.toString() }, { it.accountKey })
                    val keptCategory =
                        live.value.selectedCategory?.takeIf { preserveCategory && fc.any { c -> c.categoryId == it } }
                    live.value =
                        SectionState(loading = false, categories = fc, items = fi, selectedCategory = keptCategory)
                    refreshHomeRows()
                    prefetchCovers(fi.take(PREFETCH_COUNT).map { it.streamIcon })
                }.onFailure {
                    if (it is CancellationException) throw it
                    if (!hadCache) {
                        // Falhou sem cache: item da conta anterior não fica
                        // na tela fingindo ser desta lista.
                        live.value =
                            (if (preserveCategory) live.value else SectionState()).copy(
                                loading = false,
                                error =
                                    com.streamplayer.app.integrations.UserErrors
                                        .friendly(it, "carregar canais"),
                            )
                    }
                }
            }
    }

    fun selectLiveCategory(id: String?) {
        CrashCapture.trace("Seleção", "Categoria Ao Vivo: " + (id ?: "Todas"))
        live.value = live.value.copy(selectedCategory = id)
    }

    // Cache do guia por canal+dia (v41: 15 min) — a grade de 7 dias não
    // refaz a rede ao paginar/trocar de dia e voltar.

    /**
     * Programas de um canal num dia do Guia (0=hoje … 6), igual ao v41:
     * get_short_epg com limite 60, filtrado pelo dia, ordenado, com o acerto
     * de hora aplicado. Sem guia no painel = lista vazia ("Sem guia").
     */
    suspend fun epgDay(
        s: Session,
        channel: LiveStreamDto,
        dayOffset: Int,
    ): List<ShortEpgResponse.ShortEpgItem> {
        val cacheKey = "${channel.accountKey}:${channel.sourceId}|$dayOffset"
        val cached = synchronized(epgDayCache) { epgDayCache[cacheKey] }
        if (cached != null && System.currentTimeMillis() - cached.first < EPG_CACHE_MS) {
            return cached.second
        }
        val items = repo.shortEpg(sessionOf(s, channel.accountKey), channel.sourceId.toString(), limit = EPG_DAY_LIMIT)
        val shifted =
            if (epgShiftSec == 0L) {
                items
            } else {
                items.map {
                    it.copy(
                        startTimestamp = it.startTimestamp + epgShiftSec,
                        stopTimestamp = it.stopTimestamp + epgShiftSec,
                    )
                }
            }
        val dayStartSec = startOfDayMs(dayOffset) / MILLIS_PER_SECOND
        val dayEndSec = dayStartSec + SECONDS_PER_DAY
        val ofDay =
            shifted
                .filter { it.stopTimestamp > dayStartSec && it.startTimestamp < dayEndSec }
                .sortedBy { it.startTimestamp }
        synchronized(epgDayCache) { epgDayCache[cacheKey] = System.currentTimeMillis() to ofDay }
        return ofDay
    }

    /** Início do dia (00:00 local) + [dayOffset] dias, em ms — wpDayStart do v41. */
    private fun startOfDayMs(dayOffset: Int): Long {
        val cal = java.util.Calendar.getInstance()
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0)
        cal.set(java.util.Calendar.MINUTE, 0)
        cal.set(java.util.Calendar.SECOND, 0)
        cal.set(java.util.Calendar.MILLISECOND, 0)
        cal.add(java.util.Calendar.DAY_OF_YEAR, dayOffset)
        return cal.timeInMillis
    }

    /** EPG agora/seguinte com o ACERTO DE HORA das Configurações aplicado aos horários. */
    suspend fun epgNowNext(
        s: Session,
        channel: LiveStreamDto,
    ): List<ShortEpgResponse.ShortEpgItem> {
        val items = repo.shortEpg(sessionOf(s, channel.accountKey), channel.sourceId.toString(), limit = 6)
        if (epgShiftSec == 0L) return items
        return items.map {
            it.copy(
                startTimestamp = it.startTimestamp + epgShiftSec,
                stopTimestamp = it.stopTimestamp + epgShiftSec,
            )
        }
    }

    // ---------- Filmes ----------
    fun loadMovies(s: Session) {
        onConnected(s)
        moviesJob?.cancel()
        moviesJob =
            viewModelScope.launch {
                if (movies.value.items.isNotEmpty() && shouldSkipCache(moviesLoadedFor, s)) return@launch
                // Mesmo catálogo (voltar do detalhe/atualizar): mantém a
                // categoria selecionada. Catálogo novo: seleção zera.
                val preserveCategory = moviesLoadedFor == effectiveKey(s)
                moviesLoadedFor = effectiveKey(s)
                val hadCache =
                    showCache(
                        s,
                        "movie_cats",
                        "movie_items",
                        movies,
                        { it.categoryId },
                        "movie",
                        "movie",
                        ::tagMovie,
                        { it.streamId.toString() },
                        { it.sourceId.toString() },
                        { it.accountKey },
                        preserveCategory = preserveCategory,
                    )
                if (hadCache) refreshHomeRows()
                if (!hadCache) movies.value = movies.value.copy(loading = true, error = null)
                runCatching {
                    val (fc, fi) =
                        fetchSection<VodStreamDto>(s, "movie", { it.categoryId }, ::tagMovie, { repo.vodCategories(it) }, { repo.vodStreams(it) })
                    registerOrigins("movie", fi, { it.streamId.toString() }, { it.sourceId.toString() }, { it.accountKey })
                    val keptCategory =
                        movies.value.selectedCategory?.takeIf { preserveCategory && fc.any { c -> c.categoryId == it } }
                    movies.value =
                        SectionState(loading = false, categories = fc, items = fi, selectedCategory = keptCategory)
                    refreshHomeRows()
                    prefetchCovers(fi.take(PREFETCH_COUNT).map { it.streamIcon })
                }.onFailure {
                    if (it is CancellationException) throw it
                    if (!hadCache) {
                        // Falhou sem cache: item da conta anterior não fica
                        // na tela fingindo ser desta lista.
                        movies.value =
                            (if (preserveCategory) movies.value else SectionState()).copy(
                                loading = false,
                                error =
                                    com.streamplayer.app.integrations.UserErrors
                                        .friendly(it, "carregar filmes"),
                            )
                    }
                }
            }
    }

    fun selectMovieCategory(id: String?) {
        CrashCapture.trace("Seleção", "Categoria Filmes: " + (id ?: "Todas"))
        movies.value = movies.value.copy(selectedCategory = id)
    }

    fun loadVodDetail(
        s: Session,
        vodId: String,
    ) {
        val origin = originOf(s, "movie", vodId)
        // Detalhe do filme anterior nunca aparece neste: limpa e cancela
        // a busca velha (resposta atrasada não sobrescreve a atual).
        vodDetail.value = null
        vodDetailJob?.cancel()
        vodDetailJob =
            viewModelScope.launch {
                vodDetail.value =
                    runCatching { repo.vodInfo(origin.session, origin.originalId) }
                        .getOrElse { if (it is CancellationException) throw it else null }
            }
    }

    /**
     * URL pronta SEM rede (zap rápido): Xtream/M3U/cmd direto resolvem na
     * hora, sempre da conta de origem do item. Vazia = o portal Stalker
     * exige create_link; use [resolveLivePlayUrl] antes de tocar.
     */
    fun livePlayUrl(
        s: Session,
        channel: LiveStreamDto,
    ): String = repo.directPlayUrl(sessionOf(s, channel.accountKey), "live", channel.sourceId.toString(), liveExtension) ?: ""

    /** URL de reprodução garantida (create_link do Stalker quando precisa). */
    suspend fun resolveLivePlayUrl(
        s: Session,
        channel: LiveStreamDto,
    ): String? = repo.resolvePlayUrl(sessionOf(s, channel.accountKey), "live", channel.sourceId.toString(), liveExtension)

    fun moviePlayUrl(
        s: Session,
        vod: VodStreamDto,
    ): String =
        repo.directPlayUrl(
            sessionOf(s, vod.accountKey),
            "movie",
            vod.sourceId.toString(),
            containerExtension = vod.containerExtension,
        ) ?: ""

    suspend fun resolveMoviePlayUrl(
        s: Session,
        vod: VodStreamDto,
    ): String? =
        repo.resolvePlayUrl(
            sessionOf(s, vod.accountKey),
            "movie",
            vod.sourceId.toString(),
            containerExtension = vod.containerExtension,
        )

    fun moviePlayUrl(
        s: Session,
        vodId: String,
        detail: VodInfoResponse?,
    ): String {
        val origin = originOf(s, "movie", vodId)
        val ext = detail?.movieData?.containerExtension
        return repo.directPlayUrl(origin.session, "movie", origin.originalId, containerExtension = ext) ?: ""
    }

    suspend fun resolveMoviePlayUrl(
        s: Session,
        vodId: String,
        detail: VodInfoResponse?,
    ): String? {
        val origin = originOf(s, "movie", vodId)
        // Detalhe ainda não chegou: busca a extensão real em vez de chutar mp4.
        val ext =
            detail?.movieData?.containerExtension
                ?: runCatching {
                    repo.vodInfo(origin.session, origin.originalId)?.movieData?.containerExtension
                }.getOrNull()
        return repo.resolvePlayUrl(
            origin.session,
            "movie",
            origin.originalId,
            containerExtension = ext,
        )
    }

    /**
     * URL pra tocar um favorito/continuar guardado (a conta de origem é a
     * do próprio registro). Null/vazia = usar [resolveFavoritePlayUrl].
     */
    fun favoritePlayUrl(
        s: Session,
        accountKey: String,
        kind: String,
        itemId: String,
    ): String {
        val session = sessionOf(s, accountKey)
        val playKind = if (kind == "series") "episode" else kind
        return repo.directPlayUrl(session, playKind, itemId, liveExtension) ?: ""
    }

    /**
     * URL do "continuar assistindo" com a extensão REAL do arquivo
     * (mkv não vira mp4): busca o detalhe na conta de origem quando a
     * URL direta ainda não está registrada.
     */
    suspend fun resolveResumePlayUrl(
        s: Session,
        accountKey: String,
        kind: String,
        itemId: String,
        seriesId: String?,
    ): String? {
        // Episódio do cache guarda a URL como id: ela já é a URL pronta.
        if (itemId.startsWith("http")) return itemId
        val session = sessionOf(s, accountKey)
        val ext =
            runCatching {
                when (kind) {
                    "movie" -> repo.vodInfo(session, itemId)?.movieData?.containerExtension
                    "episode" ->
                        seriesId?.let { sid ->
                            repo
                                .fetchSeriesInfo(session, sid)
                                ?.episodes
                                ?.values
                                ?.flatten()
                                ?.firstOrNull { it.sourceId == itemId }
                                ?.containerExtension
                        }
                    else -> null
                }
            }.getOrNull()
        return repo.resolvePlayUrl(session, kind, itemId, liveExtension, containerExtension = ext)
    }

    suspend fun resolveFavoritePlayUrl(
        s: Session,
        accountKey: String,
        kind: String,
        itemId: String,
    ): String? {
        val session = sessionOf(s, accountKey)
        val playKind = if (kind == "series") "episode" else kind
        return repo.resolvePlayUrl(session, playKind, itemId, liveExtension)
    }

    // ---------- Séries ----------
    fun loadSeries(s: Session) {
        onConnected(s)
        seriesJob?.cancel()
        seriesJob =
            viewModelScope.launch {
                if (series.value.items.isNotEmpty() && shouldSkipCache(seriesLoadedFor, s)) return@launch
                // Mesmo catálogo (voltar do detalhe/atualizar): mantém a
                // categoria selecionada. Catálogo novo: seleção zera.
                val preserveCategory = seriesLoadedFor == effectiveKey(s)
                seriesLoadedFor = effectiveKey(s)
                val hadCache =
                    showCache(
                        s,
                        "series_cats",
                        "series_items",
                        series,
                        { it.categoryId },
                        "series",
                        "series",
                        ::tagSeries,
                        { it.seriesId.toString() },
                        { it.sourceId.toString() },
                        { it.accountKey },
                        preserveCategory = preserveCategory,
                    )
                if (hadCache) refreshHomeRows()
                if (!hadCache) series.value = series.value.copy(loading = true, error = null)
                runCatching {
                    val (fc, fi) =
                        fetchSection<SeriesItemDto>(s, "series", { it.categoryId }, ::tagSeries, { repo.seriesCategories(it) }, { repo.seriesList(it) })
                    registerOrigins("series", fi, { it.seriesId.toString() }, { it.sourceId.toString() }, { it.accountKey })
                    val keptCategory =
                        series.value.selectedCategory?.takeIf { preserveCategory && fc.any { c -> c.categoryId == it } }
                    series.value =
                        SectionState(loading = false, categories = fc, items = fi, selectedCategory = keptCategory)
                    refreshHomeRows()
                    prefetchCovers(fi.take(PREFETCH_COUNT).map { it.cover })
                }.onFailure {
                    if (it is CancellationException) throw it
                    if (!hadCache) {
                        // Falhou sem cache: item da conta anterior não fica
                        // na tela fingindo ser desta lista.
                        series.value =
                            (if (preserveCategory) series.value else SectionState()).copy(
                                loading = false,
                                error =
                                    com.streamplayer.app.integrations.UserErrors
                                        .friendly(it, "carregar séries"),
                            )
                    }
                }
            }
    }

    fun selectSeriesCategory(id: String?) {
        CrashCapture.trace("Seleção", "Categoria Séries: " + (id ?: "Todas"))
        series.value = series.value.copy(selectedCategory = id)
    }

    /**
     * Detalhe da série: mostra o CACHE na hora (episódios rápidos) e atualiza
     * do servidor em seguida.
     */
    fun openSeries(
        s: Session,
        seriesId: String,
    ) {
        val origin = originOf(s, "series", seriesId)
        val session = origin.session
        val originalSeriesId = origin.originalId
        seriesDetail.value = SeriesDetailState(loading = true)
        seriesDetailJob?.cancel()
        seriesDetailJob =
            viewModelScope.launch {
                val cached =
                    runCatching { repo.cachedSeriesSeasons(session, originalSeriesId) }
                        .getOrElse { if (it is CancellationException) throw it else null }
                if (cached != null) {
                    seriesDetail.value =
                        seriesDetail.value.copy(
                            fromCache = true,
                            cachedSeasons = cached,
                            selectedSeason = cached.keys.sortedBy { it.toIntOrNull() ?: 0 }.firstOrNull(),
                        )
                }
                val freshRaw =
                    runCatching { repo.fetchSeriesInfo(session, originalSeriesId) }
                        .getOrElse { if (it is CancellationException) throw it else null }
                // Marca a origem em cada episódio (duas listas/Stalker/M3U) e
                // remapeia o id exibido na mescla, sem colisão entre contas.
                val merged = effectiveSecond(s) != null
                val fresh =
                    freshRaw?.copy(
                        episodes =
                            freshRaw.episodes.mapValues { (_, episodes) ->
                                episodes.map { ep ->
                                    val original = ep.sourceId
                                    val displayed =
                                        if (merged) "${tagOf(session)}:$original" else ep.id
                                    registerOrigin("episode", displayed, session, original)
                                    ep.copy(id = displayed, accountKey = session.accountKey, originalId = original)
                                }
                            },
                    )
                seriesDetail.value =
                    seriesDetail.value.copy(
                        loading = false,
                        info = fresh,
                        error = if (fresh == null && cached == null) "Não foi possível carregar a série" else null,
                        selectedSeason =
                            seriesDetail.value.selectedSeason
                                ?: fresh
                                    ?.episodes
                                    ?.keys
                                    ?.sortedBy { it.toIntOrNull() ?: 0 }
                                    ?.firstOrNull(),
                    )
            }
    }

    fun selectSeason(season: String) {
        CrashCapture.trace("Seleção", "Temporada: " + season)
        seriesDetail.value = seriesDetail.value.copy(selectedSeason = season)
    }

    fun episodeUrl(
        s: Session,
        ep: SeriesInfoResponse.EpisodeDto,
    ): String =
        repo.directPlayUrl(
            sessionOf(s, ep.accountKey),
            "episode",
            ep.sourceId,
            containerExtension = ep.containerExtension,
        ) ?: ""

    suspend fun resolveEpisodePlayUrl(
        s: Session,
        ep: SeriesInfoResponse.EpisodeDto,
    ): String? =
        repo.resolvePlayUrl(
            sessionOf(s, ep.accountKey),
            "episode",
            ep.sourceId,
            containerExtension = ep.containerExtension,
        )

    // ---------- Favoritos (sempre na conta de origem do item) ----------

    /**
     * Favoritos da conta principal — e da segunda lista também, quando
     * mesclada (cada registro já carrega a conta de origem).
     */
    fun favoritesFlow(s: Session): Flow<List<FavoriteEntity>> {
        val second = effectiveSecond(s)
        if (second == null) return db.favorites().observeFor(key(s))
        return combine(db.favorites().observeFor(key(s)), db.favorites().observeFor(key(second))) { a, b ->
            (a + b).distinctBy { "${it.accountKey}|${it.kind}|${it.itemId}" }.sortedByDescending { it.addedAtMs }
        }
    }

    fun toggleFavorite(
        s: Session,
        kind: String,
        itemId: String,
        name: String,
        image: String?,
        category: String?,
    ) {
        val origin = originOf(s, kind, itemId)
        viewModelScope.launch {
            // Toque duplo rápido não pode ler o mesmo estado duas vezes:
            // alternar é serializado e a estrela reflete o banco.
            favoriteMutex.withLock {
                runCatching {
                    val k = key(origin.session)
                    if (db.favorites().exists(k, kind, origin.originalId)) {
                        db.favorites().remove(k, kind, origin.originalId)
                    } else {
                        db.favorites().add(FavoriteEntity(k, kind, origin.originalId, name, image, category))
                    }
                }
            }
            scheduleSync()
        }
    }

    suspend fun isFavorite(
        s: Session,
        kind: String,
        itemId: String,
    ): Boolean {
        val origin = originOf(s, kind, itemId)
        return runCatching { db.favorites().exists(key(origin.session), kind, origin.originalId) }.getOrDefault(false)
    }

    // ---------- Continuar assistindo (sempre na conta de origem) ----------

    fun resumeFlow(s: Session): Flow<List<ResumeEntity>> {
        val second = effectiveSecond(s)
        if (second == null) return db.resume().observeFor(key(s))
        return combine(db.resume().observeFor(key(s)), db.resume().observeFor(key(second))) { a, b ->
            (a + b)
                .distinctBy { "${it.accountKey}|${it.kind}|${it.itemId}" }
                .sortedByDescending { it.updatedAtMs }
                .take(RESUME_LIMIT)
        }
    }

    suspend fun resumeFor(
        s: Session,
        kind: String,
        itemId: String,
    ): ResumeEntity? {
        val origin = originOf(s, kind, itemId)
        return runCatching { db.resume().get(key(origin.session), kind, origin.originalId) }.getOrNull()
    }

    /**
     * Progresso com conta/id originais já conhecidos (NowPlaying carrega):
     * não depende do índice de origem estar quente nesta sessão.
     */
    @Suppress("LongParameterList") // campos do registro de continuar
    fun saveResumeForAccount(
        accountKey: String,
        kind: String,
        originalId: String,
        seriesOriginalId: String?,
        name: String,
        image: String?,
        positionMs: Long,
        durationMs: Long,
    ) {
        if (positionMs < 5_000 || accountKey.isBlank() || originalId.isBlank()) return
        viewModelScope.launch {
            runCatching {
                if (durationMs > 0 && positionMs >= durationMs * 0.95) {
                    db.resume().remove(accountKey, kind, originalId)
                } else {
                    db.resume().upsert(
                        ResumeEntity(
                            accountKey,
                            kind,
                            originalId,
                            seriesOriginalId,
                            name,
                            image,
                            positionMs,
                            durationMs,
                        ),
                    )
                }
            }
            scheduleSync()
        }
    }

    fun saveResume(
        s: Session,
        kind: String,
        itemId: String,
        seriesId: String?,
        name: String,
        image: String?,
        positionMs: Long,
        durationMs: Long,
    ) {
        if (positionMs < 5_000) return
        val origin = originOf(s, kind, itemId)
        val seriesOrigin = seriesId?.let { originOf(s, "series", it).originalId }
        viewModelScope.launch {
            // Salvar o progresso é melhor-esforço: uma falha de escrita no
            // caminho assistir → sair nunca derruba o app nem a abertura.
            runCatching {
                // Perto do fim (95%+) considera assistido e tira da lista.
                if (durationMs > 0 && positionMs >= durationMs * 0.95) {
                    db.resume().remove(key(origin.session), kind, origin.originalId)
                } else {
                    db.resume().upsert(
                        ResumeEntity(
                            key(origin.session),
                            kind,
                            origin.originalId,
                            seriesOrigin,
                            name,
                            image,
                            positionMs,
                            durationMs,
                        ),
                    )
                }
            }
            scheduleSync()
        }
    }
}
