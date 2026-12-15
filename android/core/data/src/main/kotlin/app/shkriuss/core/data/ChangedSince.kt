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
}

/**
 * The change number before every change. Change numbers start at 1. To
 * read every change, start here.
 */
const val BEFORE_FIRST_CHANGE: Long = 0L
