package com.niki914.zafiro.app.telemetry

import com.niki914.zafiro.app.ui.nav.BuiltinToolGroupDetailPage
import com.niki914.zafiro.app.ui.nav.ConfigurePage
import com.niki914.zafiro.app.ui.nav.ConversationHistoryPage
import com.niki914.zafiro.app.ui.nav.CustomPyToolDetailPage
import com.niki914.zafiro.app.ui.nav.CustomPyToolsPage
import com.niki914.zafiro.app.ui.nav.DonePage
import com.niki914.zafiro.app.ui.nav.EnvContextVariableDetailPage
import com.niki914.zafiro.app.ui.nav.ExecutionRuleDetailPage
import com.niki914.zafiro.app.ui.nav.FloatingBallSettingsPage
import com.niki914.zafiro.app.ui.nav.HomePage
import com.niki914.zafiro.app.ui.nav.MarkdownScalePage
import com.niki914.zafiro.app.ui.nav.MaskingRuleDetailPage
import com.niki914.zafiro.app.ui.nav.McpServerDetailPage
import com.niki914.zafiro.app.ui.nav.OnboardingPreferencesPage
import com.niki914.zafiro.app.ui.nav.OnboardingThemePage
import com.niki914.zafiro.app.ui.nav.PromptEditPage
import com.niki914.zafiro.app.ui.nav.ProviderPickPage
import com.niki914.zafiro.app.ui.nav.QuickPromptDetailPage
import com.niki914.zafiro.app.ui.nav.SavedConfigDetailPage
import com.niki914.zafiro.app.ui.nav.SavedConfigPromptEditPage
import com.niki914.zafiro.app.ui.nav.SettingsDetailPage
import com.niki914.zafiro.app.ui.nav.SettingsHomePage
import com.niki914.zafiro.app.ui.nav.SettingsProviderPickPage
import com.niki914.zafiro.app.ui.nav.SkillDetailPage
import com.niki914.zafiro.app.ui.nav.StartupPage
import com.niki914.zafiro.app.ui.nav.TakeoverRuleDetailPage
import com.niki914.zafiro.app.ui.nav.TextActionDetailPage
import com.niki914.zafiro.app.ui.nav.ThemeStylesPage
import com.niki914.zafiro.app.ui.nav.ViewerPage
import com.niki914.zafiro.app.ui.nav.VirtualDisplayPage
import com.niki914.zafiro.app.ui.nav.ZafiroPage

internal fun ZafiroPage.toTelemetryName(): String = when (this) {
    StartupPage -> "StartupPage"
    OnboardingThemePage -> "OnboardingThemePage"
    ProviderPickPage -> "ProviderPickPage"
    SettingsProviderPickPage -> "SettingsProviderPickPage"
    is ConfigurePage -> "ConfigurePage"
    is SavedConfigDetailPage -> "SavedConfigDetailPage"
    DonePage -> "DonePage"
    OnboardingPreferencesPage -> "OnboardingPreferencesPage"
    HomePage -> "HomePage"
    ConversationHistoryPage -> "ConversationHistoryPage"
    SettingsHomePage -> "SettingsHomePage"
    is SettingsDetailPage -> "Settings_${group.name}"
    is McpServerDetailPage -> "McpServerDetailPage"
    is QuickPromptDetailPage -> "QuickPromptDetailPage"
    is TextActionDetailPage -> "TextActionDetailPage"
    is ExecutionRuleDetailPage -> "ExecutionRuleDetailPage"
    is TakeoverRuleDetailPage -> "TakeoverRuleDetailPage"
    is MaskingRuleDetailPage -> "MaskingRuleDetailPage"
    PromptEditPage -> "PromptEditPage"
    is EnvContextVariableDetailPage -> "EnvContextVariableDetailPage"
    is SavedConfigPromptEditPage -> "SavedConfigPromptEditPage"
    CustomPyToolsPage -> "CustomPyToolsPage"
    is CustomPyToolDetailPage -> "CustomPyToolDetailPage"
    is SkillDetailPage -> "SkillDetailPage"
    is BuiltinToolGroupDetailPage -> "BuiltinToolGroupDetailPage"
    MarkdownScalePage -> "MarkdownScalePage"
    ThemeStylesPage -> "ThemeStylesPage"
    FloatingBallSettingsPage -> "FloatingBallSettingsPage"
    is ViewerPage -> "ViewerPage"
    is VirtualDisplayPage -> "VirtualDisplayPage"
}
