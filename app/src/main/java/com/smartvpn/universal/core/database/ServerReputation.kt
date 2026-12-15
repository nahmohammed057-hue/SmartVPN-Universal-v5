package com.smartvpn.universal.core.database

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
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "server_reputation")
data class ServerReputationEntity(
    @PrimaryKey val serverId: String,
    val avgLatencyMs: Int,
    val successRate: Float,
    val lastUpdatedTimestamp: Long
)

@Entity(tableName = "saved_servers")
data class SavedServerEntity(
    @PrimaryKey val id: String,
    val name: String,
    val serverAddress: String,
    val port: Int,
    val protocolName: String,
    val publicKey: String?,
    val privateKey: String?,
    val clientIp: String?,
    val dnsCsv: String,
    val lastPingMs: Int,
    val rawUri: String = "",
    val rawConfigText: String,
    val score: Double = 0.0,
    val successCount: Int = 0,
    val failureCount: Int = 0,
    val lastUsedAt: Long = 0L,
    val createdAt: Long
)

@Entity(tableName = "telegram_channels")
data class TelegramChannelEntity(
    @PrimaryKey val channelName: String,
    val isDefault: Boolean = false,
    val lastFetchAt: Long = 0L,
    val lastConfigCount: Int = 0
)

@Dao
interface ServerReputationDao {
    @Query("SELECT * FROM server_reputation ORDER BY successRate DESC, avgLatencyMs ASC")
    fun getAllReputations(): Flow<List<ServerReputationEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOrUpdate(entity: ServerReputationEntity)
}

@Dao
interface SavedServerDao {
    @Query("SELECT * FROM saved_servers ORDER BY score DESC, createdAt DESC")
    fun getAllServers(): Flow<List<SavedServerEntity>>

    @Query("SELECT COUNT(*) FROM saved_servers")
    suspend fun getServerCount(): Int

    @Query("SELECT * FROM saved_servers WHERE id = :id LIMIT 1")
    suspend fun getServerById(id: String): SavedServerEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertServer(entity: SavedServerEntity)

    @Query("DELETE FROM saved_servers WHERE id = :id")
    suspend fun deleteServer(id: String)
}

@Dao
interface TelegramChannelDao {
    @Query("SELECT * FROM telegram_channels ORDER BY isDefault DESC, channelName ASC")
    fun getAllChannels(): Flow<List<TelegramChannelEntity>>

    @Query("SELECT * FROM telegram_channels ORDER BY isDefault DESC, channelName ASC")
    suspend fun getAllChannelsSync(): List<TelegramChannelEntity>

    @Query("SELECT * FROM telegram_channels WHERE isDefault = 0 ORDER BY channelName ASC")
    suspend fun getCustomChannelsSync(): List<TelegramChannelEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertChannel(entity: TelegramChannelEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertChannels(entities: List<TelegramChannelEntity>)

    @Query("DELETE FROM telegram_channels WHERE isDefault = 0")
    suspend fun deleteCustomChannels()
}

@Database(
    entities = [ServerReputationEntity::class, SavedServerEntity::class, TelegramChannelEntity::class],
    version = 5,
    exportSchema = false
)
abstract class SmartVpnDatabase : RoomDatabase() {
    abstract fun serverReputationDao(): ServerReputationDao
    abstract fun savedServerDao(): SavedServerDao
    abstract fun telegramChannelDao(): TelegramChannelDao

    companion object {
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE saved_servers ADD COLUMN rawUri TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE saved_servers ADD COLUMN score REAL NOT NULL DEFAULT 0.0")
                db.execSQL("ALTER TABLE saved_servers ADD COLUMN successCount INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE saved_servers ADD COLUMN failureCount INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE saved_servers ADD COLUMN lastUsedAt INTEGER NOT NULL DEFAULT 0")
            }
        }

        @Volatile
        private var INSTANCE: SmartVpnDatabase? = null

        fun getInstance(context: Context): SmartVpnDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    SmartVpnDatabase::class.java,
                    "smartvpn_universal.db"
                )
                    .addMigrations(MIGRATION_4_5)
                    .fallbackToDestructiveMigration(true)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
