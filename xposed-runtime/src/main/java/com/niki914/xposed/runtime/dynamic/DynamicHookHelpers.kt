// githooks:ignore-file bare-catch 宿主防御：反射与对象图渲染必须兜底所有异常以防止目标进程崩溃
package com.niki914.xposed.runtime.dynamic

import java.lang.reflect.Array as JavaArray
import java.lang.reflect.Modifier
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

sealed interface ParamTypeResolution {
    data class Success(val classes: Array<Class<*>>) : ParamTypeResolution
    data class Failure(
        val index: Int,
        val rawValue: String,
        val reason: String,
        val isClassNotFound: Boolean = false
    ) : ParamTypeResolution
}

internal object DynamicHookHelpers {

    private const val MAX_DUMP_DEPTH = 5
    private const val MAX_DUMP_CHARS = 4096
    private const val MAX_COLLECTION_ITEMS = 16
    private const val MAX_FIELDS_PER_OBJECT = 24
    private const val MAX_CANDIDATE_SIGNATURES = 20
    private const val MAX_CLASSLOADER_DEPTH = 6
    private const val MAX_CLASSLOADER_NODE_CHARS = 180

    private val primitiveTypes: Map<String, Class<*>> = mapOf(
        "boolean" to Boolean::class.javaPrimitiveType!!,
        "byte" to Byte::class.javaPrimitiveType!!,
        "short" to Short::class.javaPrimitiveType!!,
        "int" to Int::class.javaPrimitiveType!!,
        "long" to Long::class.javaPrimitiveType!!,
        "float" to Float::class.javaPrimitiveType!!,
        "double" to Double::class.javaPrimitiveType!!,
        "char" to Char::class.javaPrimitiveType!!,
        "void" to Void.TYPE
    )

    private val descriptorPrimitives: Map<Char, Class<*>> = mapOf(
        'Z' to Boolean::class.javaPrimitiveType!!,
        'B' to Byte::class.javaPrimitiveType!!,
        'S' to Short::class.javaPrimitiveType!!,
        'I' to Int::class.javaPrimitiveType!!,
        'J' to Long::class.javaPrimitiveType!!,
        'F' to Float::class.javaPrimitiveType!!,
        'D' to Double::class.javaPrimitiveType!!,
        'C' to Char::class.javaPrimitiveType!!,
        'V' to Void.TYPE
    )

    fun resolveParamTypes(
        paramTypes: Array<out Any?>?,
        classLoader: ClassLoader,
        fallbackClassLoader: ClassLoader? = null,
        tertiaryClassLoader: ClassLoader? = null
    ): ParamTypeResolution {
        if (paramTypes.isNullOrEmpty()) {
            return ParamTypeResolution.Success(emptyArray())
        }
        val resolved = Array<Class<*>>(paramTypes.size) { Any::class.java }
        for (index in paramTypes.indices) {
            val element = paramTypes[index]
            when (element) {
                is Class<*> -> resolved[index] = element
                is String -> {
                    val clazz = resolveTypeName(
                        element.trim(),
                        classLoader,
                        fallbackClassLoader,
                        tertiaryClassLoader
                    )
                    if (clazz == null) {
                        return ParamTypeResolution.Failure(
                            index = index,
                            rawValue = element,
                            reason = "Class not found for type name",
                            isClassNotFound = true
                        )
                    }
                    resolved[index] = clazz
                }
                null -> {
                    return ParamTypeResolution.Failure(
                        index = index,
                        rawValue = "null",
                        reason = "Null element in paramTypes"
                    )
                }
                else -> {
                    return ParamTypeResolution.Failure(
                        index = index,
                        rawValue = element.toString(),
                        reason = "Unsupported paramType ${element::class.java.name}; expected Class or String"
                    )
                }
            }
        }
        return ParamTypeResolution.Success(resolved)
    }

