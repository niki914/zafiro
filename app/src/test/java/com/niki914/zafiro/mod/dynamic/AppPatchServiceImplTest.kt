// WHY: 保护：app-patch 一次性同意门——拒绝时不得建套件且不置位，同意后置位，后续 create 跳过询问；门被绕过会让未授权的动态 Hook 直接生效。
package com.niki914.zafiro.mod.dynamic

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.niki914.dexcompiler.CompileResult
import com.niki914.dexcompiler.DexCompiler
import com.niki914.xsettings.XSettings
import com.niki914.zafiro.api.AgentControl
import com.niki914.zafiro.api.Approver
import com.niki914.zafiro.api.PatchOpResult
import com.niki914.zafiro.api.PatchTarget
import com.niki914.zafiro.api.model.AgentState
import com.niki914.zafiro.api.model.ApprovalDecision
import com.niki914.zafiro.api.model.ApprovalRequest
import com.niki914.zafiro.service.ServiceRegistry
import com.niki914.zafiro.service.installService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppPatchServiceImplTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @After
    fun tearDown() {
        ServiceRegistry.clearForTest()
    }

    private class FakeAgentControl(
        private val decide: suspend () -> ApprovalDecision,
    ) : AgentControl {
        override val status = MutableStateFlow<AgentState>(AgentState.Idle())
        override fun stop() {}
        override fun addApprover(approver: Approver) {}
        override fun removeApprover(approver: Approver) {}
        override suspend fun decideApproval(request: ApprovalRequest): ApprovalDecision = decide()
    }

    private class FakeSettings(granted: Boolean) : XSettings {
        override val floatingBallAutoExpand = MutableStateFlow(false)
        override val appLanguageTag = MutableStateFlow("")
        override val appPatchConsentGranted = MutableStateFlow(granted)

        override suspend fun setAppPatchConsentGranted(granted: Boolean) {
            appPatchConsentGranted.value = granted
        }
    }

    private val fakeCompiler = object : DexCompiler {
        override var toolchainFingerprint: String = "test-toolchain"
        override fun warmUp() {}
        override suspend fun compile(sources: Map<String, String>): CompileResult =
            error("unused")
        override fun release() {}
    }

    private fun newService(
        settings: FakeSettings,
        askConsent: suspend () -> ApprovalDecision,
    ): Pair<AppPatchServiceImpl, HookStore> {
        val context: Context = ApplicationProvider.getApplicationContext()
        val store = HookStore(tempFolder.newFolder("dynamic_hooks"))
        val manager = HookManager(context = context, compiler = fakeCompiler, store = store)
        installService<XSettings>(settings)
        installService<AgentControl>(FakeAgentControl(askConsent))
        return AppPatchServiceImpl(manager = manager) to store
    }

    @Test
    fun createSuite_deniedConsentCreatesNothingAndDoesNotPersistGrant() = runBlocking {
        val settings = FakeSettings(granted = false)
        var askCount = 0
        val (service, store) = newService(settings) {
            askCount++
            ApprovalDecision.Deny
        }

        val result = service.createSuite(
            name = "denied-suite",
            targets = listOf(PatchTarget("com.example.target")),
        )

        assertTrue(result is PatchOpResult.Failure)
        assertEquals("CONSENT_DENIED", (result as PatchOpResult.Failure).code)
        assertEquals(1, askCount)
        assertNull(store.getManifest("denied-suite"))
        assertEquals(false, settings.appPatchConsentGranted.value)
    }

    @Test
    fun createSuite_allowedConsentPersistsAndSkipsLaterAsks() = runBlocking {
        val settings = FakeSettings(granted = false)
        var askCount = 0
        val (service, store) = newService(settings) {
            askCount++
            ApprovalDecision.Allow
        }

        val first = service.createSuite(
            name = "first-suite",
            targets = listOf(PatchTarget("com.example.target")),
        )
        val second = service.createSuite(
            name = "second-suite",
            targets = listOf(PatchTarget("com.niki914.zafiro")),
        )

        assertTrue(first is PatchOpResult.Success)
        assertTrue(second is PatchOpResult.Success)
        assertEquals(1, askCount)
        assertEquals(true, settings.appPatchConsentGranted.value)
        assertTrue(store.getManifest("second-suite") != null)
    }
}
