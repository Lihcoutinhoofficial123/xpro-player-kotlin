package com.streamplayer.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.streamplayer.app.XProApp
import com.streamplayer.app.feature.diagnostics.CrashCapture
import com.streamplayer.app.integrations.AppLanguage
import com.streamplayer.app.integrations.AppTheme
import com.streamplayer.app.integrations.FirebaseActivation
import com.streamplayer.app.integrations.Session
import com.streamplayer.app.integrations.db.AccountEntity
import com.streamplayer.app.integrations.db.AppDb
import com.streamplayer.core.AccountsPolicy
import com.streamplayer.core.ActivationCode
import com.streamplayer.core.NavigationPolicy
import com.streamplayer.core.SavedAccount
import com.streamplayer.core.StartupGuard
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.security.SecureRandom

/** Telas do app (a pilha de navegação é controlada uma a uma — regra do Voltar). */
sealed interface Screen {
    /** Nome legível da tela (relatório de erro do diagnóstico). */
    val label: String

    data object Profiles : Screen {
        override val label: String = "Perfis (entrada)"
    }

    data object Login : Screen {
        override val label: String = "Login"
    }

    data object QrActivation : Screen {
        override val label: String = "Ativação por QR"
    }

    data object Seller : Screen {
        override val label: String = "Ativar cliente (vendedor)"
    }

    data object Home : Screen {
        override val label: String = "Início"
    }

    data object Live : Screen {
        override val label: String = "Ao Vivo"
    }

    data object Movies : Screen {
        override val label: String = "Filmes"
    }

    data class MovieDetail(
        val vodId: String,
        val name: String,
        val image: String?,
    ) : Screen {
        override val label: String = "Detalhe do filme"
    }

    data object Series : Screen {
        override val label: String = "Séries"
    }

    data class SeriesDetail(
        val seriesId: String,
        val name: String,
        val image: String?,
    ) : Screen {
        override val label: String = "Detalhe da série"
    }

    /** Página do ator (elenco do v41): foto, nome e títulos na lista. */
    data class CastActor(
        val name: String,
    ) : Screen {
        override val label: String = "Página do ator"
    }

    data object Search : Screen {
        override val label: String = "Busca"
    }

    data object Favorites : Screen {
        override val label: String = "Favoritos"
    }

    data object Downloads : Screen {
        override val label: String = "Downloads"
    }

    data object Recordings : Screen {
        override val label: String = "Gravações"
    }

    data object Settings : Screen {
        override val label: String = "Configurações"
    }

    data object Renew : Screen {
        override val label: String = "Renovar mensalidade"
    }

    data object Diagnostics : Screen {
        override val label: String = "Diagnóstico"
    }

    data object Stalker : Screen {
        override val label: String = "Portal Stalker"
    }

    data object Sports : Screen {
        override val label: String = "Futebol"
    }

    /** Guia de Programação de 7 dias (v41 #epgView) — faltava na navegação. */
    data object Guide : Screen {
        override val label: String = "Guia de Programação"
    }

    /** Rádio: canais de rádio da lista (v41 #radioView) — faltava na navegação. */
    data object Radio : Screen {
        override val label: String = "Rádio"
    }
}

data class SessionUiState(
    val accounts: List<SavedAccount> = emptyList(),
    val session: Session? = null,
    val connecting: Boolean = false,
    val error: String? = null,
    val backdrops: List<String> = emptyList(),
    val theme: AppTheme = AppTheme.XPRO,
    val accentArgb: Int? = null,
    val language: AppLanguage = AppLanguage.PT,
)