    fun resolveTypeName(
        rawName: String,
        classLoader: ClassLoader,
        fallbackClassLoader: ClassLoader? = null,
        tertiaryClassLoader: ClassLoader? = null
    ): Class<*>? {
        if (rawName.isEmpty()) return null
        primitiveTypes[rawName]?.let { return it }

        if (rawName.endsWith("[]")) {
            val baseName = rawName.dropLast(2).trim()
            val component = resolveTypeName(
                baseName,
                classLoader,
                fallbackClassLoader,
                tertiaryClassLoader
            ) ?: return null
            return JavaArray.newInstance(component, 0)::class.java
        }

        if (rawName.startsWith("[")) {
            return resolveJvmArrayDescriptor(
                rawName,
                classLoader,
                fallbackClassLoader,
                tertiaryClassLoader
            )
        }

        return loadClass(rawName, classLoader, fallbackClassLoader, tertiaryClassLoader)
    }

    private fun resolveJvmArrayDescriptor(
        descriptor: String,
        classLoader: ClassLoader,
        fallbackClassLoader: ClassLoader?,
        tertiaryClassLoader: ClassLoader?
    ): Class<*>? {
        var dimensions = 0
        while (dimensions < descriptor.length && descriptor[dimensions] == '[') {
            dimensions++
        }
        if (dimensions == 0 || dimensions >= descriptor.length) return null

        val rest = descriptor.substring(dimensions)
        val component: Class<*> = if (rest.length == 1) {
            descriptorPrimitives[rest[0]] ?: return null
        } else if (rest.startsWith("L") && rest.endsWith(";") && rest.length > 2) {
            val binaryName = rest.substring(1, rest.length - 1).replace('/', '.')
            loadClass(binaryName, classLoader, fallbackClassLoader, tertiaryClassLoader) ?: return null
        } else {
            return null
        }

        var result = component
        repeat(dimensions) {
            result = JavaArray.newInstance(result, 0)::class.java
        }
        return result
    }

    private fun loadClass(
        name: String,
        primary: ClassLoader,
        fallback: ClassLoader?,
        tertiary: ClassLoader?
    ): Class<*>? {
        return loadClassSingle(name, primary)
            ?: fallback?.takeIf { it !== primary }?.let { loadClassSingle(name, it) }
            ?: tertiary?.takeIf { it !== primary && it !== fallback }?.let { loadClassSingle(name, it) }
    }

    private fun loadClassSingle(name: String, classLoader: ClassLoader): Class<*>? {
        return try {
            Class.forName(name, false, classLoader)
        } catch (_: Throwable) {
            null
        }
    }

    fun describeClassLoaderChain(
        primary: ClassLoader?,
        fallback: ClassLoader? = null,
        appLoader: ClassLoader? = null
    ): String {
        val sb = StringBuilder()
        appendLoaderChain(sb, primary)
        if (fallback != null && fallback !== primary) {
            sb.append("; fallback=").append(formatClassLoaderNode(fallback))
        }
        if (appLoader != null && appLoader !== primary && appLoader !== fallback) {
            sb.append("; appContext.classLoader=").append(formatClassLoaderNode(appLoader))
        }
        return sb.toString()
    }

    private fun appendLoaderChain(sb: StringBuilder, start: ClassLoader?) {
        if (start == null) {
            sb.append("null")
            return
        }
        val visited = Collections.newSetFromMap(IdentityHashMap<ClassLoader, Boolean>())
        var current: ClassLoader? = start
        var depth = 0
        while (current != null && depth < MAX_CLASSLOADER_DEPTH) {
            if (depth > 0) sb.append(" -> ")
            if (!visited.add(current)) {
                sb.append("<cycle:").append(current::class.java.name).append('>')
                return
            }
            sb.append(formatClassLoaderNode(current))
            current = try {
                current.parent
            } catch (_: Throwable) {
                null
            }
            depth++
        }
        if (current != null) {
            sb.append(" -> ...")
        }
    }

