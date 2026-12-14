package com.streamplayer.app.drawgate

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.test.core.app.ApplicationProvider
import com.streamplayer.app.XProApp
import com.streamplayer.app.feature.sports.SportsUiState
import com.streamplayer.app.feature.sports.SportsViewModel
import com.streamplayer.app.integrations.CategoryDto
import com.streamplayer.app.integrations.LiveStreamDto
import com.streamplayer.app.integrations.SeriesInfoResponse
import com.streamplayer.app.integrations.SeriesItemDto
import com.streamplayer.app.integrations.Session
import com.streamplayer.app.integrations.VodInfoResponse
import com.streamplayer.app.integrations.VodStreamDto
import com.streamplayer.app.integrations.db.AccountEntity
import com.streamplayer.app.integrations.db.DownloadEntity
import com.streamplayer.app.integrations.db.FavoriteEntity
import com.streamplayer.app.integrations.db.RecordingEntity
import com.streamplayer.app.integrations.db.ResumeEntity
import com.streamplayer.app.ui.AppViewModel
import com.streamplayer.app.ui.CatalogViewModel
import com.streamplayer.app.ui.HomeHeroItem
import com.streamplayer.app.ui.HomeRowItem
import com.streamplayer.app.ui.HomeRows
import com.streamplayer.app.ui.PlayerViewModel
import com.streamplayer.app.ui.SectionState
import com.streamplayer.app.ui.SeriesDetailState
import com.streamplayer.core.SportsMatch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import java.io.File

/**
 * PORTÃO DE DESENHO (ordem do Willian, 2026-12-10): monta os ViewModels
 * REAIS do app com dados fictícios determinísticos pra cada tela principal
 * ser DESENHADA de verdade no teste (Robolectric + GraphicsMode.NATIVE +
 * captureToImage), não só composta. Foi um crash de desenho na Home da v2.3
 * (IllegalArgumentException em CanvasDrawScope.inset → Painter.draw dentro
 * da LazyLayout) que chegou ao aparelho; este portão existe pra esse tipo
 * de crash cair no CI, antes de qualquer APK sair.
 *
 * Fidelidade dos dados: fileiras cheias de capas nos três estados que a
 * Home real encontra — capa que carrega (PNG local via file://), capa que
 * falha (host .invalid, placeholder/erro do Coil) e item sem capa (null).
 * A sessão aponta pra 127.0.0.1:9 (porta fechada): as cargas de rede que as
 * telas disparam falham rápido e os fluxos semeados são reafirmados depois
 * do waitForIdle, então o desenho é sobre o conteúdo fictício, sempre igual.
 */
class DrawGateHarness {
    val app: XProApp = ApplicationProvider.getApplicationContext()
    val appVm = AppViewModel(app)
    val catalogVm = CatalogViewModel(app)
    val playerVm = PlayerViewModel(app)
    val sportsVm = SportsViewModel(app)

    val session = Session(host = "http://127.0.0.1:9", user = "teste", pass = "teste")

