package app.shkriuss.feature.tasks.data

/** SQL that the DAOs of Tasks share. */
object TasksSql {
    private const val HEX = "[0-9a-f]"
    private const val HEX4 = HEX + HEX + HEX + HEX

    /**
     * A GLOB pattern that an ID matches when it is 36 characters, lower
     * case, a version 4 UUID, as `RecordIds` of `core/data` checks it.
     * GLOB tells upper from lower case.
     */
    const val VERSION_4_ID: String =
        HEX4 + HEX4 + "-" + HEX4 + "-4" + HEX + HEX + HEX + "-[89ab]" + HEX + HEX + HEX + "-" + HEX4 + HEX4 + HEX4

    /** The rows that are not deleted and whose own ID is not [VERSION_4_ID]. */
    const val LIVE_WITH_OTHER_ID: String = "deletedAt IS NULL AND id NOT GLOB '" + VERSION_4_ID + "'"
}
