package com.cyndyr.crossworlds.runtime

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.cyndyr.crossworlds.data.GameEngine
import net.perfectdreams.butterscotch.android.ButterscotchRenderController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BackendRefactorRegressionTest {

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun backendContractContainsOnlyButterscotchMandatoryAndLibretroOptional() {
        val ids = BackendId.entries
        assertEquals(listOf(BackendId.BUTTERSCOTCH, BackendId.LIBRETRO), ids)
        assertTrue(BackendId.BUTTERSCOTCH.isMandatory)
        assertFalse(BackendId.LIBRETRO.isMandatory)

        assertEquals(BackendId.BUTTERSCOTCH, BackendId.forEngine(GameEngine.GAMEMAKER))
        assertEquals(BackendId.BUTTERSCOTCH, BackendId.forEngine(GameEngine.UNITY))
        assertEquals(BackendId.BUTTERSCOTCH, BackendId.forEngine(GameEngine.UNKNOWN))

        val managerBackends = CrossworldsBackendManager.allBackends.map { it.id }
        assertEquals(listOf(BackendId.BUTTERSCOTCH, BackendId.LIBRETRO), managerBackends)
    }

    @Test
    fun libretroRemainsOptionalAndReportsNotInstalledWhenAbsent() {
        val status = LibretroOptionalBackend.availability(context)
        assertEquals(BackendId.LIBRETRO, status.id)
        assertFalse(status.isMandatory)
        assertEquals(BackendAvailability.OPTIONAL_NOT_INSTALLED, status.availability)
    }

    @Test
    fun packageManagerExcludesWineAndBox64TypesAndFailsClosed() {
        assertEquals(
            listOf(
                BackendPackageType.BUTTERSCOTCH,
                BackendPackageType.LIBRETRO_FRONTEND,
                BackendPackageType.LIBRETRO_CORE
            ),
            BackendPackageType.entries
        )
        assertNull(BackendPackageType.fromKey("wine"))
        assertNull(BackendPackageType.fromKey("box64"))
        assertNull(BackendPackageType.fromKey("dxvk"))
        assertNull(BackendPackageType.fromKey("vkd3d_proton"))
        assertNull(BackendPackageType.fromKey("d8vk"))

        assertFalse(BackendPackageManager.hasTrustedSigningKeys())

        val noticeNames = BackendPackageManager.licenseNotices.map { it.componentName.lowercase() }
        assertTrue(noticeNames.any { it.contains("butterscotch") })
        assertTrue(noticeNames.any { it.contains("libretro") })
        assertFalse(noticeNames.any { it.contains("wine") || it.contains("box64") || it.contains("dxvk") })
    }

    @Test
    fun butterscotchOsSpoofingConstantsPreserved() {
        assertEquals(0, ButterscotchRenderController.OS_WINDOWS)
        assertEquals(4, ButterscotchRenderController.OS_ANDROID)
        assertEquals(6, ButterscotchRenderController.OS_LINUX)
    }

    @Test
    fun sharedGraphicsCapabilitiesProbeSucceeds() {
        val caps = DeviceGraphicsCapabilities.probe(context)
        assertNotNull(caps)
        assertTrue(caps.glesLabel.startsWith("OpenGL ES "))
        assertTrue(caps.vulkanLabel.isNotBlank())
        assertTrue(caps.cpuCores >= 1)
    }
}