    private fun formatClassLoaderNode(loader: ClassLoader): String {
        val raw = try {
            loader.toString()
        } catch (_: Throwable) {
            loader::class.java.name
        }
        val text = if (raw.isBlank()) loader::class.java.name else raw
        return truncate(text, MAX_CLASSLOADER_NODE_CHARS)
    }

    fun describeCandidates(clazz: Class<*>, methodName: String?): String {
        return try {
            if (methodName == null) {
                val constructors = clazz.declaredConstructors.take(MAX_CANDIDATE_SIGNATURES)
                if (constructors.isEmpty()) return "<no declared constructors>"
                constructors.joinToString("\n") { ctor ->
                    val params = ctor.parameterTypes.joinToString(", ") { it.name }
                    "${clazz.name}($params)"
                }
            } else {
                val methods = clazz.declaredMethods
                val matching = methods.filter { it.name == methodName }
                val targetList = (if (matching.isNotEmpty()) matching else methods.toList())
                    .take(MAX_CANDIDATE_SIGNATURES)
                if (targetList.isEmpty()) return "<no declared methods>"
                targetList.joinToString("\n") { method ->
                    val params = method.parameterTypes.joinToString(", ") { it.name }
                    "${method.returnType.name} ${method.name}($params)"
                }
            }
        } catch (t: Throwable) {
            "<failed to inspect candidates: ${t.message}>"
        }
    }

    fun truncate(text: String, maxChars: Int): String {
        if (text.length <= maxChars) return text
        return text.take(maxChars) + "...[truncated ${text.length - maxChars} chars]"
    }

    fun renderDump(obj: Any?, maxDepth: Int, maxChars: Int = MAX_DUMP_CHARS): String {
        val clampedDepth = maxDepth.coerceIn(0, MAX_DUMP_DEPTH)
        val visited = Collections.newSetFromMap(IdentityHashMap<Any, Boolean>())
        val sb = StringBuilder()
        appendDump(sb, obj, clampedDepth, 0, visited, maxChars)
        return truncate(sb.toString(), maxChars)
    }

    private fun appendDump(
        sb: StringBuilder,
        obj: Any?,
        maxDepth: Int,
        depth: Int,
        visited: MutableSet<Any>,
        maxChars: Int
    ) {
        if (sb.length >= maxChars) return
        if (obj == null) {
            sb.append("null")
            return
        }
        if (obj is String) {
            sb.append('"').append(truncate(obj, 256)).append('"')
            return
        }
        if (obj is Number || obj is Boolean || obj is Char || obj is Enum<*>) {
            sb.append(obj)
            return
        }
        if (obj is Class<*>) {
            sb.append("Class(").append(obj.name).append(')')
            return
        }
        if (!visited.add(obj)) {
            sb.append("<cycle@").append(Integer.toHexString(System.identityHashCode(obj))).append('>')
            return
        }

        try {
            val clazz = obj::class.java
            if (depth >= maxDepth) {
                sb.append(clazz.name).append('@').append(Integer.toHexString(System.identityHashCode(obj)))
                return
            }

            when {
                clazz.isArray -> appendArrayDump(sb, obj, maxDepth, depth, visited, maxChars)
                obj is Collection<*> -> appendCollectionDump(sb, obj, maxDepth, depth, visited, maxChars)
                obj is Map<*, *> -> appendMapDump(sb, obj, maxDepth, depth, visited, maxChars)
                else -> appendObjectDump(sb, obj, clazz, maxDepth, depth, visited, maxChars)
            }
        } catch (t: Throwable) {
            sb.append("<dump-err: ").append(t.message).append('>')
        } finally {
            visited.remove(obj)
        }
    }

    private fun appendArrayDump(
        sb: StringBuilder,
        array: Any,
        maxDepth: Int,
        depth: Int,
        visited: MutableSet<Any>,
        maxChars: Int
    ) {
        val len = JavaArray.getLength(array)
        sb.append(array::class.java.componentType?.simpleName ?: "Array").append("[").append(len).append("]{")
        val limit = minOf(len, MAX_COLLECTION_ITEMS)
        for (i in 0 until limit) {
            if (i > 0) sb.append(", ")
            if (sb.length >= maxChars) break
            appendDump(sb, JavaArray.get(array, i), maxDepth, depth + 1, visited, maxChars)
        }
        if (len > limit) sb.append(", ...+").append(len - limit)
        sb.append('}')
    }

