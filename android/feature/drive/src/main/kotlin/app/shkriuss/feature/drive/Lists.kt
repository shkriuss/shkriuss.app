package app.shkriuss.feature.drive

import android.icu.text.CollationKey
import android.icu.text.Collator
import android.icu.text.RuleBasedCollator
import app.shkriuss.core.photos.files.NameText
import app.shkriuss.feature.drive.data.FileHead
import app.shkriuss.feature.drive.data.FolderHead
import java.util.Locale

/**
 * What the field **Search files** looks for (docs/apps/drive/spec.md,
 * "Search"): the text that was typed, on one line and without the spaces
 * at both ends. Case is ignored: both sides are lower-cased by Unicode's
 * rules. Nothing else is folded, so "e" does not match "é".
 */
class Search(typed: String) {
    /** What was typed, for "No files match “ticket”." */
    val words: String = NameText.toStore(typed)

    private val wanted = NameText.keyOf(words)

    /** True if nothing is searched, so that the open folder shows. */
    val isEmpty: Boolean get() = words.isEmpty()

    /** True if [name] holds the words. */
    fun isIn(name: String): Boolean = wanted in NameText.keyOf(name)

    /** Where [name] holds the words, for the bold part of a row. Nothing of a name whose length changes in lower case: the places would not be its own. */
    fun matchesIn(name: String): List<IntRange> {
        val key = NameText.keyOf(name)
        if (isEmpty || key.length != name.length) return emptyList()
        return generateSequence(key.indexOf(wanted)) { key.indexOf(wanted, it + wanted.length) }.takeWhile { it >= 0 }.map { it until it + wanted.length }.toList()
    }

    override fun equals(other: Any?): Boolean = other is Search && words == other.words

    override fun hashCode(): Int = words.hashCode()
}

/** What a search found. */
class Found(
    /** The folders, in order. */
    val folders: List<FolderFound>,
    /** The files, in order. */
    val files: List<FileFound>,
) {
    /** True for "No files match “ticket”." */
    val isEmpty: Boolean get() = folders.isEmpty() && files.isEmpty()
}

/** A folder that a search found. */
class FolderFound(
    /** The folder. */
    val folder: FolderHead,
    /** How many shown items are in it. */
    val items: Int,
    /** The names of the folders it is in, the first level's own left out: "Files / Trips / 2026". */
    val place: List<String>,
)

/** A file that a search found. */
class FileFound(
    /** The file. */
    val file: FileHead,
    /** As of a [FolderFound]. */
    val place: List<String>,
)

/**
 * The order of the lists (docs/apps/drive/spec.md, "Files", point 2, and
 * "Trash", point 2). By name, the [language] orders the letters, and the
 * numbers in a name count as numbers, so "Trip 9" comes before "Trip 10".
 */
class DriveLists(private val order: ListOrder, private val language: Locale) {
    /** The folders of an open folder. Files come after them. */
    fun folders(folders: List<FolderInside>): List<FolderInside> = folders.sorted { Sorted(it.folder.name, it.folder.createdAt, it.folder.id) }

    /** The files of an open folder. */
    fun files(files: List<FileHead>): List<FileHead> = files.sorted { Sorted(it.name, it.createdAt, it.id) }

    /** The folders that **Move** shows on one level. */
    fun places(folders: List<FolderHead>): List<FolderHead> = folders.sorted { Sorted(it.name, it.createdAt, it.id) }

    /** The shown items of [all] whose name holds what [search] looks for, in every folder. */
    fun found(all: EveryItem, search: Search): Found {
        val folders = all.shownFolders.filter { search.isIn(it.folder.name) }.toList()
        val files = all.shownFiles.filter { search.isIn(it.name) }.toList()
        // Most of what is found is in a few folders.
        val places = HashMap<String, List<String>>()
        fun namesDownTo(place: String) = places.getOrPut(place) { all.folders.pathOf(place).map { it.name } }
        return Found(
            folders(folders).map { FolderFound(it.folder, it.items, namesDownTo(all.folders.placeOf(it.folder.id))) },
            files(files).map { FileFound(it, namesDownTo(all.folders.placeIn(it.folderId))) },
        )
    }

    /** What a list sorts by. */
    private class Sorted(val name: String, val createdAt: Long, val id: String)

    private fun <T> List<T>.sorted(by: (T) -> Sorted): List<T> {
        val collator = Collator.getInstance(language).apply { (this as? RuleBasedCollator)?.numericCollation = true }
        // One key for each name: a collator compares two texts much slower than two keys.
        val withKeys = map { one -> by(one).let { Triple(collator.getCollationKey(it.name), it, one) } }
        val byName = compareBy<Triple<CollationKey, Sorted, T>> { it.first }
        val newestFirst = compareByDescending<Triple<CollationKey, Sorted, T>> { it.second.createdAt }
        val both = if (order == ListOrder.NAME) byName.then(newestFirst) else newestFirst.then(byName)
        return withKeys.sortedWith(both.thenBy { it.second.id }).map { it.third }
    }

    /** The order of the trash, which the user does not choose. */
    companion object {
        /** The rows of the trash, the latest first. */
        fun trash(items: List<TrashedItem>): List<TrashedItem> = items.sortedWith(compareByDescending<TrashedItem> { it.trashedAt }.thenBy { it.id })
    }
}
