package love.amon.chorus.data

import androidx.sqlite.SQLiteDriver
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import love.amon.chorus.runtime.AccountId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AccountDatabaseTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    /**
     * `androidx.sqlite:sqlite-bundled-jvm:2.7.1` bundles native SQLite libraries for
     * `linux_x64`, `linux_arm64`, `osx_arm64`, and `windows_x64`, but omits `osx_x64`
     * (Intel macOS). On Intel macOS host JVM tests, fall back to Robolectric's
     * [AndroidSQLiteDriver] so Room 3 reactive Flow and per-account isolation still execute
     * against a real SQLite engine; Linux CI and Apple Silicon hosts exercise
     * [BundledSQLiteDriver] directly.
     */
    private fun hostTestDriver(): SQLiteDriver {
        val osName = System.getProperty("os.name").orEmpty().lowercase()
        val osArch = System.getProperty("os.arch").orEmpty().lowercase()
        val isIntelMac = osName.contains("mac") && (osArch == "x86_64" || osArch == "amd64")
        return if (isIntelMac) AndroidSQLiteDriver() else BundledSQLiteDriver()
    }

    @Test
    fun reactiveFlowEmitsUpdatesOnUpsert() = runBlocking {
        val factory = BundledAccountDatabaseFactory(
            storageRoot = tempFolder.newFolder("room"),
            driver = hostTestDriver()
        )
        val db = factory.open(AccountId("account-reactive"))
        try {
            val dao = db.foundationMetadataDao()
            assertEquals(emptyList<FoundationMetadataEntity>(), dao.observeAll().first())

            val observedUpdate = async {
                dao.observeAll().first { rows -> rows.any { it.key == "bootstrap.check" } }
            }

            dao.upsert(
                FoundationMetadataEntity(
                    key = "bootstrap.check",
                    value = "verified",
                    updatedAtEpochMs = 1_700_000_000_000L
                )
            )

            val rows = withTimeout(5_000) { observedUpdate.await() }
            assertEquals(1, rows.size)
            assertEquals("verified", rows.single().value)
        } finally {
            db.close()
        }
    }

    @Test
    fun perAccountDatabasesAreIsolatedOnDisk() = runBlocking {
        val root = tempFolder.newFolder("room-isolated")
        val factory = BundledAccountDatabaseFactory(
            storageRoot = root,
            driver = hostTestDriver()
        )
        val accountA = AccountId("account-alpha")
        val accountB = AccountId("account-beta")
        assertNotEquals(accountA.storageKey(), accountB.storageKey())

        val dbA = factory.open(accountA)
        val dbB = factory.open(accountB)
        try {
            dbA.foundationMetadataDao().upsert(
                FoundationMetadataEntity(
                    key = "owner",
                    value = "alpha-only",
                    updatedAtEpochMs = 1L
                )
            )

            assertEquals("alpha-only", dbA.foundationMetadataDao().getByKey("owner")?.value)
            assertTrue(dbB.foundationMetadataDao().observeAll().first().isEmpty())
        } finally {
            dbA.close()
            dbB.close()
        }
    }
}
