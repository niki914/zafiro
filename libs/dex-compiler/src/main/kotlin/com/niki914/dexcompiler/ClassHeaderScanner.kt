package com.niki914.dexcompiler

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.File
import java.io.IOException

internal object ClassHeaderScanner {
    const val DYNAMIC_HOOK_INTERNAL_NAME = "com/niki914/xposed/api/dynamic/DynamicHook"

    private const val CLASS_MAGIC = 0xCAFEBABE.toInt()
    private const val ACC_PUBLIC = 0x0001
    private const val ACC_INTERFACE = 0x0200
    private const val ACC_ABSTRACT = 0x0400
    private const val ACC_SYNTHETIC = 0x1000

    private const val CONSTANT_UTF8 = 1
    private const val CONSTANT_INTEGER = 3
    private const val CONSTANT_FLOAT = 4
    private const val CONSTANT_LONG = 5
    private const val CONSTANT_DOUBLE = 6
    private const val CONSTANT_CLASS = 7
    private const val CONSTANT_STRING = 8
    private const val CONSTANT_FIELDREF = 9
    private const val CONSTANT_METHODREF = 10
    private const val CONSTANT_INTERFACE_METHODREF = 11
    private const val CONSTANT_NAME_AND_TYPE = 12
    private const val CONSTANT_METHOD_HANDLE = 15
    private const val CONSTANT_METHOD_TYPE = 16
    private const val CONSTANT_DYNAMIC = 17
    private const val CONSTANT_INVOKE_DYNAMIC = 18
    private const val CONSTANT_MODULE = 19
    private const val CONSTANT_PACKAGE = 20

    internal data class ClassHeader(
        val internalName: String,
        val superName: String?,
        val interfaces: List<String>,
        val accessFlags: Int
    ) {
        val isPublic: Boolean get() = (accessFlags and ACC_PUBLIC) != 0
        val isInterface: Boolean get() = (accessFlags and ACC_INTERFACE) != 0
        val isAbstract: Boolean get() = (accessFlags and ACC_ABSTRACT) != 0
        val isSynthetic: Boolean get() = (accessFlags and ACC_SYNTHETIC) != 0
        val isAnonymous: Boolean
            get() {
                val dollar = internalName.lastIndexOf('$')
                if (dollar < 0) return false
                val tail = internalName.substring(dollar + 1)
                return tail.isNotEmpty() && tail.all { it.isDigit() }
            }
    }

    fun findEntryClasses(
        classFiles: List<File>,
        targetInterface: String = DYNAMIC_HOOK_INTERNAL_NAME
    ): List<String> {
        val headers = LinkedHashMap<String, ClassHeader>(classFiles.size)
        for (file in classFiles) {
            val header = readHeader(file)
            headers[header.internalName] = header
        }

        val cache = HashMap<String, Boolean>(headers.size)
        fun implementsTarget(internalName: String, visiting: MutableSet<String>): Boolean {
            cache[internalName]?.let { return it }
            if (!visiting.add(internalName)) return false
            val header = headers[internalName] ?: return false
            val matches = header.interfaces.any { it == targetInterface || implementsTarget(it, visiting) } ||
                (header.superName != null && implementsTarget(header.superName, visiting))
            cache[internalName] = matches
            return matches
        }

        return headers.values
            .filter { header ->
                header.isPublic &&
                    !header.isInterface &&
                    !header.isAbstract &&
                    !header.isSynthetic &&
                    !header.isAnonymous &&
                    implementsTarget(header.internalName, HashSet())
            }
            .map { it.internalName.replace('/', '.') }
            .sorted()
    }

    @Throws(IOException::class)
    internal fun readHeader(classFile: File): ClassHeader {
        DataInputStream(BufferedInputStream(classFile.inputStream())).use { input ->
            val magic = input.readInt()
            if (magic != CLASS_MAGIC) {
                throw IOException("Invalid classfile magic in ${classFile.name}")
            }
            input.readUnsignedShort()
            input.readUnsignedShort()

            val cpCount = input.readUnsignedShort()
            val utf8Pool = arrayOfNulls<String>(cpCount)
            val classNameIndexPool = IntArray(cpCount)

            var index = 1
            while (index < cpCount) {
                when (val tag = input.readUnsignedByte()) {
                    CONSTANT_UTF8 -> utf8Pool[index] = input.readUTF()
                    CONSTANT_CLASS -> classNameIndexPool[index] = input.readUnsignedShort()
                    CONSTANT_STRING, CONSTANT_METHOD_TYPE, CONSTANT_MODULE, CONSTANT_PACKAGE ->
                        skipExact(input, 2)
                    CONSTANT_METHOD_HANDLE -> skipExact(input, 3)
                    CONSTANT_INTEGER, CONSTANT_FLOAT, CONSTANT_FIELDREF, CONSTANT_METHODREF,
                    CONSTANT_INTERFACE_METHODREF, CONSTANT_NAME_AND_TYPE, CONSTANT_DYNAMIC,
                    CONSTANT_INVOKE_DYNAMIC -> skipExact(input, 4)
                    CONSTANT_LONG, CONSTANT_DOUBLE -> {
                        skipExact(input, 8)
                        index++
                    }
                    else -> throw IOException("Unsupported constant pool tag $tag in ${classFile.name}")
                }
                index++
            }

            fun resolveClassName(cpIndex: Int): String? {
                if (cpIndex <= 0 || cpIndex >= cpCount) return null
                val nameIndex = classNameIndexPool[cpIndex]
                if (nameIndex <= 0 || nameIndex >= cpCount) return null
                return utf8Pool[nameIndex]
            }

            val accessFlags = input.readUnsignedShort()
            val thisClass = resolveClassName(input.readUnsignedShort())
                ?: throw IOException("Missing this_class in ${classFile.name}")
            val superClass = resolveClassName(input.readUnsignedShort())
            val interfaceCount = input.readUnsignedShort()
            val interfaces = ArrayList<String>(interfaceCount)
            for (i in 0 until interfaceCount) {
                resolveClassName(input.readUnsignedShort())?.let { interfaces.add(it) }
            }

            return ClassHeader(
                internalName = thisClass,
                superName = superClass,
                interfaces = interfaces,
                accessFlags = accessFlags
            )
        }
    }

    private fun skipExact(input: DataInputStream, bytes: Int) {
        var remaining = bytes
        while (remaining > 0) {
            val skipped = input.skipBytes(remaining)
            if (skipped <= 0) {
                throw IOException("Unexpected EOF while skipping $remaining bytes")
            }
            remaining -= skipped
        }
    }
}
