package com.niki914.zafiro.app

import android.content.Intent
import android.os.Bundle
import android.view.MotionEvent
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.niki914.logging.Logger
import com.niki914.uikit.infra.GlobalTouchDispatcher
import com.niki914.zafiro.api.telemetry.Metrics
import com.niki914.zafiro.app.crash.CrashRecorder
import com.niki914.zafiro.app.ui.ZafiroApp
import com.niki914.zafiro.app.ui.model.AppLaunchDecision
import com.niki914.zafiro.app.ui.model.ThemeController
import com.niki914.zafiro.business.application.ApplicationService
import com.niki914.zafiro.repo.XRepo
import com.niki914.zafiro.service.findService
import com.niki914.zafiro.service.requireService
import kotlinx.coroutines.runBlocking

class MainActivity : AppCompatActivity() {
    private fun applyLanguageTag(tag: String) {
        AppCompatDelegate.setApplicationLocales(
            if (tag.isBlank()) {
                LocaleListCompat.getEmptyLocaleList()
            } else {
                LocaleListCompat.forLanguageTags(tag)
            },
        )
    }

    // WHY: ActivityResultLauncher must be registered before STARTED, then handed to ApplicationService.
    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        requireService<ApplicationService>().onRuntimePermissionResult(granted)
    }


    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        Metrics.markColdStart("launcher")
        enableEdgeToEdge()

        requireService<ApplicationService>()
            .installPermissionLauncher(permissionLauncher)
        val startupAssistantUi = resolveStartupAssistantUi()
        val launchDecision = runBlocking {
            val decision = AppLaunchDecision.resolve(startupAssistantUi)
            // WHY: load theme preference synchronously before first frame to avoid a dark-mode flash.
            ThemeController.load()
            // WHY: hydrate settings flows synchronously on cold start so first frame has true values.
            runCatching { XRepo.hydrateSettings() }
                .onFailure { Logger.w("niki914_zafiro_Main", "hydrate failed ${it.message}") }
            decision
        }
        applyLanguageTag(launchDecision.languageTag)
        // WHY: consume startup crash before setContent (after locale is applied) so early-crash reports still surface in the right language.
        CrashRecorder.consumeStartupCrash(this)

        handleIncomingIntent(intent)

        setContent {
            ZafiroApp(
                startupAssistantUi = startupAssistantUi,
                launchDecision = launchDecision,
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val targetConversationId =
            intent?.getStringExtra(ApplicationService.EXTRA_TARGET_CONVERSATION_ID)
        findService<ApplicationService>()?.handleNavigationIntent(targetConversationId)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        GlobalTouchDispatcher.dispatch(ev)
        return super.dispatchTouchEvent(ev)
    }

    override fun onResume() {
        super.onResume()
    }
}
