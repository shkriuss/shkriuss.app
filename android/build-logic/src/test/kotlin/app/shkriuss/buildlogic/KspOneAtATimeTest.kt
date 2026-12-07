package app.shkriuss.buildlogic

import com.google.devtools.ksp.gradle.KspAATask
import org.gradle.api.Project
import org.gradle.api.internal.TaskInternal
import org.gradle.testfixtures.ProjectBuilder
import org.gradle.testkit.runner.GradleRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Shows that the KSP tasks of every module share one place
 * ([limitKspAtOnce]), so that no two of them run at once. A limit for each
 * module alone would still let several modules run KSP at once. It also
 * shows that the Room plugin switches the limit on, in a sample module that
 * applies the real plugins.
 */
class KspOneAtATimeTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun theKspTasksOfEveryModuleShareOnePlace() {
        val root = ProjectBuilder.builder().withProjectDir(folder.newFolder("root")).build()
        val modules = listOf("water", "notes").map { name ->
            ProjectBuilder.builder().withName(name).withParent(root).withProjectDir(folder.newFolder(name)).build()
        }
        val tasks = modules.flatMap { module ->
            val before = module.tasks.register("kspDebugKotlin", KspAATask::class.java)
            module.limitKspAtOnce()
            val after = module.tasks.register("kspReleaseKotlin", KspAATask::class.java)
            listOf(before.get(), after.get())
        }

        val services = root.gradle.sharedServices.registrations.filter { it.name == KSP_SERVICE }
        assertEquals("One service for the whole build", 1, services.size)
        val service = services.single()
        assertEquals(1, service.maxParallelUsages.get())
        tasks.forEach { task ->
            assertTrue("${task.path} takes the place", (task as TaskInternal).requiredServices.isServiceRequired(service.service))
        }
    }

    @Test
    fun aTaskThatIsNotKspTakesNoPlace() {
        val project: Project = ProjectBuilder.builder().withProjectDir(folder.newFolder("project")).build()
        project.limitKspAtOnce()
        val other = project.tasks.register("compileDebugKotlin").get()
        val service = project.gradle.sharedServices.registrations.getByName(KSP_SERVICE)

        assertFalse("compileDebugKotlin takes no place", (other as TaskInternal).requiredServices.isServiceRequired(service.service))
    }

    @Test
    fun theRoomPluginPutsTheKspTasksOfAModuleInThePlace() {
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
                id 'shkriuss.android.room'
            }
            android { namespace = 'app.shkriuss.sample' }
            gradle.projectsEvaluated {
                def place = gradle.sharedServices.registrations.findByName('$KSP_SERVICE')
                tasks.withType(com.google.devtools.ksp.gradle.KspAATask).each { task ->
                    def taken = place != null && task.requiredServices.isServiceRequired(place.service)
                    println "${'$'}{task.name} takes the place: ${'$'}taken"
                }
            }
            """.trimIndent(),
        )

        val output = GradleRunner.create().withProjectDir(sample).withPluginClasspath().withArguments("help").build().output

        assertTrue(output, output.contains("kspDebugKotlin takes the place: true"))
        assertTrue(output, output.contains("kspReleaseKotlin takes the place: true"))
        assertFalse(output, output.contains("takes the place: false"))
    }
}
