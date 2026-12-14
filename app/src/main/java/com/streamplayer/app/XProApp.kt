package com.streamplayer.app

import android.app.Application
import android.os.StatFs
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.streamplayer.app.feature.diagnostics.CrashCapture
import com.streamplayer.app.integrations.CatalogRepository
import com.streamplayer.app.integrations.SettingsStore
import com.streamplayer.app.integrations.db.AppDb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

private const val WORK_SCHEDULE_DELAY_MS: Long = 5_000

/** Application: pontos únicos de banco, configurações e repositório. */
class XProApp :
    Application(),
    ImageLoaderFactory {
    /**
     * Banco e repositório são GETTERS (v2.1): se a guarda de abertura curar um
     * banco quebrado (apagar e recriar), todo mundo passa a enxergar a
     * instância nova — nenhuma referência velha/fechada fica circulando.
     */
    val db: AppDb get() = AppDb.get(this)

    lateinit var settings: SettingsStore
        private set

    /** TMDB compartilhado (fundos do login + fotos do elenco, com cache). */
    val tmdb: com.streamplayer.app.integrations.TmdbRepository by lazy {
        com.streamplayer.app.integrations
            .TmdbRepository()
    }

    @Volatile private var catalogFor: AppDb? = null

    @Volatile private var catalogRef: CatalogRepository? = null

    val catalog: CatalogRepository
        get() {
            val current = db
            val cached = catalogRef
            if (cached != null && catalogFor === current) return cached
            return CatalogRepository(current, File(filesDir, "catalog-cache")).also {
                catalogRef = it
                catalogFor = current
            }
        }

    override fun onCreate() {
        super.onCreate()
        // PROVA NO APARELHO (v2.2) antes de tudo: crash/travamento viram
        // relatório mostrado na abertura seguinte. Instalar primeiro pra
        // cobrir também a própria inicialização.
        CrashCapture.install(this)
        CrashCapture.trace("Abertura", "app iniciado")
        settings = SettingsStore(this)

        // Ajustes de reprodução das Configurações (buffer, decoder, idiomas
        // preferidos, qualidade) sempre que mudarem. O motor NÃO nasce na
        // abertura: os ajustes ficam no holder e o ExoPlayer só é criado no
        // primeiro play, já ajustado. distinctUntilChanged (v2.2): edição
        // qualquer no DataStore não reemite ajuste igual pra main thread.
        val handler =
            kotlinx.coroutines.CoroutineExceptionHandler { _, e ->
                android.util.Log.e("XProApp", "Falha em tarefa de fundo (ignorada)", e)
            }
        val appScope =
            kotlinx.coroutines.CoroutineScope(
                kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main + handler,
            )
        appScope.launch {
            combine(
                settings.bufferSize,
                settings.decoderMode,
                settings.prefAudioLang,
                settings.prefSubLang,
                settings.videoQuality,
            ) { b, d, a, s, q ->
                com.streamplayer.app.feature.player
                    .PlaybackSettings(b, d, a, s, q)
            }.distinctUntilChanged()
                .collect { playback ->
                    com.streamplayer.app.feature.player.PlayerHolder.pendingSettings = playback
                    com.streamplayer.app.feature.player.PlayerHolder
                        .peek()
                        ?.let { existing -> runCatching { existing.applySettings(playback) } }
                }
        }
        // Cache de catálogo antigo (JSON cru no Room) nunca mais é lido —
        // era a causa do "não abre mais" (linha gigante estourando a leitura).
        // Limpa uma vez em segundo plano; o cache novo vive em arquivos.
        appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { db.catalogCache().clear() }
        }

        // Atualização do guia/catálogo em segundo plano (WorkManager).
        // Fora do caminho de abertura (v2.8): inicializar o WorkManager na
        // main durante o onCreate pesava a abertura; agenda 5s depois.
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            runCatching {
                com.streamplayer.app.integrations.CatalogRefreshWorker
                    .schedule(this)
            }
        }, WORK_SCHEDULE_DELAY_MS)
    }

    /**
     * Coil dimensionado pras capas chegarem junto com a tela (v2.3).
     *
     * - Memória: 25% do heap. Com os buckets do PosterCard (grade da TV
     *   342×513 ≈ 0,7 MB por capa; fileira 256×384 ≈ 0,4 MB), um heap de
     *   512 MB guarda ~180 capas de grade — a Home e as grades inteiras sem
     *   recarregar. Acima disso o GC começa a cobrar na rolagem/playback.
     * - Disco: teto entre 256 MB e 512 MB conforme o espaço livre (10% do
     *   livre). É TETO com LRU, não reserva: só cresce com o uso, o sistema
     *   pode limpar o cacheDir, e as capas sobrevivem entre sessões — abrir
     *   o app de novo não baixa a grade outra vez. Com capas TMDB em w342
     *   (~40–70 KB), 256 MB ≈ 4–6 mil capas.
     * - Rede: o padrão do OkHttp é só 5 pedidos simultâneos POR HOST — todas
     *   as capas vêm do mesmo host, então a grade enfileirava de 5 em 5 (o
     *   gargalo nº 1 da demora). 16 por host / 64 no total, com pool de
     *   conexões reaproveitadas (sem handshake TLS por capa).
     * - Cache headers ignorados de propósito: capa é imutável por URL e
     *   servidor de lista costuma mandar no-store — respeitar o header era
     *   baixar a mesma capa toda vez. Quem manda é o nosso LRU.
     */
    override fun newImageLoader(): ImageLoader {
        val diskCacheBytes =
            runCatching {
                val freeBytes = StatFs(cacheDir.absolutePath).availableBytes
                (freeBytes / 10).coerceIn(256L * 1024 * 1024, 512L * 1024 * 1024)
            }.getOrDefault(256L * 1024 * 1024)
        val coverHttpClient =
            OkHttpClient
                .Builder()
                .dispatcher(
                    Dispatcher().apply {
                        maxRequests = 64
                        maxRequestsPerHost = 16
                    },
                ).connectionPool(ConnectionPool(16, 5, TimeUnit.MINUTES))
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .writeTimeout(10, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .addNetworkInterceptor { chain ->
                    // Identificação honesta do app + só imagem: alguns
                    // servidores de capa recusam o User-Agent padrão do
                    // OkHttp ou devolvem página HTML no lugar da capa.
                    chain.proceed(
                        chain
                            .request()
                            .newBuilder()
                            .header("User-Agent", "XProPlayer Android")
                            // Sem AVIF: TV antiga não decodifica e a capa quebraria.
                            .header("Accept", "image/webp,image/*,*/*;q=0.8")
                            .build(),
                    )
                }.build()
        return ImageLoader
            .Builder(this)
            .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.25).build() }
            .diskCache {
                DiskCache
                    .Builder()
                    .directory(cacheDir.resolve("image_cache"))
                    .maxSizeBytes(diskCacheBytes)
                    .build()
            }.okHttpClient(coverHttpClient)
            // Busca em IO (rede/disco), decodificação em Default (núcleos da
            // CPU, em paralelo) — explícito pra ninguém "otimizar" depois
            // jogando decodificação pra thread da interface.
            .fetcherDispatcher(Dispatchers.IO)
            // O padrão do Coil é só 4 decodificações BitmapFactory ao mesmo
            // tempo; com buckets pequenos (≤342×513 na grade da TV) 8 em
            // paralelo enche a primeira tela sem travar a interface.
            .bitmapFactoryMaxParallelism(8)
            .decoderDispatcher(Dispatchers.Default)
            .transformationDispatcher(Dispatchers.Default)
            .interceptorDispatcher(Dispatchers.Default)
            .allowHardware(true)
            // Sem crossfade padrão (v2.9): dezenas de capas animando na
            // rolagem era jank; quem quer fade (fundo do login, herói)
            // pede explicitamente no próprio pedido.
            .crossfade(0)
            .respectCacheHeaders(false)
            .build()
    }
}
