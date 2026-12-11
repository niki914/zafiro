// githooks:ignore-file bare-catch IPC边界：捕获异常并以结构化错误 Bundle 返回调用方
package com.niki914.zafiro.mod.dynamic

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process
import com.niki914.logging.Logger
import com.niki914.xposed.runtime.dynamic.HookEventCodec
import com.niki914.xposed.runtime.dynamic.HookTransportContract
import java.io.File

class HookProvider : ContentProvider() {

    private companion object {
        const val LOG_TAG = "niki914_zafiro_HookProvider"
    }

    private lateinit var store: HookStore

    override fun onCreate(): Boolean {
        val ctx = context ?: return false
        store = HookStore(File(ctx.filesDir, "dynamic_hooks"))
        return true
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val ctx = context ?: return errorBundle("Provider context unavailable")
        val params = extras ?: return errorBundle("Missing extras bundle")
        val claimedPkg = params.getString(HookTransportContract.KEY_PACKAGE)?.takeIf { it.isNotBlank() }
            ?: return errorBundle("Missing package_name")

        if (!verifyCallerIdentity(ctx, claimedPkg)) {
            Logger.w(LOG_TAG, "Rejected spoofed call method=$method claimedPkg=$claimedPkg uid=${Binder.getCallingUid()}")
            return errorBundle("Caller UID does not own package $claimedPkg")
        }

        return when (method) {
            HookTransportContract.METHOD_PULL_BUNDLES -> handlePullBundles(claimedPkg, params)
            HookTransportContract.METHOD_REPORT_EVENTS -> handleReportEvents(claimedPkg, params)
            else -> errorBundle("Unknown method: $method")
        }
    }

    private fun handlePullBundles(packageName: String, params: Bundle): Bundle {
        val processName = params.getString(HookTransportContract.KEY_PROCESS)?.takeIf { it.isNotBlank() }
            ?: packageName
        return try {
            val active = store.queryActiveBundlesForPull(packageName, processName)
            val bundleList = ArrayList<Bundle>(active.size)
            for (item in active) {
                bundleList.add(
                    Bundle().apply {
                        putString(HookTransportContract.KEY_BUNDLE_ID, item.bundleId)
                        putString(HookTransportContract.KEY_ENTRY_CLASS, item.entryClass)
                        putByteArray(HookTransportContract.KEY_DEX_BYTES, item.dexBytes)
                    }
                )
            }
            Bundle().apply {
                putParcelableArrayList(HookTransportContract.KEY_BUNDLES, bundleList)
            }
        } catch (t: Throwable) {
            Logger.e(LOG_TAG, "handlePullBundles failed for $packageName", t)
            errorBundle(t.message ?: "pull_bundles failed")
        }
    }

    private fun handleReportEvents(packageName: String, params: Bundle): Bundle {
        val rawEvents = params.getString(HookTransportContract.KEY_EVENTS_JSON)
            ?: return errorBundle("Missing events_json")
        return try {
            val events = HookEventCodec.decodeList(rawEvents)
            val validEvents = events.filter { it.packageName == packageName }
            if (validEvents.size != events.size) {
                return errorBundle("Event packageName mismatch")
            }
            store.recordEvents(packageName, validEvents)
            Bundle().apply { putBoolean(HookTransportContract.KEY_OK, true) }
        } catch (t: Throwable) {
            Logger.e(LOG_TAG, "handleReportEvents failed for $packageName", t)
            errorBundle(t.message ?: "report_events failed")
        }
    }

    private fun verifyCallerIdentity(ctx: Context, claimedPkg: String): Boolean {
        val callingUid = Binder.getCallingUid()
        if (callingUid == Process.myUid()) return true
        val packages = ctx.packageManager.getPackagesForUid(callingUid) ?: return false
        return claimedPkg in packages
    }

    private fun errorBundle(message: String): Bundle = Bundle().apply {
        putBoolean(HookTransportContract.KEY_OK, false)
        putString(HookTransportContract.KEY_ERROR, message)
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0
}
