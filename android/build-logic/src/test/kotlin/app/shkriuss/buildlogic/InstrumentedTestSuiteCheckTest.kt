package app.shkriuss.buildlogic

import app.shkriuss.buildlogic.CheckInstrumentedTestSuiteTask.SourceFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Shows that the instrumented test suite check
 * ([CheckInstrumentedTestSuiteTask.suiteProblems]) fails when a test
 * class would not run on the emulator, and passes a module whose suite
 * lists every test class. The owner asked for the check and this test.
 *
 * The check runs only in a module with the instrumented-test plugin, and
 * the job "Emulator" finds such a module by its `src/androidTest/` folder.
 * So a module with no test, with no suite, or with its suite outside that
 * folder fails: otherwise its tests would be gone from the emulator and
 * nothing would say so.
 */
class InstrumentedTestSuiteCheckTest {
    private val module = "app.shkriuss.sample"

    private fun testClass(name: String, folder: String = "androidTest") = SourceFile(
        "$name.kt",
        """
        package $module

        import org.junit.Test

        class $name {
            @Test
            fun works() {}
        }
        """.trimIndent(),
        folder,
    )

    private fun suite(vararg listed: String, folder: String = "androidTest") = SourceFile(
        "InstrumentedTests.kt",
        """
        package $module

        import org.junit.runner.RunWith
        import org.junit.runners.Suite

        @RunWith(Suite::class)
        @Suite.SuiteClasses(${listed.joinToString { "$it::class" }})
        class InstrumentedTests
        """.trimIndent(),
        folder,
    )

    private fun problems(vararg sources: SourceFile) = CheckInstrumentedTestSuiteTask.suiteProblems(sources.toList(), module)

    @Test
    fun aSuiteThatListsEveryTestClassPasses() {
        val found = problems(suite("FirstTest", "SharedTest"), testClass("FirstTest"), testClass("SharedTest", folder = "sharedTest"))
        assertEquals(emptyList<String>(), found)
    }

    @Test
    fun aModuleWithNoTestsAndNoSuiteFails() {
        // As when src/androidTest is deleted or renamed and the plugin stays.
        val found = problems()
        assertEquals(found.toString(), 2, found.size)
        assertTrue(found[0], found[0].startsWith("No class has @Test"))
        assertTrue(found[1], found[1].startsWith("There is no class $module.InstrumentedTests"))
    }

    @Test
    fun aSuiteThatListsNothingAndNoTestsFails() {
        val found = problems(suite())
        assertEquals(found.toString(), 1, found.size)
        assertTrue(found.single(), found.single().startsWith("No class has @Test"))
    }

    @Test
    fun aTestInACommentDoesNotCountAsATest() {
        val commented = SourceFile("Later.kt", "package $module\n\n// @Test\nclass Later\n")
        val found = problems(suite(), commented)
        assertEquals(found.toString(), 1, found.size)
        assertTrue(found.single(), found.single().startsWith("No class has @Test"))
    }

    @Test
    fun aSuiteInSharedTestFails() {
        // src/sharedTest alone is not found by the job "Emulator".
        val found = problems(suite("SharedTest", folder = "sharedTest"), testClass("SharedTest", folder = "sharedTest"))
        assertEquals(found.toString(), 1, found.size)
        assertTrue(found.single(), "The suite InstrumentedTests is in src/sharedTest" in found.single())
        assertTrue(found.single(), "src/androidTest" in found.single())
    }

    @Test
    fun aFileThatMovesToTheOtherFolderRunsTheCheckAgain() {
        // Inside src/androidTest and src/sharedTest, a file has the same
        // relative path. Only the full path tells Gradle that the suite moved.
        val folders = CheckInstrumentedTestSuiteTask::class.java.getMethod("getSourceFolders")
        assertEquals(PathSensitivity.ABSOLUTE, folders.getAnnotation(PathSensitive::class.java).value)
    }

    @Test
    fun testsWithoutASuiteFail() {
        val found = problems(testClass("FirstTest"))
        assertEquals(listOf("There is no class $module.InstrumentedTests, so none of the tests would run"), found)
    }

    @Test
    fun aTestClassThatTheSuiteDoesNotListFails() {
        val found = problems(suite("FirstTest"), testClass("FirstTest"), testClass("SecondTest", folder = "sharedTest"))
        assertEquals(listOf("$module.SecondTest has @Test and is not in the suite. It would never run"), found)
    }

    @Test
    fun aListedClassWithoutTestsFails() {
        val helper = SourceFile("DeviceApp.kt", "package $module\n\nclass DeviceApp\n")
        val found = problems(suite("FirstTest", "DeviceApp"), testClass("FirstTest"), helper)
        assertEquals(found.toString(), 1, found.size)
        assertTrue(found.single(), found.single().startsWith("The suite lists $module.DeviceApp"))
    }
}
