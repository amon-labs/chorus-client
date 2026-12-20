package love.amon.chorus.data

import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Entity
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.room3.Upsert
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import java.io.File
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import love.amon.chorus.runtime.AccountId

/**
 * Minimal bootstrap table proving Room 3 + BundledSQLiteDriver reactive queries and
 * per-account database isolation. Product domain tables arrive in subsequent issues.
 */
@Entity(tableName = "foundation_metadata")
data class FoundationMetadataEntity(@PrimaryKey val key: String, val value: String, val updatedAtEpochMs: Long)

@Dao
interface FoundationMetadataDao {
    @Query("SELECT * FROM foundation_metadata ORDER BY key ASC")
    fun observeAll(): Flow<List<FoundationMetadataEntity>>

    @Query("SELECT * FROM foundation_metadata WHERE key = :key LIMIT 1")
    suspend fun getByKey(key: String): FoundationMetadataEntity?

    @Upsert
    suspend fun upsert(entity: FoundationMetadataEntity)
}

@Database(
    entities = [FoundationMetadataEntity::class],
    version = 1,
    exportSchema = true
)
abstract class AccountDatabase : RoomDatabase() {
    abstract fun foundationMetadataDao(): FoundationMetadataDao
}

interface AccountDatabaseFactory {
    fun open(accountId: AccountId): AccountDatabase
}

class BundledAccountDatabaseFactory(
    private val storageRoot: File,
    private val queryCoroutineContext: CoroutineContext = Dispatchers.IO,
    private val driver: SQLiteDriver = BundledSQLiteDriver()
) : AccountDatabaseFactory {
    override fun open(accountId: AccountId): AccountDatabase {
        val accountDir = File(storageRoot, "accounts/${accountId.storageKey()}")
        check(accountDir.exists() || accountDir.mkdirs()) {
            "Failed to create account database directory: ${accountDir.absolutePath}"
        }
        val databaseFile = File(accountDir, "chorus.db")
        return Room.databaseBuilder<AccountDatabase>(
            name = databaseFile.absolutePath
        )
            .setDriver(driver)
            .setQueryCoroutineContext(queryCoroutineContext)
            .build()
    }
}
