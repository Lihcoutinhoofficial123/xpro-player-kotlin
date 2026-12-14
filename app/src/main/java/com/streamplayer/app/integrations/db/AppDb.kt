package com.streamplayer.app.integrations.db

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

// ---------------- Entidades ----------------

/** Conta salva (espelho do wp_accounts — até 5, política em AccountsPolicy). */
@Entity(tableName = "accounts")
data class AccountEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val host: String,
    val user: String,
    val pass: String,
    val name: String,
    val expiresAt: String? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
    // Avatar do perfil (índice da paleta da tela de perfis).
    val avatarIndex: Int = 0,
)

/** Item genérico de catálogo usado por favoritos e continuar assistindo. */
@Entity(tableName = "favorites", primaryKeys = ["accountKey", "kind", "itemId"])
data class FavoriteEntity(
    // host|user
    val accountKey: String,
    // live | movie | series
    val kind: String,
    val itemId: String,
    val name: String,
    val image: String?,
    val category: String?,
    val addedAtMs: Long = System.currentTimeMillis(),
)

/** Posição de reprodução pra "continuar assistindo" (espelho do wp_resume). */
@Entity(tableName = "resume", primaryKeys = ["accountKey", "kind", "itemId"])
data class ResumeEntity(
    val accountKey: String,
    // movie | episode
    val kind: String,
    // stream_id do filme ou id do episódio
    val itemId: String,
    val seriesId: String? = null,
    val name: String,
    val image: String?,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAtMs: Long = System.currentTimeMillis(),
)

/** Cache de episódios por série (espelho do wp_serc — política em SeriesCachePolicy). */
@Entity(tableName = "series_cache")
data class SeriesCacheEntity(
    // SeriesCachePolicy.key(seriesId)
    @PrimaryKey val cacheKey: String,
    val host: String,
    val user: String,
    val recordedAtMs: Long,
    // Map<temporada, List<SlimEpisode>> serializado
    val seasonsJson: String,
)

/**
 * Cache OFFLINE-FIRST do catálogo (Room): o JSON cru das listas por conta e
 * seção (live_cats, live_items, movie_cats, movie_items, series_cats,
 * series_items). As telas abrem NA HORA do cache e atualizam da rede atrás —
 * capa e sinopse instantâneas são a prova visível nº 1 da pilha.
 */
@Entity(tableName = "catalog_cache", primaryKeys = ["accountKey", "section"])
data class CatalogCacheEntity(
    val accountKey: String,
    val section: String,
    val json: String,
    val updatedAtMs: Long = System.currentTimeMillis(),
)

/** Download de filme/episódio feito no aparelho. */
@Entity(tableName = "downloads")
data class DownloadEntity(
    // work request id ou url
    @PrimaryKey val downloadKey: String,
    val accountKey: String,
    val kind: String,
    val itemId: String,
    val name: String,
    val image: String?,
    val sourceUrl: String,
    val localPath: String?,
    val totalBytes: Long = 0,
    val downloadedBytes: Long = 0,
    // queued | running | done | failed
    val status: String = "queued",
    val createdAtMs: Long = System.currentTimeMillis(),
)

/**
 * Gravação DE VERDADE (v2.3) ou lembrete do guia, guardados pelo usuário.
 * [startMs]/[stopMs] são o horário do PROGRAMA; [recordStartMs]/[recordStopMs]
 * são a janela REAL de gravação, já com a margem das Configurações aplicada
 * (começa [marginMin] minutos antes e termina depois). Janela real zerada
 * (gravações antigas) = usar o horário do programa.
 */
