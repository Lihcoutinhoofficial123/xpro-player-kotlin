package com.streamplayer.core

/**
 * Guarda de abertura (v2.1): NENHUM estado persistido pode impedir o app de
 * abrir. Na v2, um estado gravado na primeira sessão envenenou as aberturas
 * seguintes (o app "nem abre mais"): as leituras de abertura (contas do Room,
 * fluxos do DataStore) não tinham rede de proteção — qualquer falha de
 * persistência virava crash em loop, sem caminho de recuperação.
 *
 * Esta classe é a parte PURA da defesa (a parte Android — apagar o arquivo,
 * recriar a instância — fica no app): ela CLASSIFICA a falha de persistência
 * e decide a ação de cura. Regras:
 * - Arquivo de configurações corrompido → descartar as configurações (o
 *   DataStore também ganha um CorruptionHandler que faz isso sozinho; isto é
 *   a segunda rede).
 * - Banco com integridade quebrada (migração que não bate, hash de identidade
 *   do Room divergente, SQLite corrompido) → descartar o banco UMA vez e
 *   recriar do zero: o usuário perde as contas salvas, mas o app ABRE.
 * - Cura já tentada neste processo → não tentar de novo (nada de loop):
 *   segue com os padrões e o app abre vazio.
 * - Falha que não é de persistência → não é da guarda: propaga.
 */
object StartupGuard {
    enum class Failure {
        SETTINGS_CORRUPT,
        DATABASE_BROKEN,
        NOT_PERSISTENCE,
    }

    enum class HealAction {
        /** Apagar o arquivo de configurações e seguir com os padrões. */
        WIPE_SETTINGS,

        /** Apagar o banco local e recriar: abre sem contas/cache, mas abre. */
        WIPE_DATABASE,

        /** Não curar (não é persistência, ou a cura deste processo já foi usada): seguir com padrões. */
        NONE,
    }

    /**
     * Classifica pela classe da exceção e pela mensagem (sem depender de
     * tipos do Android/Room/DataStore — o app passa os textos).
     */
    fun classify(
        exceptionClassName: String,
        message: String?,
    ): Failure {
        val msg = message.orEmpty()
        return when {
            exceptionClassName.contains("CorruptionException") -> Failure.SETTINGS_CORRUPT
            msg.contains("cannot verify the data integrity") -> Failure.DATABASE_BROKEN
            msg.contains("Migration didn't properly handle") -> Failure.DATABASE_BROKEN
            msg.contains("Room cannot verify") -> Failure.DATABASE_BROKEN
            exceptionClassName.contains("SQLite") -> Failure.DATABASE_BROKEN
            exceptionClassName.contains("IllegalStateException") && msg.contains("Room") -> Failure.DATABASE_BROKEN
            else -> Failure.NOT_PERSISTENCE
        }
    }

    /** Ação de cura pra uma falha, dado se ESTE processo já tentou curar uma vez. */
    fun actionFor(
        failure: Failure,
        healAlreadyAttempted: Boolean,
    ): HealAction {
        if (healAlreadyAttempted) return HealAction.NONE
        return when (failure) {
            Failure.SETTINGS_CORRUPT -> HealAction.WIPE_SETTINGS
            Failure.DATABASE_BROKEN -> HealAction.WIPE_DATABASE
            Failure.NOT_PERSISTENCE -> HealAction.NONE
        }
    }
}
