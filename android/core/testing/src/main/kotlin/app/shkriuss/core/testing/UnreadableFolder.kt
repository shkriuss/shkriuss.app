package app.shkriuss.core.testing

import java.io.File
import java.nio.file.DirectoryIteratorException
import java.nio.file.Files

/**
 * A folder that opens, and whose names then cannot be read, as when the
 * phone's storage fails in the middle of a list. `File.listFiles` hides
 * that: it gives an empty list. So a test needs a real folder that fails.
 *
 * Linux has one: the folder `net` in `/proc` of a process that has ended
 * while its parent has not asked for its result. This keeps such a pair
 * until [close].
 */
class UnreadableFolder : AutoCloseable {
    private val parent = ProcessBuilder("sh", "-c", SCRIPT).start()
    private val folder = File("/proc/${parent.inputStream.bufferedReader().readLine()}/net")

    init {
        val until = System.nanoTime() + MOST_NANOS
        while (!fails()) {
            check(System.nanoTime() < until) { "The names in $folder can still be read" }
            Thread.sleep(1)
        }
    }

    /** Puts a link to the folder in the place of [folder], which must not be there. */
    fun standInFor(folder: File) {
        checkNotNull(folder.parentFile).mkdirs()
        Files.createSymbolicLink(folder.toPath(), this.folder.toPath())
    }

    override fun close() {
        parent.destroyForcibly()
    }

    private fun fails(): Boolean = try {
        Files.newDirectoryStream(folder.toPath()).use { it.count() }
        false
    } catch (_: DirectoryIteratorException) {
        true
    }

    private companion object {
        /**
         * The shell starts a child, says its number and becomes `sleep`,
         * which never asks for the result of a child. The child ends only
         * then: a shell that is still there may ask, and the folder goes.
         */
        const val SCRIPT = "(until read -r name < /proc/$$/comm && [ \"\$name\" = sleep ]; do :; done) & echo $!; exec sleep 600"

        /** Ten seconds. */
        const val MOST_NANOS = 10_000_000_000
    }
}
