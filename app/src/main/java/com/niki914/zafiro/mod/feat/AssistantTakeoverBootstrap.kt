package com.niki914.zafiro.mod.feat

import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Resources
import com.niki914.logging.Logger
import com.niki914.store.HostApp
import com.niki914.store.XValues
import com.niki914.xposed.runtime.runtime.Hook
import com.niki914.xposed.runtime.runtime.Runtime
import com.niki914.xposed.runtime.runtime.RuntimeBootstrap
import com.niki914.zafiro.app.BuildConfig
import com.niki914.zafiro.app.R
import com.niki914.zafiro.app.getInstalledPackageVersion
import com.niki914.zafiro.mod.feat.hyper.XiaoaiChatHook
import com.niki914.zafiro.mod.feat.oppo.BreenoHook
import com.niki914.zafiro.repo.XIpcDomainSettingsStore
import com.niki914.zafiro.repo.XRepo
import com.niki914.zafiro.runtime.client.AgentRuntimeClient
import de.robv.android.xposed.callbacks.XC_LoadPackage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.IOException

object AssistantTakeoverBootstrap {

    private const val LOG_TAG = "niki914_zafiro_AssistantTakeoverBootstrap"

    fun attach(
        context: Context,
        params: XC_LoadPackage.LoadPackageParam,
        scope: CoroutineScope
    ) {
        if (params.processName != params.packageName || params.packageName !in XValues.appList) {
            return
        }

        val client = AgentRuntimeClient(context)
        XRepo.init(context, XIpcDomainSettingsStore(client))

        val config = loadConfigFromRaw(context, params.packageName) ?: return
        // WHY: BaseConfigProvider expects the nested "config" object rather than the top-level wrapper.
        val nestedConfig = config["config"] as? JsonObject
        if (nestedConfig == null) {
            Logger.w(LOG_TAG, "no nested config object found for package=${params.packageName}")
            return
        }
        BaseConfigProvider.config = nestedConfig
        installHostHook(params, scope, client)
        // WHY: warm the binder now so first-turn cold start overlaps user speaking instead of blocking resolveTakeover's ensureConnected.
        scope.launch { client.ensureConnected() }
    }

    private fun loadConfigFromRaw(context: Context, targetPkg: String): JsonObject? {
        // WHY: host process resources cannot resolve Zafiro R.raw.* IDs, so load them via Zafiro's package context.
        val moduleContext = try {
            context.createPackageContext(BuildConfig.APPLICATION_ID, 0)
        } catch (e: PackageManager.NameNotFoundException) {
            Logger.w(LOG_TAG, "cannot create module package context", e)
            return null
        }
        val versionsRawId = versionsRawIdFor(targetPkg) ?: run {
            Logger.w(LOG_TAG, "no raw config for package=$targetPkg")
            return null
        }
        val supportedVersions = readVersions(moduleContext, versionsRawId) ?: return null
        val installedVersion = context.getInstalledPackageVersion(targetPkg)?.versionCode
        if (installedVersion == null) {
            Logger.w(LOG_TAG, "cannot get installed version for package=$targetPkg")
            return null
        }
        val nearestVersion = nearestVersionCode(installedVersion, supportedVersions) ?: run {
            Logger.w(LOG_TAG, "no supported version found for package=$targetPkg")
            return null
        }
        Logger.i(
            LOG_TAG,
            "config source: installed=$installedVersion nearest=$nearestVersion supported=$supportedVersions"
        )
        val configRawId = configRawIdFor(targetPkg, nearestVersion) ?: run {
            Logger.w(LOG_TAG, "no config mapping for package=$targetPkg version=$nearestVersion")
            return null
        }
        return readConfig(moduleContext, configRawId)
    }

    private fun versionsRawIdFor(pkg: String): Int? = when (pkg) {
        "com.heytap.speechassist" -> R.raw.com_heytap_speechassist_versions
        "com.miui.voiceassist" -> R.raw.com_miui_voiceassist_versions
        else -> null
    }

    private fun configRawIdFor(pkg: String, versionCode: Long): Int? = when (pkg) {
        "com.heytap.speechassist" -> when (versionCode) {
            120803L -> R.raw.com_heytap_speechassist_120803_config
            120906L -> R.raw.com_heytap_speechassist_120906_config
            120909L -> R.raw.com_heytap_speechassist_120909_config
            130302L -> R.raw.com_heytap_speechassist_130302_config
            130305L -> R.raw.com_heytap_speechassist_130305_config
            130403L -> R.raw.com_heytap_speechassist_130403_config
            130502L -> R.raw.com_heytap_speechassist_130502_config
            else -> null
        }

        "com.miui.voiceassist" -> when (versionCode) {
            507013003L -> R.raw.com_miui_voiceassist_507013003_config
            else -> null
        }

        else -> null
    }

    private fun readVersions(context: Context, rawId: Int): List<Long>? {
        return try {
            val text =
                context.resources.openRawResource(rawId).bufferedReader().use { it.readText() }
            Json.parseToJsonElement(text).jsonArray.mapNotNull { it.jsonPrimitive.longOrNull }
        } catch (e: IOException) {
            Logger.w(LOG_TAG, "failed to read versions from raw=$rawId", e)
            null
        } catch (e: Resources.NotFoundException) {
            Logger.w(LOG_TAG, "versions raw resource not found raw=$rawId", e)
            null
        } catch (e: SerializationException) {
            Logger.w(LOG_TAG, "failed to parse versions from raw=$rawId", e)
            null
        } catch (e: IllegalArgumentException) {
            Logger.w(LOG_TAG, "invalid versions json from raw=$rawId", e)
            null
        }
    }

    private fun readConfig(context: Context, rawId: Int): JsonObject? {
        return try {
            val text =
                context.resources.openRawResource(rawId).bufferedReader().use { it.readText() }
            Json.parseToJsonElement(text).jsonObject
        } catch (e: IOException) {
            Logger.w(LOG_TAG, "failed to read config from raw=$rawId", e)
            null
        } catch (e: Resources.NotFoundException) {
            Logger.w(LOG_TAG, "config raw resource not found raw=$rawId", e)
            null
        } catch (e: SerializationException) {
            Logger.w(LOG_TAG, "failed to parse config from raw=$rawId", e)
            null
        } catch (e: IllegalArgumentException) {
            Logger.w(LOG_TAG, "invalid config json from raw=$rawId", e)
            null
        }
    }

    private fun nearestVersionCode(requested: Long, supported: List<Long>): Long? {
        return supported.distinct().minWithOrNull(
            compareBy<Long> { kotlin.math.abs(it - requested) }.thenBy { it }
        )
    }

    private fun installHostHook(
        params: XC_LoadPackage.LoadPackageParam,
        scope: CoroutineScope,
        client: AgentRuntimeClient
    ) {
        val hostApp = HostApp.fromPackageName(params.packageName)
        val hookInstance: Hook? = when (hostApp) {
            HostApp.Breeno -> BreenoHook(scope, client)
            HostApp.XiaoAi -> XiaoaiChatHook(scope, client)
            else -> null
        }
        Logger.i(
            LOG_TAG,
            "hook route hostApp=${hostApp?.name ?: "unknown"} " +
                "hook=${hookInstance?.name ?: "none"}"
        )

        hookInstance ?: return

        RuntimeBootstrap.installIfNeeded(
            params,
            create = { Runtime(hooks = listOf(hookInstance)) }
        )
    }
}
