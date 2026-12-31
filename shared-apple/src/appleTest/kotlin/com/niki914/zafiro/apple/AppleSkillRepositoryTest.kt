// WHY: 保护：AppleSkillRepository 真实落盘的 .seed 防覆盖与防复活、1-2 级目录与符号链接校验、status.json 状态持久化及导入冲突/覆盖分支
package com.niki914.zafiro.apple

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.test.runTest
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSString
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUUID
import platform.Foundation.create
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.writeToFile
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
class AppleSkillRepositoryTest {

    private lateinit var tempDir: String
    private lateinit var skillsDir: String
    private lateinit var repo: AppleSkillRepository
    private val fm = NSFileManager.defaultManager

    @BeforeTest
    fun setUp() {
        tempDir = "${NSTemporaryDirectory().trimEnd('/')}/zafiro-skills-${NSUUID().UUIDString}"
        skillsDir = "$tempDir/skills"
        fm.createDirectoryAtPath(skillsDir, true, null, null)
        repo = AppleSkillRepository(skillsDir)
    }

    @AfterTest
    fun tearDown() {
        fm.removeItemAtPath(tempDir, null)
    }

    @Test
    fun seedDefaultsWritesMarkerAndUpdatesOnlyUnmodifiedSkills() = runTest {
        val v1 = "---\nname: Creator\ndescription: v1\n---\n# v1"
        val v2 = "---\nname: Creator\ndescription: v2\n---\n# v2"
        repo.seedDefaults(mapOf("skill-creator" to v1))

        val marker = readUtf8("$skillsDir/skill-creator/.seed")
        assertNotNull(marker)
        assertEquals(64, marker.length)
        assertTrue(Regex("^[0-9a-f]{64}$").matches(marker))

        repo.seedDefaults(mapOf("skill-creator" to v2))
        assertEquals(v2, repo.load("skill-creator")?.content)

        val userEdited = "---\nname: Creator\ndescription: custom\n---\n# mine"
        repo.saveContent("skill-creator", userEdited)
        repo.seedDefaults(mapOf("skill-creator" to v1))
        assertEquals(userEdited, repo.load("skill-creator")?.content)
    }

    @Test
    fun deletedSeedSkillKeepsMarkerAndIsNotResurrected() = runTest {
        repo.seedDefaults(mapOf("skill-creator" to "# seed"))
        val remaining = repo.delete("skill-creator")
        assertEquals(emptyList(), remaining)
        assertTrue(fm.fileExistsAtPath("$skillsDir/skill-creator/.seed"))

        repo.seedDefaults(mapOf("skill-creator" to "# seed v2"))
        assertNull(repo.load("skill-creator"))
    }

    @Test
    fun seedDefaultsReseedsWhenMarkerIsMissing() = runTest {
        val dir = "$skillsDir/legacy"
        fm.createDirectoryAtPath(dir, true, null, null)
        writeUtf8("$dir/SKILL.md", "# old without marker")

        repo.seedDefaults(mapOf("legacy" to "# updated"))
        assertEquals("# updated", repo.load("legacy")?.content)
        assertNotNull(readUtf8("$dir/.seed"))
    }

    @Test
    fun scansOneAndTwoLevelSkillsAndRejectsThreeLevelAndSymlinks() = runTest {
        createSkill("alpha", "---\nname: Alpha\ndescription: first\n---\nA")
        createSkill("group/beta", "---\nname: Beta\ndescription: second\n---\nB")
        createSkill("a/b/c", "# too deep")

        val externalDir = "$tempDir/external-skill"
        fm.createDirectoryAtPath(externalDir, true, null, null)
        writeUtf8("$externalDir/SKILL.md", "# outside")
        fm.createSymbolicLinkAtPath("$skillsDir/linked", externalDir, null)

        val listed = repo.listAll()
        assertEquals(listOf("alpha", "group/beta"), listed.map { it.id })
        assertNull(repo.load("../escape"))
        assertNull(repo.load("status.json"))
        assertNull(repo.load("linked"))
        assertNull(repo.load("a/b/c"))
    }

    @Test
    fun statusJsonPersistsSortedEnabledFlagsAndCleansOnDelete() = runTest {
        createSkill("zeta", "# Z")
        createSkill("alpha", "# A")

        val updated = repo.setEnabled("zeta", false)
        assertEquals(listOf("alpha", "zeta"), updated.map { it.id })
        assertEquals(listOf(true, false), updated.map { it.enabled })

        repo.setEnabled("alpha", false)
        assertEquals("""{"enabled":{"alpha":false,"zeta":false}}""", readUtf8("$skillsDir/status.json"))

        repo.delete("alpha")
        assertEquals("""{"enabled":{"zeta":false}}""", readUtf8("$skillsDir/status.json"))
    }

    @Test
    fun importSkillHandlesMissingFileConflictAndOverwrite() = runTest {
        val emptySrc = "$tempDir/empty-src"
        fm.createDirectoryAtPath(emptySrc, true, null, null)
        assertIs<AppleSkillImportResult.NoSkillFile>(repo.importSkill(emptySrc))

        val validSrc = "$tempDir/my-skill"
        fm.createDirectoryAtPath(validSrc, true, null, null)
        writeUtf8("$validSrc/SKILL.md", "---\nname: My Skill\ndescription: first\n---\n# v1")

        val first = repo.importSkill(validSrc)
        val success = assertIs<AppleSkillImportResult.Success>(first)
        assertEquals("my-skill", success.skill.id)
        assertEquals("My Skill", success.skill.name)

        writeUtf8("$validSrc/SKILL.md", "---\nname: My Skill\ndescription: second\n---\n# v2")
        val conflict = assertIs<AppleSkillImportResult.Conflict>(repo.importSkill(validSrc, overwrite = false))
        assertEquals("my-skill", conflict.targetName)

        val replaced = assertIs<AppleSkillImportResult.Success>(repo.importSkill(validSrc, overwrite = true))
        assertEquals("second", replaced.skill.description)
    }

    @Test
    fun importSkillRejectsSelfOverlapWithoutDeletingExistingSkill() = runTest {
        createSkill("self-skill", "# original")

        val overlap = repo.importSkill("$skillsDir/self-skill", overwrite = true)
        assertIs<AppleSkillImportResult.Error>(overlap)
        assertEquals("# original", repo.load("self-skill")?.content)
    }

    private fun createSkill(id: String, content: String) {
        val dir = "$skillsDir/$id"
        fm.createDirectoryAtPath(dir, true, null, null)
        writeUtf8("$dir/SKILL.md", content)
    }

    private fun writeUtf8(path: String, content: String) {
        val bytes = content.encodeToByteArray()
        val data = bytes.usePinned { pinned ->
            NSData.create(bytes = pinned.addressOf(0), length = bytes.size.convert())
        }
        assertTrue(data.writeToFile(path, atomically = true))
    }

    private fun readUtf8(path: String): String? =
        NSString.stringWithContentsOfFile(path, NSUTF8StringEncoding, null)
}