    // Capas locais reais (o painter de sucesso do Coil desenha bitmap de verdade).
    private val coverFiles: List<String> =
        (0 until 4).map { i ->
            val dir = File(app.cacheDir, "drawgate").apply { mkdirs() }
            val file = File(dir, "capa$i.png")
            val bmp = Bitmap.createBitmap(342, 513, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val paint = Paint()
            paint.color = intArrayOf(0xFF8F060D.toInt(), 0xFF123A6D.toInt(), 0xFF0D5A2A.toInt(), 0xFF5A3A0D.toInt())[i]
            canvas.drawRect(0f, 0f, 342f, 513f, paint)
            paint.color = 0xFFFFFFFF.toInt()
            canvas.drawCircle(171f, 200f, 90f, paint)
            file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            "file://" + file.absolutePath
        }

    /** Capa do item [i]: alterna sucesso local / falha de rede / sem capa. */
    private fun cover(i: Int): String? =
        when (i % 3) {
            0 -> coverFiles[i % coverFiles.size]
            1 -> "https://capas.invalid/poster$i.jpg"
            else -> null
        }

    private val categories =
        listOf(
            CategoryDto(categoryId = "1", categoryName = "Filmes | Ação"),
            CategoryDto(categoryId = "2", categoryName = "Filmes | Comédia"),
            CategoryDto(categoryId = "3", categoryName = "Canais | Esportes"),
            CategoryDto(categoryId = "4", categoryName = "Rádio | FM"),
        )

    private val liveItems =
        (1..24).map { i ->
            LiveStreamDto(
                name = if (i > 18) "Rádio FM Teste $i" else "Canal Teste $i HD",
                streamId = 1000L + i,
                streamIcon = cover(i),
                categoryId = if (i > 18) "4" else "3",
            )
        }

    private val movieItems =
        (1..30).map { i ->
            VodStreamDto(
                name = "Filme de Teste $i (2026)",
                streamId = 2000L + i,
                streamIcon = cover(i),
                categoryId = if (i % 2 == 0) "1" else "2",
                containerExtension = "mp4",
                rating = "8.${i % 10}",
                added = (1_760_000_000L + i * 86_400L).toString(),
                cast = "Ator Teste Um, Atriz Teste Dois",
            )
        }

    private val seriesItems =
        (1..30).map { i ->
            SeriesItemDto(
                name = "Série de Teste $i",
                seriesId = 3000L + i,
                cover = cover(i + 1),
                plot = "Sinopse fictícia da série de teste $i, só pro portão de desenho.",
                cast = "Ator Teste Um, Atriz Teste Dois",
                genre = "Drama",
                releaseDate = "2026-01-01",
                rating = "9.${i % 10}",
                categoryId = "1",
            )
        }

    private fun rowItems(
        kind: String,
        base: Int,
    ): List<HomeRowItem> =
        (1..15).map { i ->
            HomeRowItem(
                title = if (kind == "movie") "Filme de Teste ${base + i}" else "Série de Teste ${base + i}",
                image = cover(base + i),
                kind = kind,
                id = (if (kind == "movie") 2000L else 3000L).plus(base + i).toString(),
            )
        }

    init {
        // Sessão logada sem rede: sessionState é privado (login real bate no
        // servidor); o teste injeta a sessão fictícia por reflexão — só aqui.
        setPrivateFlow(appVm, "sessionState", session)
        setPrivateFlow(
            sportsVm,
            "_state",
            SportsUiState(
                matches =
                    (1..6).map { i ->
                        SportsMatch(
                            id = "jogo$i",
                            homeTeam = "Time Casa $i",
                            awayTeam = "Time Fora $i",
                            league = "Liga de Teste",
                            kickoffMs = 1_765_000_000_000L + i * 3_600_000L,
                            homeScore = if (i % 2 == 0) 2 else null,
                            awayScore = if (i % 2 == 0) 1 else null,
                            status = if (i % 2 == 0) "2º tempo" else "",
                        )
                    },
            ),
        )
        seedDatabase()
        seedFlows()
    }

    /** Reafirma os fluxos semeados (as cargas de rede das telas podem tê-los limpado). */
    fun seedFlows() {
        catalogVm.live.value = SectionState(categories = categories, items = liveItems)
        catalogVm.movies.value = SectionState(categories = categories, items = movieItems)
        catalogVm.series.value = SectionState(categories = categories, items = seriesItems)
        catalogVm.homeRows.value =
            HomeRows(
                heroes =
                    (1..5).map { i ->
                        HomeHeroItem(
                            title = "Destaque de Teste $i",
                            image = cover(i),
                            kind = "movie",
                            id = (2000L + i).toString(),
                            subtitle = "Nº $i EM ALTA HOJE",
                            plot = "Sinopse fictícia do destaque $i pro herói da Home desenhar inteiro.",
                        )
                    },
                top10 = rowItems("movie", 0).take(10),
                paraVoce = rowItems("series", 0),
                emAlta = rowItems("movie", 5),
                recentes = rowItems("series", 5),
                filmes = rowItems("movie", 10),
                series = rowItems("series", 10),
                canais = liveItems.take(15),
                jogosDoDia = liveItems.take(8),
            )
        catalogVm.vodDetail.value =
            VodInfoResponse(
                info =
                    VodInfoResponse.VodInfoDetails(
                        name = "Filme de Teste 1",
                        movieImage = cover(0),
                        plot = "Sinopse fictícia completa do filme de teste, com texto suficiente pra ocupar as linhas do detalhe.",
                        cast = "Ator Teste Um, Atriz Teste Dois",
                        director = "Diretor Teste",
                        releasedate = "2026-01-01",
                        rating = "8.5",
                        duration = "1h 55min",
                    ),
            )
        catalogVm.seriesDetail.value =
            SeriesDetailState(
                info =
                    SeriesInfoResponse(
                        info = seriesItems.first(),
                        episodes =
                            mapOf(
                                "1" to
                                    (1..8).map { ep ->
                                        SeriesInfoResponse.EpisodeDto(
                                            id = (9000 + ep).toString(),
                                            episodeNum = ep,
                                            title = "Episódio $ep de teste",
                                            containerExtension = "mp4",
                                        )
                                    },
                            ),
                        seasons =
                            listOf(
                                SeriesInfoResponse.SeasonDto(
                                    seasonNumber = 1,
                                    name = "Temporada 1",
                                    episodeCount = 8,
                                ),
                            ),
                    ),
                selectedSeason = "1",
            )
    }

    /**
     * Catálogo GRANDE sintético (v2.5, portão permanente): o aparelho do
     * Willian travou na Home da v2.4 porque as derivações varriam o
     * catálogo real (dezenas de milhares) na main thread — o catálogo
     * fictício de 30+30 do portão de desenho nunca mostraria isso.
     * Nomes no estilo de painel (prefixos/separadores), Top 10 TMDB
     * semeado com títulos que NÃO casam (pior caso da varredura antiga)
     * e dois que casam no fim das listas.
     */
    fun seedBigCatalog(
        movieCount: Int = 30_000,
        seriesCount: Int = 12_000,
    ) {
        val prefixes = listOf("Filme - ", "- ", "4K | ", "[LEG] ", "Dublado - ", "")
        val bigMovies =
            (1..movieCount).map { i ->
                VodStreamDto(
                    name = prefixes[i % prefixes.size] + "Titulo Do Filme Numero $i (${1990 + i % 36})",
                    streamId = 100_000L + i,
                    streamIcon = cover(i),
                    categoryId = if (i % 2 == 0) "1" else "2",
                    containerExtension = "mp4",
                    rating = "7.${i % 10}",
                    added = (1_760_000_000L + i).toString(),
                )
            }
        val avatarMovie =
            VodStreamDto(
                name = "Avatar: Fogo e Cinzas",
                streamId = 999_001L,
                streamIcon = cover(0),
                categoryId = "1",
                containerExtension = "mp4",
                rating = "8.9",
                added = "1761000000",
            )
        val bigMoviesWithMatch = bigMovies + avatarMovie
        val bigSeries =
            (1..seriesCount).map { i ->
                SeriesItemDto(
                    name = prefixes[i % prefixes.size] + "Serie Numero $i T0${1 + i % 9}",
                    seriesId = 200_000L + i,
                    cover = cover(i + 1),
                    releaseDate = "20${10 + i % 16}-01-01",
                    rating = "8.${i % 10}",
                    categoryId = "1",
                )
            }
        catalogVm.movies.value = SectionState(categories = categories, items = bigMoviesWithMatch)
        catalogVm.series.value = SectionState(categories = categories, items = bigSeries)
        com.streamplayer.app.ui.TmdbUi.primeTopCache(
            listOf(
                "Avatar: Fogo e Cinzas",
                "Duna: Parte Tres",
                "Wicked",
                "Gladiador II",
                "Moana 2",
                "Sonic 3",
                "Mufasa",
                "Anora",
                "Nosferatu",
                "O Brutalista",
            ).map { title ->
                com.streamplayer.app.ui.TmdbUi.TopItem(
                    title = title,
                    posterUrl = cover(1),
                    kind = "movie",
                    rating = 8.0,
                )
            },
        )
    }

    private fun seedDatabase() {
        val key = session.accountKey
        runBlocking {
            val db = app.db
            db.accounts().deleteByHostUser(session.host, session.user)
            db.accounts().insert(AccountEntity(host = session.host, user = session.user, pass = session.pass, name = "Conta Teste"))
            (1..6).forEach { i ->
                db.favorites().add(
                    FavoriteEntity(
                        accountKey = key,
                        kind = if (i % 2 == 0) "movie" else "series",
                        itemId = (2000L + i).toString(),
                        name = "Favorito de Teste $i",
                        image = cover(i),
                        category = "Ação",
                        addedAtMs = 1_765_000_000_000L + i,
                    ),
                )
                db.resume().upsert(
                    ResumeEntity(
                        accountKey = key,
                        kind = "movie",
                        itemId = (2000L + i).toString(),
                        name = "Filme de Teste $i",
                        image = cover(i),
                        positionMs = 1_800_000L,
                        durationMs = 6_900_000L,
                        updatedAtMs = 1_765_000_000_000L + i,
                    ),
                )
            }
            db.downloads().upsert(
                DownloadEntity(
                    downloadKey = "dl-teste-1",
                    accountKey = key,
                    kind = "movie",
                    itemId = "2001",
                    name = "Filme de Teste 1",
                    image = cover(0),
                    sourceUrl = "http://127.0.0.1:9/filme.mp4",
                    localPath = null,
                    totalBytes = 700_000_000L,
                    downloadedBytes = 350_000_000L,
                    status = "done",
                ),
            )
            db.recordings().upsert(
                RecordingEntity(
                    accountKey = key,
                    channelId = "1001",
                    channelName = "Canal Teste 1 HD",
                    programmeTitle = "Programa de Teste",
                    startMs = 1_765_000_000_000L,
                    stopMs = 1_765_003_600_000L,
                    sourceUrl = "http://127.0.0.1:9/canal.ts",
                    localPath = null,
                    status = "done",
                ),
            )
        }
    }

    private fun <T> setPrivateFlow(
        target: Any,
        field: String,
        value: T,
    ) {
        val f = target.javaClass.getDeclaredField(field)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        (f.get(target) as MutableStateFlow<T>).value = value
    }
}
