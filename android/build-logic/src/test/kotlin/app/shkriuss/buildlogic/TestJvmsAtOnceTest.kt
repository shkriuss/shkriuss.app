package app.shkriuss.buildlogic

import org.gradle.api.Project
import org.gradle.api.internal.TaskInternal
import org.gradle.api.tasks.testing.Test as TestTask
import org.gradle.testfixtures.ProjectBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Shows that the unit-test tasks of every module share two places
 * ([limitTestJvmsAtOnce]). A limit for each module alone would still let
 * four modules run their tests at once, more than the memory of a GitHub
 * runner holds.
 */
class TestJvmsAtOnceTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun theUnitTestsOfEveryModuleShareTwoPlaces() {
        val root = ProjectBuilder.builder().withProjectDir(folder.newFolder("root")).build()
        val modules = listOf("water", "notes").map { name ->
            ProjectBuilder.builder().withName(name).withParent(root).withProjectDir(folder.newFolder(name)).build()
        }
        val tasks = modules.flatMap { module ->
            val before = module.tasks.register("testDebugUnitTest", TestTask::class.java)
            module.limitTestJvmsAtOnce()
            val after = module.tasks.register("testOther", TestTask::class.java)
            listOf(before.get(), after.get())
        }

        val services = root.gradle.sharedServices.registrations.filter { it.name == TEST_JVMS_SERVICE }
        assertEquals("One service for the whole build", 1, services.size)
        val service = services.single()
        assertEquals(2, MOST_TEST_JVMS_AT_ONCE)
        assertEquals(MOST_TEST_JVMS_AT_ONCE, service.maxParallelUsages.get())
        tasks.forEach { task ->
            assertTrue("${task.path} takes a place", (task as TaskInternal).requiredServices.isServiceRequired(service.service))
        }
    }

    @Test
    fun aTaskThatIsNotATestTakesNoPlace() {
        val project: Project = ProjectBuilder.builder().withProjectDir(folder.newFolder("project")).build()
        project.limitTestJvmsAtOnce()
        val other = project.tasks.register("lint").get()
        val service = project.gradle.sharedServices.registrations.getByName(TEST_JVMS_SERVICE)

        assertTrue("lint takes no place", !(other as TaskInternal).requiredServices.isServiceRequired(service.service))
    }
}
