package app.shkriuss.core.photos.fixtures

import app.shkriuss.core.photos.files.CopyTarget
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream

/**
 * Where **Save a copy** writes in a test: the bytes. [startsEmpty] is
 * false for a document that held something before.
 */
class TestTarget(
    private val failWrite: Boolean = false,
    private val startsEmpty: Boolean = true,
) : CopyTarget {
    val written = ByteArrayOutputStream()

    override fun open(): OutputStream = object : OutputStream() {
        override fun write(byte: Int) {
            if (failWrite) throw IOException("The place is full")
            written.write(byte)
        }

        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            if (failWrite) throw IOException("The place is full")
            written.write(bytes, offset, length)
        }
    }

    override fun isEmpty(): Boolean = startsEmpty
}
