package app.shkriuss.core.data

/**
 * SQL that every record table's DAO shares. Room needs the table name
 * written out in each query, so the parts that stay the same live here.
 */
object RecordSql {
    /**
     * The end of a "changed since" query, after `WHERE`. A DAO writes
     * `@Query("SELECT * FROM <table> WHERE " + RecordSql.CHANGED_SINCE)`.
     *
     * - It finds every record whose change number is above
     *   `:afterChangeNumber`, deleted records included, oldest change
     *   first, at most `:limit` of them.
     * - Change numbers are unique, so paging never skips or repeats a
     *   record. They do not depend on the clock.
     * - The unique index on `changeNumber` serves it. The order then needs
     *   no sorting.
     */
    const val CHANGED_SINCE: String =
        "changeNumber > :afterChangeNumber ORDER BY changeNumber LIMIT :limit"

    /**
     * A condition, after `WHERE`, that holds for a record with a time
     * outside the times a record can hold ([RecordTimes]): an older
     * version stored it while the phone's clock was before 1970 or past
     * the year 9999. A DAO writes
     * `@Query("SELECT id FROM <table> WHERE " + RecordSql.TIMES_OUTSIDE_LIMITS)`,
     * and the app repairs each such record with [RecordWriter.repair]. The
     * condition is in brackets, so a DAO can add its own with `OR`.
     */
    const val TIMES_OUTSIDE_LIMITS: String =
        "(createdAt < 0 OR createdAt > ${RecordTimes.LAST_MILLIS}" +
            " OR updatedAt < 0 OR updatedAt > ${RecordTimes.LAST_MILLIS}" +
            " OR deletedAt < 0 OR deletedAt > ${RecordTimes.LAST_MILLIS})"

    /**
     * The characters that Kotlin's `trim` takes from both ends of a text,
     * as the second value of SQLite's `trim`, which alone takes only the
     * space. `trim(title, SPACES) != title` holds for a title that an
     * older version stored with a space at an end (ADR 0061). U+180E is
     * one on Android 15 and 16 only, so the app's own rule decides about
     * each title that is found.
     */
    const val SPACES: String =
        "char(9, 10, 11, 12, 13, 28, 29, 30, 31, 32, 160, 5760, 6158, 8192, 8193, 8194, 8195, 8196, 8197, 8198, 8199, 8200," +
            " 8201, 8202, 8232, 8233, 8239, 8287, 12288)"

    /**
     * A pattern for SQLite's `GLOB` that holds for a text with a control
     * character, or a line or paragraph separator, anywhere in it: what no
     * column of one line holds (ADR 0061). `GLOB` and `length` stop at a
     * NUL. Where a text may hold one, `instr(title, char(0)) > 0` finds it.
     */
    const val CONTROL_CHARACTER: String = "char(42, 91, 1, 45, 31, 127, 45, 159, 8232, 8233, 93, 42)"

    /** [CONTROL_CHARACTER] for a column of several lines: it does not hold for a tab or a line feed. */
    const val CONTROL_CHARACTER_IN_LINES: String =
        "char(42, 91, 1, 45, 8, 11, 45, 31, 127, 45, 159, 8232, 8233, 93, 42)"
}

/**
 * The change number before every change. Change numbers start at 1. To
 * read every change, start here.
 */
const val BEFORE_FIRST_CHANGE: Long = 0L