@Entity(tableName = "recordings")
data class RecordingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val accountKey: String,
    val channelId: String,
    val channelName: String,
    val programmeTitle: String?,
    val startMs: Long,
    val stopMs: Long,
    val sourceUrl: String,
    val localPath: String?,
    // scheduled | recording | done | failed | reminder
    val status: String = "scheduled",
    // recording (grava o stream) | reminder (só avisa no horário)
    @ColumnInfo(defaultValue = "'recording'") val kind: String = "recording",
    // Margem aplicada ao agendar, em minutos (Configurações → Guia de TV).
    @ColumnInfo(defaultValue = "0") val marginMin: Int = 0,
    // Janela real de gravação (programa ± margem); 0 = usar startMs/stopMs.
    @ColumnInfo(defaultValue = "0") val recordStartMs: Long = 0,
    @ColumnInfo(defaultValue = "0") val recordStopMs: Long = 0,
    // Tamanho do arquivo gravado, atualizado durante e ao fim da gravação.
    @ColumnInfo(defaultValue = "0") val sizeBytes: Long = 0,
    // Duração realmente gravada (ms), fechada ao terminar/parar.
    @ColumnInfo(defaultValue = "0") val durationMs: Long = 0,
    // Motivo da falha ou aviso de gravação interrompida (arquivo parcial válido).
    val errorMessage: String? = null,
    // Logo do canal no momento do agendamento (pra lista ficar bonita offline).
    val image: String? = null,
    @ColumnInfo(defaultValue = "0") val createdAtMs: Long = System.currentTimeMillis(),
)

/** Início real da gravação (com margem); cai pro horário do programa nas antigas. */
val RecordingEntity.effectiveStartMs: Long
    get() = if (recordStartMs > 0) recordStartMs else startMs

/** Fim real da gravação (com margem); cai pro horário do programa nas antigas. */
val RecordingEntity.effectiveStopMs: Long
    get() = if (recordStopMs > 0) recordStopMs else stopMs

// ---------------- DAOs ----------------

@Dao
interface AccountDao {
    @Query("SELECT * FROM accounts ORDER BY createdAtMs ASC")
    fun observeAll(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts ORDER BY createdAtMs ASC")
    suspend fun all(): List<AccountEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(account: AccountEntity): Long

    @Query("DELETE FROM accounts WHERE host = :host AND user = :user")
    suspend fun deleteByHostUser(
        host: String,
        user: String,
    )

    @Query("UPDATE accounts SET name = :name WHERE host = :host AND user = :user")
    suspend fun rename(
        host: String,
        user: String,
        name: String,
    )

    @Query("UPDATE accounts SET avatarIndex = :avatar WHERE host = :host AND user = :user")
    suspend fun setAvatar(
        host: String,
        user: String,
        avatar: Int,
    )

    @Query("DELETE FROM accounts")
    suspend fun clear()

    /**
     * Troca a lista inteira de contas numa transação só: cair no meio
     * (crash/bateria) nunca deixa o cliente sem conta salva.
     */
    @androidx.room.Transaction
    suspend fun replaceAll(accounts: List<AccountEntity>) {
        clear()
        for (account in accounts) insert(account)
    }
}

@Dao
interface FavoriteDao {
    @Query("SELECT * FROM favorites WHERE accountKey = :accountKey ORDER BY addedAtMs DESC")
    fun observeFor(accountKey: String): Flow<List<FavoriteEntity>>

    @Query("SELECT COUNT(*) > 0 FROM favorites WHERE accountKey = :accountKey AND kind = :kind AND itemId = :itemId")
    suspend fun exists(
        accountKey: String,
        kind: String,
        itemId: String,
    ): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun add(fav: FavoriteEntity)

    @Query("DELETE FROM favorites WHERE accountKey = :accountKey AND kind = :kind AND itemId = :itemId")
    suspend fun remove(
        accountKey: String,
        kind: String,
        itemId: String,
    )
}

@Dao
interface ResumeDao {
    @Query("SELECT * FROM resume WHERE accountKey = :accountKey ORDER BY updatedAtMs DESC LIMIT 30")
    fun observeFor(accountKey: String): Flow<List<ResumeEntity>>

