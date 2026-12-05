package app.shkriuss.buildlogic

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.util.Properties

/**
 * Shows that both builds compile Kotlin inside the Gradle daemon. A Kotlin
 * daemon of its own takes gigabytes more, and a GitHub runner then runs out
 * of memory (docs/development/ci.md, "Job Check"). `build-logic` is a build
 * of its own and does not read the main build's `gradle.properties`, so
 * each file must say it.
 */
class KotlinInGradleDaemonTest {
    @Test
    fun bothBuildsCompileKotlinInsideTheGradleDaemon() {
        listOf(File("gradle.properties"), File("../gradle.properties")).forEach { file ->
            val properties = Properties().apply { file.inputStream().use { load(it) } }
            assertEquals(file.canonicalPath, "in-process", properties.getProperty("kotlin.compiler.execution.strategy"))
        }
    }
}