class AppViewModel(
    app: Application,
) : AndroidViewModel(app) {
    private val xpro = app as XProApp

    // Getters (v2.1): depois de uma cura do banco, as leituras passam a usar a
    // instância nova em vez da referência velha/fechada.
    private val db get() = xpro.db
    private val settings = xpro.settings
    private val catalog get() = xpro.catalog
    private val firebase = FirebaseActivation()
    private val tmdb get() = xpro.tmdb

    private val sessionState = MutableStateFlow<Session?>(null)
    private val connectingState = MutableStateFlow(false)
    private val errorState = MutableStateFlow<String?>(null)
    private val backdropsState = MutableStateFlow<List<String>>(emptyList())

    val accounts: StateFlow<List<SavedAccount>> =
        db
            .accounts()
            .observeAll()
            .map { entities -> entities.map { SavedAccount(it.host, it.user, it.pass, it.name, it.expiresAt, it.avatarIndex) } }
            .catch { e ->
                // ABERTURA À PROVA DE ESTADO RUIM (v2.1): se o banco local
                // estiver quebrado, o app NÃO entra em crash-loop — cura o
                // banco uma vez e abre com a lista vazia (tela de entrada).
                healIfPersistenceBroken(e)
                emit(emptyList())
            }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val uiState: StateFlow<SessionUiState> =
        combine(sessionState, connectingState, errorState, backdropsState) { s, c, e, b ->
            SessionUiState(session = s, connecting = c, error = e, backdrops = b)
        }.combine(settings.theme) { state, theme -> state.copy(theme = theme) }
            .combine(settings.accentArgb) { state, accent -> state.copy(accentArgb = accent) }
            .combine(settings.appLanguage) { state, language -> state.copy(language = language) }
            .catch { e ->
                // Mesma rede da abertura: configuração ilegível = padrões, nunca crash.
                healIfPersistenceBroken(e)
                emit(SessionUiState())
            }.stateIn(viewModelScope, SharingStarted.Eagerly, SessionUiState())

    /**
     * Guarda de abertura (lógica pura em [StartupGuard], testada no :core):
     * classifica a falha de persistência e, se for o banco, dispara a cura de
     * uma vez só — apagar e recriar. Falha comum não apaga nada.
     */
    private fun healIfPersistenceBroken(e: Throwable) {
        val failure = StartupGuard.classify(e.javaClass.name, e.message)
        if (StartupGuard.actionFor(failure, AppDb.healAlreadyAttempted()) == StartupGuard.HealAction.WIPE_DATABASE) {
            AppDb.healDatabase(getApplication())
        }
    }

    // ---------- Navegação: pilha explícita, um passo por vez ----------
    private val _stack = MutableStateFlow<List<Screen>>(listOf(Screen.Profiles))
    val stack: StateFlow<List<Screen>> = _stack
    val current: Screen get() = _stack.value.last()

    /**
     * Identidade da tela pra política de pilha: detalhe pelo id, ator pelo
     * nome, o resto pelo tipo. É o que faz detalhe → ator → mesmo detalhe
     * truncar em vez de empilhar duplicata em ciclo (v2.9).
     */
    private fun navKey(screen: Screen): String =
        when (screen) {
            is Screen.MovieDetail -> "movie:${screen.vodId}"
            is Screen.SeriesDetail -> "series:${screen.seriesId}"
            is Screen.CastActor -> "actor:${screen.name}"
            else -> screen::class.simpleName ?: screen.label
        }

    /** Abas da barra de seções (SectionNav): trocar de aba não empilha. */
    private fun isTab(screen: Screen): Boolean =
        screen is Screen.Home ||
            screen is Screen.Live ||
            screen is Screen.Movies ||
            screen is Screen.Series ||
            screen is Screen.Sports ||
            screen is Screen.Guide ||
            screen is Screen.Radio ||
            screen is Screen.Favorites

    private var lastNavLabel: String? = null

    private fun recordNavigation(screen: Screen) {
        CrashCapture.breadcrumb(screen.label)
        // Histórico de navegação persistido (Configurações → Histórico):
        // registra a tela visitada, sem repetir a mesma em sequência.
        if (lastNavLabel != screen.label) {
            lastNavLabel = screen.label
            viewModelScope.launch { runCatching { settings.pushNavHistory(screen.label) } }
        }
    }

    /**
     * Tela empilhada (detalhe, ator, Configurações, Busca, Downloads… e os
     * saltos automáticos Guia/Busca/Favoritos → Ao Vivo): empilha sobre a
     * origem e o Voltar devolve a origem. Destino já na pilha por
     * identidade trunca até ele (sem duplicata em ciclo).
     */
    fun navigateTo(screen: Screen) {
        // Erro de uma tela não vaza pra outra (na v1 o erro do login aparecia na tela do QR).
        errorState.value = null
        val next = NavigationPolicy.navigateTo(_stack.value, screen) { navKey(it) }
        if (next == _stack.value) return
        _stack.value = next
        recordNavigation(screen)
    }

    /**
     * Aba da barra de seções (v2.9): a pilha vira [Início] ou [Início, aba].
     * Antes aba empilhava igual tela (Início → Filmes → Ao Vivo, Voltar
     * caía em Filmes); agora Voltar de uma aba cai no Início.
     */
    fun navigateToTab(screen: Screen) {
        errorState.value = null
        val next = NavigationPolicy.navigateToTab(Screen.Home, screen) { navKey(it) }
        if (next == _stack.value) return
        _stack.value = next
        recordNavigation(screen)
    }

    fun replaceTop(screen: Screen) {
        _stack.value = _stack.value.dropLast(1) + screen
        recordNavigation(screen)
    }

    fun resetTo(screen: Screen) {
        _stack.value = listOf(screen)
        recordNavigation(screen)
    }

    /** Restaura a migalha pro topo da pilha (voltar da tela cheia do player). */
    fun restoreBreadcrumb() {
        CrashCapture.breadcrumb(current.label)
    }

    /**
     * Voltar por estado (regra do Willian): um passo por vez.
     * 1) Desempilha a tela atual (detalhe → grade → aba → Início).
     * 2) No Início NÃO fecha o app nem abre modal — só avisa.
     * Devolve true se consumiu o passo.
     */
    fun backOneStep(): Boolean {
        val origin = current
        val result = NavigationPolicy.back(_stack.value, Screen.Home, isTab = { isTab(it) }) { navKey(it) }
        when (result.outcome) {
            NavigationPolicy.BackOutcome.POPPED -> {
                _stack.value = result.stack
                val destination = current
                CrashCapture.trace("Voltar", "${origin.label} → ${destination.label}")
                CrashCapture.breadcrumb(destination.label)
                if (lastNavLabel != destination.label) {
                    lastNavLabel = destination.label
                    viewModelScope.launch { runCatching { settings.pushNavHistory(destination.label) } }
                }
                return true
            }
            NavigationPolicy.BackOutcome.AT_HOME -> {
                CrashCapture.trace("Voltar", "já está no Início")
                android.widget.Toast
                    .makeText(getApplication<Application>(), "Você já está no Início.", android.widget.Toast.LENGTH_SHORT)
                    .show()
                return false
            }
            NavigationPolicy.BackOutcome.NOT_CONSUMED -> {
                CrashCapture.trace("Voltar", "sem passo pra voltar em ${origin.label}")
                return false
            }
        }
    }

    // ---------- Sessão ----------

    fun loadBackdrops() {
        if (backdropsState.value.isNotEmpty()) return
        viewModelScope.launch { backdropsState.value = tmdb.backdropUrls() }
    }

    /** SEM auto-login: as contas salvas só aparecem; conectar é sempre um toque explícito. */
    private var connectJob: Job? = null

    /** Cancelar limpo: sair da tela enquanto conecta não entra sozinho depois. */
    fun cancelConnect() {
        connectJob?.cancel()
        connectJob = null
        connectingState.value = false
    }

    fun connectWith(
        hostInput: String,
        user: String,
        pass: String,
        onConnected: () -> Unit,
    ) {
        if (connectingState.value) return
        connectingState.value = true
        errorState.value = null
        connectJob =
            viewModelScope.launch {
                val result = catalog.authenticate(hostInput, user, pass)
                if (!isActive) return@launch
                connectingState.value = false
                result
                    .onSuccess { session ->
                        persistAccount(session)
                        sessionState.value = session
                        settings.setActiveAccount(session.host, session.user)
                        // Servidor recente pro login (toque preenche).
                        runCatching { settings.addRecentServer(session.host) }
                        onConnected()
                    }.onFailure { t ->
                        // Mensagem LIMPA sempre (o detalhe técnico fica no log — regra da v2).
                        errorState.value =
                            com.streamplayer.app.integrations.UserErrors
                                .friendly(t, "login")
                    }
            }
    }

    fun connectWithAccount(
        account: SavedAccount,
        onConnected: () -> Unit,
    ) = connectWith(account.host, account.user, account.pass, onConnected)

    /**
     * Sessão já autenticada por outro caminho (Stalker, M3U arquivo/link):
     * persiste a conta, marca ativa e entra — mesmo fim do [connectWith].
     */
    fun connectSession(
        session: Session,
        onConnected: () -> Unit,
    ) {
        viewModelScope.launch {
            persistAccount(session)
            sessionState.value = session
            settings.setActiveAccount(session.host, session.user)
            runCatching { settings.addRecentServer(session.host) }
            onConnected()
        }
    }

    private suspend fun persistAccount(session: Session) {
        // Salvar a conta é melhor-esforço: uma falha de escrita NUNCA pode
        // derrubar o login nem o app (v2.1).
        runCatching {
            val current = db.accounts().all().map { SavedAccount(it.host, it.user, it.pass, it.name, it.expiresAt, it.avatarIndex) }
            // Entrar de novo NÃO apaga o nome personalizado nem o avatar do perfil.
            val existing = current.firstOrNull { it.host == session.host && it.user == session.user }
            val incoming =
                if (existing != null) {
                    existing.copy(pass = session.pass)
                } else {
                    SavedAccount(session.host, session.user, session.pass, session.user)
                }
            val (next, _) = AccountsPolicy.upsert(current, incoming)
            db.accounts().replaceAll(
                next.map {
                    AccountEntity(host = it.host, user = it.user, pass = it.pass, name = it.name, expiresAt = it.expiresAt, avatarIndex = it.avatar)
                },
            )
        }
    }

    /** Trocar o avatar do perfil (tela de perfis). */
    fun setAccountAvatar(
        account: SavedAccount,
        avatarIndex: Int,
    ) {
        viewModelScope.launch { runCatching { db.accounts().setAvatar(account.host, account.user, avatarIndex) } }
    }

    fun removeAccount(account: SavedAccount) {
        viewModelScope.launch { runCatching { db.accounts().deleteByHostUser(account.host, account.user) } }
    }

    /** "Editar nome" do perfil (igual ao app atual): renomeia a conta salva. */
    fun renameAccount(
        account: SavedAccount,
        newName: String,
    ) {
        val name = newName.trim()
        if (name.isEmpty()) return
        viewModelScope.launch { runCatching { db.accounts().rename(account.host, account.user, name) } }
    }

    // ---------- PIN das Configurações ----------

    private val settingsUnlockedState = MutableStateFlow(false)
    val settingsUnlocked: StateFlow<Boolean> = settingsUnlockedState

    fun unlockSettings() {
        settingsUnlockedState.value = true
    }

    /** Sair das Configurações religa o PIN: desbloquear uma vez não libera pra sempre. */
    fun lockSettings() {
        settingsUnlockedState.value = false
    }

    // Área aberta das Configurações: ir pra Busca/Diagnóstico e voltar
    // devolve a mesma área, não o menu do começo.
    private val settingsAreaState = MutableStateFlow<String?>(null)
    val settingsArea: StateFlow<String?> = settingsAreaState

    fun setSettingsArea(area: String?) {
        settingsAreaState.value = area
    }

    suspend fun checkPin(pin: String): Boolean = settings.checkParentalPin(pin)

    fun logout() {
        cancelQrPolling()
        cancelConnect()
        settingsAreaState.value = null
        // Sair da lista libera o motor de verdade (v2.2): codec/superfície
        // não ficam presos no processo retido pra próxima entrada.
        com.streamplayer.app.feature.player.PlayerHolder
            .release()
        com.streamplayer.app.feature.diagnostics.CrashCapture
            .action("sair da lista (logout)")
        sessionState.value = null
        settingsUnlockedState.value = false
        resetTo(Screen.Profiles)
    }

    /** Botão "Atualizar guia agora" das Configurações: baixa o XMLTV e carimba o horário. */
    fun refreshGuideNow() {
        val session = sessionState.value ?: return
        viewModelScope.launch {
            // Carimbo SÓ em sucesso: falhou, o guia continua vencido e o
            // próximo ciclo tenta de novo (antes carimbava até em falha).
            runCatching { catalog.fullGuide(session) }
                .onSuccess { settings.setEpgLastUpdateMs(System.currentTimeMillis()) }
        }
    }

    fun clearError() {
        errorState.value = null
    }

    // ---------- Ativação por QR (cliente) ----------

    private val random = SecureRandom()

    fun newActivationCode(): String = ActivationCode.generate { bound -> random.nextInt(bound) }

    private var qrJob: Job? = null
    private var qrCode: String? = null

    /** Polling do protocolo: ao receber a lista, salva a conta e entra AUTOMATICAMENTE. */
    fun startQrPolling(
        code: String,
        onStatus: (String) -> Unit = {},
        onActivated: () -> Unit,
    ) {
        // Gerar novo código mata o polling (e o nó) do código anterior:
        // dois pollings vivos entravam sozinhos depois do cancelamento.
        val previous = qrCode
        qrJob?.cancel()
        if (previous != null && previous != code) {
            viewModelScope.launch { firebase.delete(previous) }
        }
        qrCode = code
        qrJob =
            viewModelScope.launch {
                val received =
                    firebase.pollUntilReceived(
                        code,
                        onPollError = { failures ->
                            if (failures >= 3) {
                                onStatus(
                                    "Sem conexão com o servidor de ativação. Confira a internet " +
                                        "e deixe data e hora no automático nas configurações da TV Box.",
                                )
                            }
                        },
                    ) { payload ->
                        onStatus("Lista recebida! Entrando...")
                        val result = catalog.authenticate(payload.h, payload.u, payload.p)
                        result
                            .onSuccess { session ->
                                persistAccount(session)
                                sessionState.value = session
                                settings.setActiveAccount(session.host, session.user)
                                onActivated()
                            }.onFailure {
                                // Mesmo com o servidor recusando, as credenciais ficam salvas pro cliente tentar de novo.
                                runCatching {
                                    val normalized =
                                        com.streamplayer.core.XtreamUrls
                                            .normalizeHostInput(payload.h)
                                    val current = db.accounts().all().map { e -> SavedAccount(e.host, e.user, e.pass, e.name, e.expiresAt, e.avatarIndex) }
                                    val (next, _) = AccountsPolicy.upsert(current, SavedAccount(normalized, payload.u, payload.p, payload.u))
                                    db.accounts().replaceAll(
                                        next.map {
                                            AccountEntity(
                                                host = it.host,
                                                user = it.user,
                                                pass = it.pass,
                                                name = it.name,
                                                expiresAt = it.expiresAt,
                                                avatarIndex = it.avatar,
                                            )
                                        },
                                    )
                                }
                                errorState.value = "A lista chegou, mas o servidor não respondeu. Toque na conta pra tentar entrar."
                                resetTo(Screen.Profiles)
                            }
                    }
                if (!received && isActive) errorState.value = "Tempo esgotado. Gere um novo código."
            }
    }

    /** Cancelar de verdade: para o polling E apaga o nó (sem erro tardio). */
    fun cancelQr(code: String) {
        if (qrCode == code) {
            qrJob?.cancel()
            qrJob = null
            qrCode = null
        }
        viewModelScope.launch { firebase.delete(code) }
    }

    /** Sair da tela do QR (Voltar do sistema inclusive) cancela o polling. */
    fun cancelQrPolling() {
        val code = qrCode ?: return
        cancelQr(code)
    }

    // ---------- Vendedor ----------

    suspend fun sellerSend(
        code: String,
        host: String,
        user: String,
        pass: String,
    ): Boolean {
        val clean = ActivationCode.sanitizeSellerInput(code)
        if (!ActivationCode.isValid(clean)) return false
        // O vendedor também pode colar o LINK COMPLETO da lista: extrai as credenciais.
        val fromLink =
            com.streamplayer.core.ListLinkParser
                .parse(host)
        val effHost = fromLink?.host ?: host
        val effUser = fromLink?.user?.ifEmpty { user.trim() } ?: user.trim()
        val effPass = fromLink?.pass?.ifEmpty { pass.trim() } ?: pass.trim()
        val normalized =
            com.streamplayer.core.XtreamUrls
                .normalizeHostInput(effHost)
        if (normalized.isEmpty() || effUser.isBlank() || effPass.isBlank()) return false
        return firebase.sendToClient(clean, normalized, effUser, effPass)
    }
}