    @Query("SELECT * FROM resume WHERE accountKey = :accountKey AND kind = :kind AND itemId = :itemId")
    suspend fun get(
        accountKey: String,
        kind: String,
        itemId: String,
    ): ResumeEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(resume: ResumeEntity)

    @Query("DELETE FROM resume WHERE accountKey = :accountKey AND kind = :kind AND itemId = :itemId")
    suspend fun remove(
        accountKey: String,
        kind: String,
        itemId: String,
    )

    @Query("DELETE FROM resume WHERE accountKey = :accountKey")
    suspend fun clearFor(accountKey: String)
}

/** Projeção leve do cache de séries (sem o JSON das temporadas) — poda sem decodificar tudo. */
data class SeriesCacheMeta(
    val cacheKey: String,
    val host: String,
    val user: String,
    val recordedAtMs: Long,
)

@Dao
interface SeriesCacheDao {
    @Query("SELECT * FROM series_cache")
    suspend fun all(): List<SeriesCacheEntity>

    @Query("SELECT * FROM series_cache WHERE cacheKey = :key")
    suspend fun getByKey(key: String): SeriesCacheEntity?

    @Query("SELECT cacheKey, host, user, recordedAtMs FROM series_cache")
    suspend fun metaAll(): List<SeriesCacheMeta>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(entity: SeriesCacheEntity)

    @Query("DELETE FROM series_cache WHERE cacheKey = :key")
    suspend fun delete(key: String)

    @Query("DELETE FROM series_cache")
    suspend fun clear()
}

@Dao
interface CatalogCacheDao {
    @Query("SELECT * FROM catalog_cache WHERE accountKey = :accountKey AND section = :section")
    suspend fun get(
        accountKey: String,
        section: String,
    ): CatalogCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(entity: CatalogCacheEntity)

    @Query("DELETE FROM catalog_cache")
    suspend fun clear()
}

@Dao
interface DownloadDao {
    @Query("SELECT * FROM downloads ORDER BY createdAtMs DESC")
    fun observeAll(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE downloadKey = :key")
    suspend fun getByKey(key: String): DownloadEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(download: DownloadEntity)

    @Delete
    suspend fun delete(download: DownloadEntity)

    @Query("DELETE FROM downloads WHERE downloadKey = :key")
    suspend fun deleteByKey(key: String)
}

@Dao
interface RecordingDao {
    @Query("SELECT * FROM recordings ORDER BY startMs DESC")
    fun observeAll(): Flow<List<RecordingEntity>>

    @Query("SELECT * FROM recordings ORDER BY startMs ASC")
    suspend fun all(): List<RecordingEntity>

    @Query("SELECT * FROM recordings WHERE id = :id")
    suspend fun getById(id: Long): RecordingEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(recording: RecordingEntity): Long

    @Delete
    suspend fun delete(recording: RecordingEntity)

    @Query("DELETE FROM recordings WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Database(
    entities = [
        AccountEntity::class, FavoriteEntity::class, ResumeEntity::class,
        SeriesCacheEntity::class, DownloadEntity::class, RecordingEntity::class,
        CatalogCacheEntity::class,
    ],
    version = 4,
    exportSchema = false,
)
abstract class AppDb : RoomDatabase() {
    abstract fun accounts(): AccountDao

    abstract fun favorites(): FavoriteDao

    abstract fun resume(): ResumeDao

    abstract fun seriesCache(): SeriesCacheDao

    abstract fun downloads(): DownloadDao

    abstract fun recordings(): RecordingDao

    abstract fun catalogCache(): CatalogCacheDao

    companion object {
        const val DB_VERSION: Int = 4

        @Volatile private var instance: AppDb? = null

        /** v1 → v2: só CRIA a tabela do cache de catálogo (nada se perde na atualização). */
        val MIGRATION_1_2 =
            object : androidx.room.migration.Migration(1, 2) {
                override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `catalog_cache` (" +
                            "`accountKey` TEXT NOT NULL, `section` TEXT NOT NULL, " +
                            "`json` TEXT NOT NULL, `updatedAtMs` INTEGER NOT NULL, " +
                            "PRIMARY KEY(`accountKey`, `section`))",
                    )
                }
            }

