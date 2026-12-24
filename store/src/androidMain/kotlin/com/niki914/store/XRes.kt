package com.niki914.store

import android.content.Context

enum class HostApp(val packageName: String) {
    Breeno("com.heytap.speechassist"),
    XiaoAi("com.miui.voiceassist");

    companion object {
        fun fromPackageName(packageName: String?): HostApp? {
            return entries.firstOrNull { it.packageName == packageName }
        }

        val packageNames: List<String>
            get() = entries.map(HostApp::packageName)
    }
}

object XValues {

    val appList: List<String>
        get() = HostApp.packageNames

    enum class AppType { Me, Host, Unknown }

    private const val APP_PACKAGE_NAME = "com.niki914.zafiro"

    fun getAppTypeOf(context: Context): AppType = when {
        context.packageName in appList -> AppType.Host
        context.packageName == APP_PACKAGE_NAME ||
                context.packageName.startsWith("$APP_PACKAGE_NAME.") -> AppType.Me

        else -> AppType.Unknown
    }
}

object IpcContract {
    enum class Method(val wireName: String) {
        GET_STORE("get_store"),
        MUTATE_STORE("mutate_store"),
        POST_NOTIFICATION("post_notification");
    }
}
