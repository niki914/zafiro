package com.niki914.dexcompiler

import android.content.Context
import dalvik.system.DexClassLoader
import java.io.File
import java.io.IOException
import java.io.PrintWriter
import java.io.StringWriter
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

internal data class EcjInvocationResult(
    val success: Boolean,
    val output: String
)

internal data class D8InvocationResult(
    val success: Boolean,
    val errorMessage: String? = null
)

internal interface ToolchainRuntime {
    val isWarmedUp: Boolean

    @Throws(IOException::class, ReflectiveOperationException::class)
    fun warmUp()

    fun stubsJar(): File

    fun runEcj(args: Array<String>): EcjInvocationResult

    fun runD8(args: Array<String>): D8InvocationResult

    fun release()
}

internal class AndroidToolchainRuntime(
    private val context: Context
) : ToolchainRuntime {
    private val extractor = ToolchainAssetExtractor(context)

    @Volatile
    private var loaded: LoadedHandle? = null

    override val isWarmedUp: Boolean
        get() = loaded != null

    override fun warmUp() {
        ensureLoaded()
    }

    override fun stubsJar(): File = ensureLoaded().toolchain.stubsJar

    override fun runEcj(args: Array<String>): EcjInvocationResult {
        val handle = ensureLoaded()
        val outBuffer = StringWriter()
        val errBuffer = StringWriter()
        val outWriter = PrintWriter(outBuffer)
        val errWriter = PrintWriter(errBuffer)
        return try {
            val ok = handle.ecjCompileMethod.invoke(null, args, outWriter, errWriter, null) as Boolean
            outWriter.flush()
            errWriter.flush()
            val combined = buildString {
                if (errBuffer.buffer.isNotEmpty()) append(errBuffer.toString())
                if (outBuffer.buffer.isNotEmpty()) {
                    if (isNotEmpty()) append('\n')
                    append(outBuffer.toString())
                }
            }
            EcjInvocationResult(success = ok, output = combined)
        } catch (e: InvocationTargetException) {
            val cause = e.cause ?: e
            EcjInvocationResult(success = false, output = cause.message ?: cause.toString())
        } catch (e: ReflectiveOperationException) {
            EcjInvocationResult(success = false, output = e.message ?: e.toString())
        }
    }

    override fun runD8(args: Array<String>): D8InvocationResult {
        val handle = ensureLoaded()
        return try {
            val builder = handle.d8ParseMethod.invoke(null, args, handle.commandLineOrigin)
            val command = handle.d8BuildMethod.invoke(builder)
            handle.d8RunMethod.invoke(null, command)
            D8InvocationResult(success = true)
        } catch (e: InvocationTargetException) {
            val cause = e.cause ?: e
            D8InvocationResult(success = false, errorMessage = cause.message ?: cause.toString())
        } catch (e: ReflectiveOperationException) {
            D8InvocationResult(success = false, errorMessage = e.message ?: e.toString())
        }
    }

    override fun release() {
        loaded = null
    }

    private fun ensureLoaded(): LoadedHandle {
        loaded?.let { return it }
        val toolchain = extractor.ensureExtracted()
        val parentLoader = context.classLoader
        val ecjLoader = DexClassLoader(
            toolchain.ecjDexJar.absolutePath,
            toolchain.optimizedDexDir.absolutePath,
            null,
            parentLoader
        )
        val d8Loader = DexClassLoader(
            toolchain.d8DexJar.absolutePath,
            toolchain.optimizedDexDir.absolutePath,
            null,
            parentLoader
        )

        val ecjMainClass = ecjLoader.loadClass(ECJ_MAIN_CLASS)
        val ecjProgressClass = ecjLoader.loadClass(ECJ_PROGRESS_CLASS)
        val ecjCompileMethod = ecjMainClass.getMethod(
            "compile",
            Array<String>::class.java,
            PrintWriter::class.java,
            PrintWriter::class.java,
            ecjProgressClass
        )

        val d8Class = d8Loader.loadClass(D8_CLASS)
        val d8CommandClass = d8Loader.loadClass(D8_COMMAND_CLASS)
        val originClass = d8Loader.loadClass(ORIGIN_CLASS)
        val commandLineOrigin = originClass.getMethod("unknown").invoke(null)
            ?: throw IllegalStateException("Origin.unknown() returned null")
        val d8ParseMethod = d8CommandClass.getMethod("parse", Array<String>::class.java, originClass)
        val d8BuilderClass = d8ParseMethod.returnType
        val d8BuildMethod = d8BuilderClass.getMethod("build")
        val d8RunMethod = d8Class.getMethod("run", d8CommandClass)

        val created = LoadedHandle(
            toolchain = toolchain,
            ecjCompileMethod = ecjCompileMethod,
            d8ParseMethod = d8ParseMethod,
            d8BuildMethod = d8BuildMethod,
            d8RunMethod = d8RunMethod,
            commandLineOrigin = commandLineOrigin
        )
        loaded = created
        return created
    }

    private class LoadedHandle(
        val toolchain: ExtractedToolchain,
        val ecjCompileMethod: Method,
        val d8ParseMethod: Method,
        val d8BuildMethod: Method,
        val d8RunMethod: Method,
        val commandLineOrigin: Any
    )

    companion object {
        private const val ECJ_MAIN_CLASS = "org.eclipse.jdt.internal.compiler.batch.Main"
        private const val ECJ_PROGRESS_CLASS = "org.eclipse.jdt.core.compiler.CompilationProgress"
        private const val D8_CLASS = "com.android.tools.r8.D8"
        private const val D8_COMMAND_CLASS = "com.android.tools.r8.D8Command"
        private const val ORIGIN_CLASS = "com.android.tools.r8.origin.Origin"
    }
}
