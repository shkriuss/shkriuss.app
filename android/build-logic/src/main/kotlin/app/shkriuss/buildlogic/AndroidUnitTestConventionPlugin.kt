package app.shkriuss.buildlogic

import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import com.android.build.api.variant.HostTestBuilder
import com.android.build.api.variant.LibraryAndroidComponentsExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.file.FileCollection
import org.gradle.api.file.RegularFile
import org.gradle.api.provider.Provider
import org.gradle.api.services.BuildService
import org.gradle.api.services.BuildServiceParameters
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Nested
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.testing.Test
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.dependencies
import org.gradle.kotlin.dsl.withType
import org.gradle.process.CommandLineArgumentProvider

/**
 * Plugin `shkriuss.android.unit-test`: JVM unit tests with JUnit 4 and
 * Robolectric. Apply it after the application or library plugin.
 *
 * - Tests run for the debug build type only. The release and preview build
 *   types compile the same Kotlin code, and R8 does not run for unit tests,
 *   so running the tests again for them would test nothing new. The
 *   merged manifest is the exception: the manifest tests read it for every
 *   variant (below).
 * - Robolectric runs offline. Gradle downloads its Android image like any
 *   other dependency, so dependency verification checks the file.
 *   Robolectric's own downloader would skip that check.
 * - In an app module, the tests get the path of the app's merged manifest,
 *   as it goes into the APK, in the system property
 *   [MergedManifestArgument.PROPERTY]. The check that every screen is
 *   behind the app lock reads its activities there
 *   (docs/development/build.md, "Shared test helpers").
 * - They also get the merged manifest of every variant, debug, preview and
 *   release, one system property each ([MergedManifestsArgument]). The
 *   tests run for debug only, so an app's manifest test reads these to
 *   check the manifests that ship as well.
 * - At most two test JVMs run at once in the whole build
 *   ([limitTestJvmsAtOnce]), and each gives free memory outside its
 *   heap back ([MEMORY_JVM_FLAGS]).
 */
class AndroidUnitTestConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            val android = androidExtension("shkriuss.android.unit-test")
            android.testOptions.unitTests.isIncludeAndroidResources = true

            runHostTestsForDebugOnly()
            configureRobolectricOffline()
            giveAppTestsTheMergedManifest()

            dependencies {
                add("testImplementation", libs.library("junit"))
                add("testImplementation", libs.library("robolectric"))
            }

            limitTestJvmsAtOnce()
            tasks.withType<Test>().configureEach {
                maxHeapSize = "2g"
                jvmArgs(ROBOLECTRIC_JVM_FLAGS + MEMORY_JVM_FLAGS)
                testLogging {
                    events("failed")
                    exceptionFormat = TestExceptionFormat.FULL
                }
            }
        }
    }

    private fun Project.runHostTestsForDebugOnly() {
        pluginManager.withPlugin("com.android.application") {
            extensions.configure<ApplicationAndroidComponentsExtension> {
                beforeVariants(selector().all()) { variant ->
                    if (variant.buildType != ShkBuild.TEST_BUILD_TYPE) {
                        variant.hostTests[HostTestBuilder.UNIT_TEST_TYPE]?.enable = false
                    }
                }
            }
        }
        pluginManager.withPlugin("com.android.library") {
            extensions.configure<LibraryAndroidComponentsExtension> {
                beforeVariants(selector().all()) { variant ->
                    if (variant.buildType != ShkBuild.TEST_BUILD_TYPE) {
                        variant.hostTests[HostTestBuilder.UNIT_TEST_TYPE]?.enable = false
                    }
                }
            }
        }
    }

    /**
     * Each unit test task of an app learns where the merged manifest of the
     * variant it tests is, and where the merged manifest of every variant
     * is. Robolectric's package manager is no substitute: it also lists the
     * screens of the test libraries.
     *
     * Why every variant: the unit tests run for debug only, but a release
     * or preview manifest can differ, for example through a manifest of its
     * own build type. The manifest tests read all three.
     */
    private fun Project.giveAppTestsTheMergedManifest() {
        pluginManager.withPlugin("com.android.application") {
            val everyVariant = objects.mapProperty(String::class.java, RegularFile::class.java)
            extensions.configure<ApplicationAndroidComponentsExtension> {
                onVariants(selector().all()) { variant ->
                    val manifest = variant.artifacts.get(SingleArtifact.MERGED_MANIFEST)
                    everyVariant.put(variant.name, manifest)
                    variant.hostTests[HostTestBuilder.UNIT_TEST_TYPE]?.configureTestTask { task ->
                        task.jvmArgumentProviders.add(MergedManifestArgument(manifest))
                        task.jvmArgumentProviders.add(MergedManifestsArgument(everyVariant))
                    }
                }
            }
        }
    }

    private fun Project.configureRobolectricOffline() {
        val declared = configurations.dependencyScope("robolectricAndroidAll")
        val resolved = configurations.resolvable("robolectricAndroidAllFiles") {
            extendsFrom(declared.get())
            isTransitive = false
        }
        dependencies {
            add(declared.name, libs.library("robolectric-android-all"))
        }
        tasks.withType<Test>().configureEach {
            jvmArgumentProviders.add(RobolectricOfflineArguments(resolved.get()))
        }
    }

    private companion object {
        /**
         * Robolectric 4.17 on JDK 21 reads file descriptor internals. Without
         * this flag every test fails with "Failed to interact with raw
         * FileDescriptor internals".
         */
        val ROBOLECTRIC_JVM_FLAGS = listOf(
            "--add-exports=java.base/jdk.internal.access=ALL-UNNAMED",
        )

        /**
         * Pictures, and the files that a test encrypts, take memory outside
         * the heap. Java frees it only when the heap fills, which is seldom in
         * a test, and the C library then keeps what is free. The tests of one
         * app took 9 GB. So: at most 512 MB for the buffers of the
         * encryption, and every 2 seconds what is free goes back.
         */
        val MEMORY_JVM_FLAGS = listOf(
            "-XX:MaxDirectMemorySize=512m",
            "-XX:+UnlockExperimentalVMOptions",
            "-XX:TrimNativeHeapInterval=2000",
        )
    }
}

