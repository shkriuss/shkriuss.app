package app.shkriuss.buildlogic

import org.gradle.api.Project
import org.gradle.api.internal.TaskInternal
import org.gradle.api.tasks.testing.Test as TestTask
import org.gradle.testfixtures.ProjectBuilder
import org.gradle.testkit.runner.GradleRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Shows that the unit-test tasks of every module share two places
 * ([limitTestJvmsAtOnce]). A limit for each module alone would still let
 * four modules run their tests at once, more than the memory of a GitHub
 * runner holds. It also shows that the unit-test plugin switches the limit
 * on, and lets a test JVM keep little memory outside its heap, in a sample
 * module that applies the real plugins.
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

    @Test
    fun theUnitTestPluginPutsTheTestsOfAModuleInThePlacesAndLimitsTheirMemory() {
        val sample = folder.newFolder("sample")
        val catalog = File("../gradle/libs.versions.toml").canonicalFile
        File(sample, "settings.gradle").writeText(
            """
            dependencyResolutionManagement {
                versionCatalogs { libs { from(files('${catalog.invariantSeparatorsPath}')) } }
            }
            rootProject.name = 'sample'
            """.trimIndent(),
        )
        File(sample, "build.gradle").writeText(
            """
            plugins {
                id 'shkriuss.android.library'
                id 'shkriuss.android.unit-test'
            }
            android { namespace = 'app.shkriuss.sample' }
            gradle.projectsEvaluated {
                def places = gradle.sharedServices.registrations.findByName('$TEST_JVMS_SERVICE')
                tasks.withType(Test).each { task ->
                    def taken = places != null && task.requiredServices.isServiceRequired(places.service)
                    println "${'$'}{task.name} takes a place: ${'$'}taken"
                    println "${'$'}{task.name} runs with: ${'$'}{task.jvmArgs}"
                }
            }
            """.trimIndent(),
        )

        val output = GradleRunner.create().withProjectDir(sample).withPluginClasspath().withArguments("help").build().output

        assertTrue(output, output.contains("testDebugUnitTest takes a place: true"))
        val jvm = output.lines().single { it.startsWith("testDebugUnitTest runs with: ") }
        assertTrue(jvm, listOf("-XX:MaxDirectMemorySize=512m", "-XX:TrimNativeHeapInterval=2000").all { it in jvm })
    }
}