    private fun appendCollectionDump(
        sb: StringBuilder,
        col: Collection<*>,
        maxDepth: Int,
        depth: Int,
        visited: MutableSet<Any>,
        maxChars: Int
    ) {
        sb.append(col::class.java.simpleName).append('(').append(col.size).append(")[")
        var count = 0
        for (item in col) {
            if (count >= MAX_COLLECTION_ITEMS || sb.length >= maxChars) {
                sb.append(", ...+").append(col.size - count)
                break
            }
            if (count > 0) sb.append(", ")
            appendDump(sb, item, maxDepth, depth + 1, visited, maxChars)
            count++
        }
        sb.append(']')
    }

    private fun appendMapDump(
        sb: StringBuilder,
        map: Map<*, *>,
        maxDepth: Int,
        depth: Int,
        visited: MutableSet<Any>,
        maxChars: Int
    ) {
        sb.append(map::class.java.simpleName).append('(').append(map.size).append("){")
        var count = 0
        for ((k, v) in map) {
            if (count >= MAX_COLLECTION_ITEMS || sb.length >= maxChars) {
                sb.append(", ...+").append(map.size - count)
                break
            }
            if (count > 0) sb.append(", ")
            appendDump(sb, k, maxDepth, depth + 1, visited, maxChars)
            sb.append("=")
            appendDump(sb, v, maxDepth, depth + 1, visited, maxChars)
            count++
        }
        sb.append('}')
    }

    private fun appendObjectDump(
        sb: StringBuilder,
        obj: Any,
        clazz: Class<*>,
        maxDepth: Int,
        depth: Int,
        visited: MutableSet<Any>,
        maxChars: Int
    ) {
        sb.append(clazz.simpleName).append('{')
        var first = true
        var fieldCount = 0
        var current: Class<*>? = clazz
        while (current != null && current != Any::class.java && fieldCount < MAX_FIELDS_PER_OBJECT && sb.length < maxChars) {
            for (field in current.declaredFields) {
                if (Modifier.isStatic(field.modifiers)) continue
                if (fieldCount >= MAX_FIELDS_PER_OBJECT || sb.length >= maxChars) break
                if (!first) sb.append(", ")
                first = false
                fieldCount++
                sb.append(field.name).append('=')
                try {
                    field.isAccessible = true
                    appendDump(sb, field.get(obj), maxDepth, depth + 1, visited, maxChars)
                } catch (t: Throwable) {
                    sb.append("<err:").append(t.javaClass.simpleName).append('>')
                }
            }
            current = current.superclass
        }
        sb.append('}')
    }
}

internal class EventRateLimiter(
    private val maxEventsPerWindow: Int = 60,
    private val windowMs: Long = 1000L
) {
    private val windowStartMs = AtomicLong(0L)
    private val countInWindow = AtomicInteger(0)
    private val suppressedNoticeSent = AtomicInteger(0)

    enum class Decision {
        ALLOW,
        NOTIFY_THROTTLED,
        DROP
    }

    fun tryAcquire(nowMs: Long = System.currentTimeMillis()): Decision {
        val currentStart = windowStartMs.get()
        if (nowMs - currentStart >= windowMs && windowStartMs.compareAndSet(currentStart, nowMs)) {
            countInWindow.set(1)
            suppressedNoticeSent.set(0)
            return Decision.ALLOW
        }
        val count = countInWindow.incrementAndGet()
        if (count <= maxEventsPerWindow) {
            return Decision.ALLOW
        }
        return if (suppressedNoticeSent.compareAndSet(0, 1)) {
            Decision.NOTIFY_THROTTLED
        } else {
            Decision.DROP
        }
    }
}
