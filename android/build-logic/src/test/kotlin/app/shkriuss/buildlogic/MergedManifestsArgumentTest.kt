package app.shkriuss.buildlogic

import java.io.File
import org.gradle.api.Project
import org.gradle.api.file.RegularFile
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Nested
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.testing.Test as TestTask
import org.gradle.testfixtures.ProjectBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Shows that an app's unit tests get each variant's merged manifest as an
 * input of its own, paired with the variant's name
 * ([MergedManifestsArgument]). One file collection of the three manifests
 * would not do: Gradle would see only three files named
 * `AndroidManifest.xml`. So when the release and preview manifests traded
 * contents, the tests would stay up to date and pass, though they fail.
 */
class MergedManifestsArgumentTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val project: Project by lazy { ProjectBuilder.builder().withProjectDir(folder.newFolder("project")).build() }

    private fun manifest(name: String): File = folder.newFile("$name.xml")

    /** The argument for [variants], filled in an order that is not sorted, as AGP may. */
    private fun argument(vararg variants: Pair<String, File>): MergedManifestsArgument {
        val everyVariant = project.objects.mapProperty(String::class.java, RegularFile::class.java)
        variants.forEach { (name, file) -> everyVariant.put(name, project.layout.file(project.provider { file })) }
        return MergedManifestsArgument(everyVariant)
    }

    @Test
    fun eachVariantIsPairedWithItsOwnManifest() {
        val debug = manifest("debug")
        val preview = manifest("preview")
        val release = manifest("release")
        val variants = argument("release" to release, "debug" to debug, "preview" to preview).variants
        assertEquals(listOf("debug", "preview", "release"), variants.map { it.name })
        assertEquals(listOf(debug, preview, release), variants.map { it.manifest.get().asFile })
    }

    @Test
    fun eachVariantsPropertyNamesItsOwnManifest() {
        val debug = manifest("debug")
        val release = manifest("release")
        assertEquals(
            listOf(
                "-Dshkriuss.mergedManifest.release=${release.absolutePath}",
                "-Dshkriuss.mergedManifest.debug=${debug.absolutePath}",
            ).sorted(),
            argument("release" to release, "debug" to debug).asArguments().sorted(),
        )
    }

    @Test
    fun theNameAndTheManifestAreInputsOfTheirOwn() {
        val variants = MergedManifestsArgument::class.java.getMethod("getVariants")
        assertTrue("variants is a nested input", variants.isAnnotationPresent(Nested::class.java))
        val name = VariantManifest::class.java.getMethod("getName")
        assertTrue("the name is an input", name.isAnnotationPresent(Input::class.java))
        val manifest = VariantManifest::class.java.getMethod("getManifest")
        assertTrue("the manifest is an input file", manifest.isAnnotationPresent(InputFile::class.java))
        assertEquals(PathSensitivity.NONE, manifest.getAnnotation(PathSensitive::class.java).value)
        // No file input on the argument itself, which would lose which manifest is which variant's.
        val fileInputs = MergedManifestsArgument::class.java.methods.filter {
            it.isAnnotationPresent(InputFiles::class.java) || it.isAnnotationPresent(InputFile::class.java)
        }
        assertEquals(emptyList<String>(), fileInputs.map { it.name })
    }

    @Test
    fun theTestTaskHasOneNameInputForEachVariant() {
        // Gradle's own view of the task's inputs, through the argument: each
        // name has a place of its own, and the manifest beside it shares it.
        val task = project.tasks.register("unitTest", TestTask::class.java).get()
        task.jvmArgumentProviders.add(argument("release" to manifest("release"), "debug" to manifest("debug")))
        val names = task.inputs.properties.filterKeys { it.startsWith("jvmArgumentProviders.") && it.endsWith(".name") }
        assertEquals(
            mapOf(
                "jvmArgumentProviders.\$0.variants.\$0.name" to "debug",
                "jvmArgumentProviders.\$0.variants.\$1.name" to "release",
            ),
            names,
        )
    }
}
