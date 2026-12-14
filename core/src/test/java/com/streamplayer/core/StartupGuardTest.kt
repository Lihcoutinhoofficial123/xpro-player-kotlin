package com.streamplayer.core

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Regressão do defeito "o app nem abre mais": a guarda de abertura precisa
 * reconhecer as falhas de persistência reais (Room/DataStore) e mandar
 * curar UMA vez — e nunca transformar falha comum em apagão de dados.
 */
class StartupGuardTest {
    @Test
    fun `datastore corrompido classifica e manda limpar as configuracoes`() {
        val failure =
            StartupGuard.classify(
                "androidx.datastore.core.CorruptionException",
                "Unable to parse preferences proto.",
            )
        assertEquals(StartupGuard.Failure.SETTINGS_CORRUPT, failure)
        assertEquals(
            StartupGuard.HealAction.WIPE_SETTINGS,
            StartupGuard.actionFor(failure, healAlreadyAttempted = false),
        )
    }

    @Test
    fun `room integridade quebrada classifica como banco`() {
        val failure =
            StartupGuard.classify(
                "java.lang.IllegalStateException",
                "Room cannot verify the data integrity. Looks like you've changed schema but forgot to update the version number.",
            )
        assertEquals(StartupGuard.Failure.DATABASE_BROKEN, failure)
        assertEquals(
            StartupGuard.HealAction.WIPE_DATABASE,
            StartupGuard.actionFor(failure, healAlreadyAttempted = false),
        )
    }

    @Test
    fun `room migracao que nao bate classifica como banco`() {
        val failure =
            StartupGuard.classify(
                "java.lang.IllegalStateException",
                "Migration didn't properly handle: accounts(com.streamplayer.app.integrations.db.AccountEntity).",
            )
        assertEquals(StartupGuard.Failure.DATABASE_BROKEN, failure)
    }

    @Test
    fun `sqlite corrompido classifica como banco`() {
        val failure =
            StartupGuard.classify(
                "android.database.sqlite.SQLiteDatabaseCorruptException",
                "database disk image is malformed (code 11)",
            )
        assertEquals(StartupGuard.Failure.DATABASE_BROKEN, failure)
    }

    @Test
    fun `cura ja tentada nao tenta de novo - sem loop`() {
        assertEquals(
            StartupGuard.HealAction.NONE,
            StartupGuard.actionFor(StartupGuard.Failure.DATABASE_BROKEN, healAlreadyAttempted = true),
        )
        assertEquals(
            StartupGuard.HealAction.NONE,
            StartupGuard.actionFor(StartupGuard.Failure.SETTINGS_CORRUPT, healAlreadyAttempted = true),
        )
    }

    @Test
    fun `falha comum nao e persistencia e nao apaga nada`() {
        val failure =
            StartupGuard.classify(
                "java.lang.IllegalStateException",
                "Player is accessed on the wrong thread",
            )
        assertEquals(StartupGuard.Failure.NOT_PERSISTENCE, failure)
        assertEquals(
            StartupGuard.HealAction.NONE,
            StartupGuard.actionFor(failure, healAlreadyAttempted = false),
        )
    }

    @Test
    fun `mensagem nula nao quebra a classificacao`() {
        assertEquals(
            StartupGuard.Failure.NOT_PERSISTENCE,
            StartupGuard.classify("java.io.IOException", null),
        )
    }
}
