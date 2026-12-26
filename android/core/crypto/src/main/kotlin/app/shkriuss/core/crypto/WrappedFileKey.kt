package app.shkriuss.core.crypto

/**
 * What a wrapped file key says of itself without being opened (kind 4 in
 * crypto-design.md). Sync asks which key sealed it, to know whether the
 * record of a file can be sent.
 */
object WrappedFileKey {
    /**
     * The ID of the `file-key` key that sealed [wrapped], from its bytes 6
     * to 9. Null if [wrapped] is too short to name one, as the empty key of
     * a wiped record is. Nothing else is checked: [FileCrypto.unwrap] says
     * whether the key opens.
     */
    fun keyIdOf(wrapped: ByteArray): KeyId? = SealedBlobs.keyIdNamedIn(wrapped)
}
