package love.amon.chorus.data

import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DevicePreferencesTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun selectedSectionAndDynamicColorPersistAcrossReads() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val file = File(tempFolder.newFolder("prefs"), "device.preferences_pb")
            val prefs = DevicePreferences.create(file = file, scope = scope)

            assertEquals(DevicePreferences.DEFAULT_SECTION, prefs.selectedSection.first())
            assertFalse(prefs.useDynamicColor.first())

            prefs.setSelectedSection("library")
            prefs.setUseDynamicColor(true)
            assertEquals("library", prefs.selectedSection.first())
            assertTrue(prefs.useDynamicColor.first())
        } finally {
            scope.cancel()
        }
    }
}