/**
 * Tells Robolectric to load its Android image from the folder Gradle
 * downloaded it to, and never to download anything itself.
 */
internal class RobolectricOfflineArguments(
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    val androidAll: FileCollection,
) : CommandLineArgumentProvider {
    override fun asArguments(): Iterable<String> = listOf(
        "-Drobolectric.offline=true",
        "-Drobolectric.dependency.dir=${androidAll.singleFile.parentFile.absolutePath}",
    )
}

/**
 * Tells an app's unit tests where its merged manifest is, as the system
 * property [PROPERTY]. The file is an input of the test task, so a change
 * of the manifest runs the tests again.
 */
internal class MergedManifestArgument(
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    val manifest: Provider<RegularFile>,
) : CommandLineArgumentProvider {
    override fun asArguments(): Iterable<String> = listOf("-D$PROPERTY=${manifest.get().asFile.absolutePath}")

    companion object {
        /** The name of the system property. `AppLockCheck` of core/testing reads it. */
        const val PROPERTY = "shkriuss.mergedManifest"
    }
}

/**
 * Gives an app's unit tests the merged manifest of every variant, each in
 * the system property [PREFIX] followed by the variant's name, such as
 * `shkriuss.mergedManifest.release`. `MergedManifest.byVariant()` of
 * core/testing reads them.
 */
internal class MergedManifestsArgument(
    @get:Internal
    val everyVariant: Provider<Map<String, RegularFile>>,
) : CommandLineArgumentProvider {
    /**
     * Each variant's name with its own manifest, one input each, sorted by
     * name. So the tests run again when a variant is added or renamed, and
     * when one variant's manifest takes on another's content. A single
     * file collection of the three would miss that: it sees three files
     * named `AndroidManifest.xml`, and the same contents in any order.
     */
    @get:Nested
    val variants: List<VariantManifest>
        get() = everyVariant.get().keys.sorted().map { name ->
            VariantManifest(name, everyVariant.map { it.getValue(name) })
        }

    override fun asArguments(): Iterable<String> =
        everyVariant.get().map { (name, manifest) -> "-D$PREFIX$name=${manifest.asFile.absolutePath}" }

    companion object {
        /** How the name of each system property starts. */
        const val PREFIX = "shkriuss.mergedManifest."
    }
}

/**
 * Lets at most [MOST_TEST_JVMS_AT_ONCE] unit-test tasks of the whole build
 * run at once, each in a JVM of its own. With Robolectric's graphics such
 * a JVM takes up to 3 GB. Four at once, beside Gradle, outgrow the 16 GB
 * of a GitHub runner, and the runner stops answering
 * (docs/development/ci.md, "Job Check").
 */
internal fun Project.limitTestJvmsAtOnce() {
    val jvms = gradle.sharedServices.registerIfAbsent(TEST_JVMS_SERVICE, TestJvms::class.java) {
        maxParallelUsages.set(MOST_TEST_JVMS_AT_ONCE)
    }
    tasks.withType<Test>().configureEach { usesService(jvms) }
}

/** How many unit-test JVMs may run at once. */
internal const val MOST_TEST_JVMS_AT_ONCE = 2

/** The name of the build service whose places the unit-test tasks share. */
internal const val TEST_JVMS_SERVICE = "unitTestJvms"

/** The places of [limitTestJvmsAtOnce]. It holds nothing: Gradle counts its users. */
internal abstract class TestJvms : BuildService<BuildServiceParameters.None>

/** One variant's name and its merged manifest, as inputs of a unit-test task. */
internal class VariantManifest(
    @get:Input
    val name: String,
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    val manifest: Provider<RegularFile>,
)
