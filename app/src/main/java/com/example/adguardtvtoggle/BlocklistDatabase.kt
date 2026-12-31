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
    }
}

@Dao
interface BlocklistDao {
    @Query("SELECT domain FROM blocked_domains")
    suspend fun getAllDomains(): List<String>

    @Query("SELECT COUNT(*) FROM blocked_domains")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(domains: List<BlockedDomain>)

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

        suspend fun seedDefaultsIfEmpty(context: Context, defaults: Set<String>) {
            val dao = getInstance(context).blocklistDao()
            if (dao.count() == 0 && defaults.isNotEmpty()) {
                val now = System.currentTimeMillis()
                val entities = defaults.map { domain ->
                    BlockedDomain(
                        domain = domain.lowercase(),
                        source = BlockedDomain.SOURCE_DEFAULT,
                        updatedAt = now
                    )
                }
                dao.insertAll(entities)
            }
        }

        suspend fun getEffectiveBlocklist(context: Context): Set<String> {
            return getInstance(context).blocklistDao().getAllDomains().toHashSet()
        }
    }
}
