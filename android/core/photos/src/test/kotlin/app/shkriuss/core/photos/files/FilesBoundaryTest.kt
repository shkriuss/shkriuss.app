package app.shkriuss.core.photos.files

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The part of this module for encrypted files knows no photo (ADR 0054,
 * "`core/photos`, and later Drive and Photos"): it names nothing of the
 * part for photos, no image of Android and no screen. Notes and Drive take
 * it for files that are no photos.
 *
 * The test reads the whole text of each file, so a name that is written
 * out in full without an import is caught too.
 */
class FilesBoundaryTest {
    /** The folder of this module, found from wherever Gradle runs the test. */
    private val module: File = generateSequence(File("").absoluteFile) { it.parentFile }
        .first { File(it, "settings.gradle.kts").isFile && File(it, "build-logic").isDirectory }
        .let { File(it, "core/photos") }

    private val main = File(module, "src/main/kotlin/app/shkriuss/core/photos")

    @Test
    fun theFilePartNamesNoPhoto() {
        val sources = File(main, "files").walkTopDown().filter { it.extension == "kt" }.toList()
        assertTrue("The test must read the file part, and found only ${sources.map { it.name }}", sources.any { it.name == "StreamStore.kt" })

        val problems = sources.flatMap { file -> problemsIn(file.readText()).map { "${file.name}: $it" } }

        assertEquals(emptyList<String>(), problems)
    }

    @Test
    fun thePhotoPartItselfWouldNotPass() {
        val found = main.listFiles { file -> file.extension == "kt" }.orEmpty().flatMap { problemsIn(it.readText()) }.toSet()

        assertEquals(
            setOf(
                "is in the photo part",
                "names android.graphics.",
                "names android.provider.MediaStore",
                "names androidx.activity.",
                "names androidx.compose.",
                "names app.shkriuss.core.design.",
            ),
            found,
        )
    }

    @Test
    fun whatTheCheckFinds() {
        val forbidden = mapOf(
            "import app.shkriuss.core.photos.PhotoMaker" to "names the photo part",
            "import app.shkriuss.core.photos.*" to "names the photo part",
            "val made = app.shkriuss.core.photos.PhotoMaker.make(source)" to "names the photo part",
            "import android.graphics.Bitmap" to "names android.graphics.",
            "import android.provider.MediaStore" to "names android.provider.MediaStore",
            "import androidx.compose.runtime.Composable" to "names androidx.compose.",
        )
        forbidden.forEach { (line, problem) -> assertEquals(line, listOf(problem), problemsIn("$PACKAGE\n\n$line\n")) }
        assertEquals(listOf("is in the photo part"), problemsIn("package app.shkriuss.core.photos\n\nclass StreamStore\n"))

        val allowed = listOf(
            "import app.shkriuss.core.photos.files.StreamStore",
            "import android.provider.OpenableColumns",
            " * This part of `core/photos` has their streams.",
        )
        allowed.forEach { line -> assertEquals(line, emptyList<String>(), problemsIn("$PACKAGE\n\n$line\n")) }
    }

    /** What is wrong with one source file, as a list of short sentences. Empty if nothing is. */
    private fun problemsIn(text: String): List<String> = buildList {
        val lines = text.lines()
        if (PACKAGE !in lines) add("is in the photo part")
        if (lines.any { !it.startsWith("package ") && PHOTO_PART.containsMatchIn(it) }) add("names the photo part")
        NAMES.forEach { name -> if (name in text) add("names $name") }
    }

    private companion object {
        const val PACKAGE = "package app.shkriuss.core.photos.files"

        /** A name of this module that is not in the file part. */
        val PHOTO_PART = Regex("""app\.shkriuss\.core\.photos\.(?!files\b)""")

        val NAMES = listOf(
            "android.graphics.",
            "android.provider.MediaStore",
            "androidx.activity.",
            "androidx.compose.",
            "app.shkriuss.core.design.",
        )
    }
}
