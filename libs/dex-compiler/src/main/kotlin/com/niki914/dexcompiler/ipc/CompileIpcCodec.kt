package com.niki914.dexcompiler.ipc

import android.os.Bundle
import com.niki914.dexcompiler.CompileDiagnostic
import com.niki914.dexcompiler.CompileMetrics
import com.niki914.dexcompiler.CompileResult

internal object CompileIpcCodec {
    private const val KEY_PATHS = "paths"
    private const val KEY_CONTENTS = "contents"
    private const val KEY_OK = "ok"
    private const val KEY_DEX_BYTES = "dex_bytes"
    private const val KEY_ENTRY_CLASS = "entry_class"
    private const val KEY_DIAG_FILES = "diag_files"
    private const val KEY_DIAG_LINES = "diag_lines"
    private const val KEY_DIAG_COLS = "diag_cols"
    private const val KEY_DIAG_SEVS = "diag_sevs"
    private const val KEY_DIAG_MSGS = "diag_msgs"
    private const val KEY_TOTAL_MS = "m_total_ms"
    private const val KEY_ECJ_MS = "m_ecj_ms"
    private const val KEY_D8_MS = "m_d8_ms"
    private const val KEY_SRC_FILES = "m_src_files"
    private const val KEY_TOTAL_LINES = "m_total_lines"
    private const val KEY_DEX_SIZE = "m_dex_size"
    private const val KEY_COLD_START = "m_cold_start"

    fun encodeRequest(sources: Map<String, String>): Bundle {
        val paths = ArrayList<String>(sources.size)
        val contents = ArrayList<String>(sources.size)
        for ((path, content) in sources) {
            paths.add(path)
            contents.add(content)
        }
        return Bundle().apply {
            putStringArrayList(KEY_PATHS, paths)
            putStringArrayList(KEY_CONTENTS, contents)
        }
    }

    fun decodeRequest(bundle: Bundle): Map<String, String> {
        val paths = bundle.getStringArrayList(KEY_PATHS) ?: return emptyMap()
        val contents = bundle.getStringArrayList(KEY_CONTENTS) ?: return emptyMap()
        val count = minOf(paths.size, contents.size)
        val result = LinkedHashMap<String, String>(count)
        for (i in 0 until count) {
            result[paths[i]] = contents[i]
        }
        return result
    }

    fun encodeResult(result: CompileResult): Bundle = Bundle().apply {
        val m = result.metrics
        putLong(KEY_TOTAL_MS, m.totalMs)
        putLong(KEY_ECJ_MS, m.ecjMs)
        putLong(KEY_D8_MS, m.d8Ms)
        putInt(KEY_SRC_FILES, m.sourceFiles)
        putInt(KEY_TOTAL_LINES, m.totalLines)
        putInt(KEY_DEX_SIZE, m.dexBytes)
        putBoolean(KEY_COLD_START, m.coldStart)

        when (result) {
            is CompileResult.Success -> {
                putBoolean(KEY_OK, true)
                putByteArray(KEY_DEX_BYTES, result.dexBytes)
                putString(KEY_ENTRY_CLASS, result.entryClass)
            }
            is CompileResult.Failure -> {
                putBoolean(KEY_OK, false)
                val files = ArrayList<String>(result.diagnostics.size)
                val lines = IntArray(result.diagnostics.size)
                val cols = IntArray(result.diagnostics.size)
                val sevs = IntArray(result.diagnostics.size)
                val msgs = ArrayList<String>(result.diagnostics.size)
                result.diagnostics.forEachIndexed { idx, d ->
                    files.add(d.file ?: "")
                    lines[idx] = d.line
                    cols[idx] = d.column
                    sevs[idx] = d.severity.ordinal
                    msgs.add(d.message)
                }
                putStringArrayList(KEY_DIAG_FILES, files)
                putIntArray(KEY_DIAG_LINES, lines)
                putIntArray(KEY_DIAG_COLS, cols)
                putIntArray(KEY_DIAG_SEVS, sevs)
                putStringArrayList(KEY_DIAG_MSGS, msgs)
            }
        }
    }

    fun decodeResult(bundle: Bundle): CompileResult {
        val metrics = CompileMetrics(
            totalMs = bundle.getLong(KEY_TOTAL_MS),
            ecjMs = bundle.getLong(KEY_ECJ_MS),
            d8Ms = bundle.getLong(KEY_D8_MS),
            sourceFiles = bundle.getInt(KEY_SRC_FILES),
            totalLines = bundle.getInt(KEY_TOTAL_LINES),
            dexBytes = bundle.getInt(KEY_DEX_SIZE),
            coldStart = bundle.getBoolean(KEY_COLD_START)
        )
        if (bundle.getBoolean(KEY_OK)) {
            val dexBytes = bundle.getByteArray(KEY_DEX_BYTES) ?: ByteArray(0)
            val entryClass = bundle.getString(KEY_ENTRY_CLASS) ?: ""
            return CompileResult.Success(dexBytes, entryClass, metrics)
        }
        val files = bundle.getStringArrayList(KEY_DIAG_FILES) ?: arrayListOf()
        val lines = bundle.getIntArray(KEY_DIAG_LINES) ?: IntArray(0)
        val cols = bundle.getIntArray(KEY_DIAG_COLS) ?: IntArray(0)
        val sevs = bundle.getIntArray(KEY_DIAG_SEVS) ?: IntArray(0)
        val msgs = bundle.getStringArrayList(KEY_DIAG_MSGS) ?: arrayListOf()
        val count = msgs.size
        val diagnostics = ArrayList<CompileDiagnostic>(count)
        for (i in 0 until count) {
            val file = files.getOrNull(i).orEmpty().ifEmpty { null }
            val sevOrdinal = sevs.getOrNull(i) ?: CompileDiagnostic.Severity.ERROR.ordinal
            val severity = CompileDiagnostic.Severity.entries.getOrElse(sevOrdinal) {
                CompileDiagnostic.Severity.ERROR
            }
            diagnostics.add(
                CompileDiagnostic(
                    file = file,
                    line = lines.getOrNull(i) ?: 0,
                    column = cols.getOrNull(i) ?: 0,
                    severity = severity,
                    message = msgs[i]
                )
            )
        }
        return CompileResult.Failure(diagnostics, metrics)
    }
}
