package com.niki914.xposed.runtime.dynamic

import android.content.Context
import android.net.Uri

interface HookDexTransport {
    fun pullActiveBundles(
        context: Context,
        packageName: String,
        processName: String
    ): List<ActiveDexBundle>
}

interface HookEventTransport {
    fun emit(context: Context, event: HookEvent)

    fun flush(context: Context)
}

object HookTransportContract {
    const val AUTHORITY_SUFFIX = ".hookprovider"
    const val METHOD_PULL_BUNDLES = "pull_bundles"
    const val METHOD_REPORT_EVENTS = "report_events"

    const val KEY_PACKAGE = "package_name"
    const val KEY_PROCESS = "process_name"
    const val KEY_BUNDLES = "bundles"
    const val KEY_BUNDLE_ID = "bundle_id"
    const val KEY_ENTRY_CLASS = "entry_class"
    const val KEY_DEX_BYTES = "dex_bytes"
    const val KEY_EVENTS_JSON = "events_json"
    const val KEY_OK = "ok"
    const val KEY_ERROR = "error"

    const val LOCAL_HOOKS_ROOT_DIR = "zafiro_dynamic_hooks"
    const val LOCAL_DEX_FILE = "classes.dex"
    const val LOCAL_MANIFEST_FILE = "manifest.txt"
    const val SYSTEM_UID_BOUNDARY = 10_000

    fun authorityUri(modulePackage: String): Uri =
        Uri.parse("content://$modulePackage$AUTHORITY_SUFFIX")
}
