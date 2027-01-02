package com.example.adguardtvtoggle

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction

@Entity(tableName = "blocked_domains")
data class BlockedDomain(
    @PrimaryKey val domain: String,
    val source: String = SOURCE_DEFAULT,
    val updatedAt: Long = System.currentTimeMillis()
) {
    companion object {
        const val SOURCE_DEFAULT = "default"
        const val SOURCE_ADAWAY = "adaway"
        const val SOURCE_USER = "user"
        const val SOURCE_SEED = "seed"
        const val SOURCE_WHITELIST = "whitelist"
    }
}

@Dao
interface BlocklistDao {
    @Query("SELECT domain FROM blocked_domains")
    suspend fun getAllDomains(): List<String>

    @Query("SELECT domain FROM blocked_domains WHERE source = :source ORDER BY updatedAt DESC")
    suspend fun getDomainsBySource(source: String): List<String>

    @Query("SELECT COUNT(*) FROM blocked_domains")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(domains: List<BlockedDomain>)

    @Query("DELETE FROM blocked_domains WHERE domain = :domain")
    suspend fun deleteDomain(domain: String)

    @Query("DELETE FROM blocked_domains WHERE source = :source")
    suspend fun deleteBySource(source: String)

    @Transaction
    suspend fun replaceSourceDomains(source: String, domains: List<BlockedDomain>) {
        deleteBySource(source)
        if (domains.isNotEmpty()) {
            domains.chunked(BATCH_SIZE).forEach { chunk ->
                insertAll(chunk)
            }
        }
    }

    companion object {
        private const val BATCH_SIZE = 500
    }
}

@Database(
    entities = [BlockedDomain::class],
    version = 1,
    exportSchema = false
)
abstract class BlocklistDatabase : RoomDatabase() {
    abstract fun blocklistDao(): BlocklistDao

    companion object {
        private const val DB_NAME = "adzero_blocklist.db"

        @Volatile
        private var instance: BlocklistDatabase? = null

        fun getInstance(context: Context): BlocklistDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    BlocklistDatabase::class.java,
                    DB_NAME
                ).build().also { instance = it }
            }
        }

        val defaultBlocklistSeeds = setOf(
            "doubleclick.net",
            "googlesyndication.com",
            "googleadservices.com",
            "pagead2.googlesyndication.com",
            "imasdk.googleapis.com",
            "hesads.akamaized.net",
            "assets.adobedtm.com",
            "demdex.net",
            "inmobi.com",
            "applovin.com",
            "shifu.hotstarext.com",
            "hotstarext.com",
            "bifrost-api.hotstar.com",
            "img1.hotstarext.com"
        )

        suspend fun seedDefaultsIfEmpty(context: Context, defaults: Set<String>) {
            val dao = getInstance(context).blocklistDao()
            val existing = dao.getAllDomains().toHashSet()
            val now = System.currentTimeMillis()

            val userRules = dao.getDomainsBySource(BlockedDomain.SOURCE_USER)
            userRules.forEach { domain ->
                if (defaults.contains(domain)) {
                    dao.deleteDomain(domain)
                    dao.insertAll(listOf(BlockedDomain(domain, BlockedDomain.SOURCE_SEED, now)))
                }
            }

            val missing = defaults.filter { !existing.contains(it.lowercase()) }
            if (missing.isNotEmpty()) {
                val entities = missing.map { domain ->
                    BlockedDomain(
                        domain = domain.lowercase(),
                        source = BlockedDomain.SOURCE_SEED,
                        updatedAt = now
                    )
                }
                dao.insertAll(entities)
            }
        }

        suspend fun getEffectiveBlocklist(context: Context): Set<String> {
            return getInstance(context).blocklistDao().getAllDomains().toHashSet()
        }

        suspend fun getCustomDomains(context: Context): List<String> {
            return getInstance(context).blocklistDao().getDomainsBySource(BlockedDomain.SOURCE_USER)
        }

        suspend fun getCustomAndSeedDomains(context: Context): List<BlockedDomain> {
            val dao = getInstance(context).blocklistDao()
            val user = dao.getDomainsBySource(BlockedDomain.SOURCE_USER)
            val seed = dao.getDomainsBySource(BlockedDomain.SOURCE_SEED)
            val defaultList = dao.getDomainsBySource(BlockedDomain.SOURCE_DEFAULT)
            return (user.map { BlockedDomain(it, BlockedDomain.SOURCE_USER) } +
                    seed.map { BlockedDomain(it, BlockedDomain.SOURCE_SEED) } +
                    defaultList.map { BlockedDomain(it, BlockedDomain.SOURCE_SEED) }).sortedBy { it.domain }
        }

        suspend fun addCustomDomain(context: Context, rawDomain: String): Boolean {
            val cleaned = rawDomain.trim().lowercase().trimEnd('.')
            if (cleaned.isEmpty() || !cleaned.contains('.') || cleaned.contains(':')) return false
            val dao = getInstance(context).blocklistDao()
            val entity = BlockedDomain(
                domain = cleaned,
                source = BlockedDomain.SOURCE_USER,
                updatedAt = System.currentTimeMillis()
            )
            dao.insertAll(listOf(entity))
            return true
        }

        suspend fun removeCustomDomain(context: Context, rawDomain: String) {
            val cleaned = rawDomain.trim().lowercase().trimEnd('.')
            getInstance(context).blocklistDao().deleteDomain(cleaned)
        }

        suspend fun seedWhitelistDefaultsIfEmpty(context: Context, defaults: Set<String>) {
            val dao = getInstance(context).blocklistDao()
            val existing = dao.getDomainsBySource(BlockedDomain.SOURCE_WHITELIST)
            if (existing.isEmpty() && defaults.isNotEmpty()) {
                val now = System.currentTimeMillis()
                val entities = defaults.map { domain ->
                    BlockedDomain(
                        domain = domain.lowercase(),
                        source = BlockedDomain.SOURCE_WHITELIST,
                        updatedAt = now
                    )
                }
                dao.insertAll(entities)
            }
        }

        suspend fun getEffectiveWhitelist(context: Context): Set<String> {
            return getInstance(context).blocklistDao().getDomainsBySource(BlockedDomain.SOURCE_WHITELIST).toHashSet()
        }

        suspend fun addWhitelistDomain(context: Context, rawDomain: String): Boolean {
            val cleaned = rawDomain.trim().lowercase().trimEnd('.')
            if (cleaned.isEmpty() || !cleaned.contains('.') || cleaned.contains(':')) return false
            val dao = getInstance(context).blocklistDao()
            val entity = BlockedDomain(
                domain = cleaned,
                source = BlockedDomain.SOURCE_WHITELIST,
                updatedAt = System.currentTimeMillis()
            )
            dao.insertAll(listOf(entity))
            return true
        }

        suspend fun removeWhitelistDomain(context: Context, rawDomain: String) {
            val cleaned = rawDomain.trim().lowercase().trimEnd('.')
            getInstance(context).blocklistDao().deleteDomain(cleaned)
        }
    }
}
