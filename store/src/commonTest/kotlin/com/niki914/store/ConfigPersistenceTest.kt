package com.niki914.store

import com.niki914.logging.Backend
import com.niki914.logging.Level
import com.niki914.logging.Logger
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class InMemoryFileSystem : PlatformFileSystem {
    val files = mutableMapOf<String, String>()
    override fun readText(relativePath: String): String? = files[relativePath]
    override fun writeTextAtomically(relativePath: String, text: String) {
        files[relativePath] = text
    }
}

class ConfigPersistenceTest {

    private val fs = InMemoryFileSystem()
    private val path = "settings.json"

    @BeforeTest
    fun silenceLogger() {
        Logger.install(object : Backend {
            override fun emit(level: Level, tag: String, msg: String, throwable: Throwable?) = Unit
        })
    }

    @Test
    fun missingFileReturnsNull() {
        assertNull(ConfigPersistence.readJsonFrom(fs, path, "store"))
    }

    @Test
    fun writeThenReadRoundTripsAndKeepsSnapshot() {
        ConfigPersistence.writeJsonTo(fs, path, "store", """{"a":1}""")

        assertEquals("""{"a":1}""", ConfigPersistence.readJsonFrom(fs, path, "store"))
        assertEquals("""{"a":1}""", fs.files["$path.good"])
    }

    @Test
    fun malformedMainRestoresFromSnapshot() {
        ConfigPersistence.writeJsonTo(fs, path, "store", """{"a":1}""")
        fs.files[path] = """{"a":1, broken"""

        assertEquals("""{"a":1}""", ConfigPersistence.readJsonFrom(fs, path, "store"))
        assertEquals("""{"a":1}""", fs.files[path])
    }

    @Test
    fun malformedMainWithoutSnapshotReturnsRawText() {
        fs.files[path] = "not json at all"

        assertEquals("not json at all", ConfigPersistence.readJsonFrom(fs, path, "store"))
    }

    @Test
    fun malformedPayloadDoesNotClobberSnapshot() {
        ConfigPersistence.writeJsonTo(fs, path, "store", """{"a":1}""")

        ConfigPersistence.writeJsonTo(fs, path, "store", """{"a":1""")

        assertEquals("""{"a":1}""", fs.files["$path.good"])
    }

    @Test
    fun wellFormedAcceptsScalarsAndRejectsBrokenOrTrailing() {
        assertTrue(ConfigPersistence.isWellFormedJson("""{"a":1}"""))
        assertTrue(ConfigPersistence.isWellFormedJson("""[1,2,3]"""))
        assertTrue(ConfigPersistence.isWellFormedJson("42"))
        assertFalse(ConfigPersistence.isWellFormedJson("""{"a":1"""))
        assertFalse(ConfigPersistence.isWellFormedJson("""{"a":1} trailing"""))
        assertFalse(ConfigPersistence.isWellFormedJson(""))
    }
}