        /** v2 → v3: coluna do avatar do perfil (padrão 0, nada se perde). */
        val MIGRATION_2_3 =
            object : androidx.room.migration.Migration(2, 3) {
                override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE `accounts` ADD COLUMN `avatarIndex` INTEGER NOT NULL DEFAULT 0")
                }
            }

        /**
         * v3 → v4 (gravação de verdade): só ACRESCENTA colunas em `recordings`
         * com padrões seguros — nenhuma linha é apagada ou reescrita, e as
         * gravações/lembretes antigos ganham kind='recording' e janela real
         * zerada (o motor cai pro horário do programa e reconstrói a URL da
         * conta de origem, então agendamento antigo passa a gravar de verdade).
         * Os @ColumnInfo(defaultValue) da entidade casam com estes DEFAULTs —
         * sem isso a validação do Room reprova a migração e derruba o banco.
         */
        val MIGRATION_3_4 =
            object : androidx.room.migration.Migration(3, DB_VERSION) {
                override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE `recordings` ADD COLUMN `kind` TEXT NOT NULL DEFAULT 'recording'")
                    db.execSQL("ALTER TABLE `recordings` ADD COLUMN `marginMin` INTEGER NOT NULL DEFAULT 0")
                    db.execSQL("ALTER TABLE `recordings` ADD COLUMN `recordStartMs` INTEGER NOT NULL DEFAULT 0")
                    db.execSQL("ALTER TABLE `recordings` ADD COLUMN `recordStopMs` INTEGER NOT NULL DEFAULT 0")
                    db.execSQL("ALTER TABLE `recordings` ADD COLUMN `sizeBytes` INTEGER NOT NULL DEFAULT 0")
                    db.execSQL("ALTER TABLE `recordings` ADD COLUMN `durationMs` INTEGER NOT NULL DEFAULT 0")
                    db.execSQL("ALTER TABLE `recordings` ADD COLUMN `errorMessage` TEXT")
                    db.execSQL("ALTER TABLE `recordings` ADD COLUMN `image` TEXT")
                    db.execSQL("ALTER TABLE `recordings` ADD COLUMN `createdAtMs` INTEGER NOT NULL DEFAULT 0")
                }
            }

        fun get(context: Context): AppDb =
            instance ?: synchronized(this) {
                instance ?: build(context)
            }

        private fun build(context: Context): AppDb =
            Room
                .databaseBuilder(context.applicationContext, AppDb::class.java, DB_NAME)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                .fallbackToDestructiveMigration()
                .build()
                .also { instance = it }

        private const val DB_NAME: String = "xpro.db"

        private val healAttempted =
            java.util.concurrent.atomic
                .AtomicBoolean(false)

        /** A guarda de abertura já usou a cura neste processo? (Nada de loop.) */
        fun healAlreadyAttempted(): Boolean = healAttempted.get()

        /**
         * CURA do banco quebrado (v2.1): fecha a instância, APAGA o arquivo e
         * zera a instância — o próximo acesso recria um banco limpo. Só roda
         * UMA vez por processo. O usuário perde as contas salvas/cache, mas o
         * app ABRE — estado corrompido nunca mais vira "o app nem abre".
         * Devolve true se curou.
         */
        fun healDatabase(context: Context): Boolean {
            if (!healAttempted.compareAndSet(false, true)) return false
            synchronized(this) {
                runCatching { instance?.close() }
                instance = null
            }
            return runCatching { context.applicationContext.deleteDatabase(DB_NAME) }.getOrDefault(false)
        }
    }
}

fun accountKeyOf(
    host: String,
    user: String,
): String = "$host|$user"
