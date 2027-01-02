package app.shkriuss.catalog

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.shkriuss.core.design.ShkScreen
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkSquare
import app.shkriuss.core.design.ShkSquareGrid
import app.shkriuss.core.design.ShkSquareGridHeading
import app.shkriuss.core.design.shkGridRow
import app.shkriuss.core.design.R as DesignR

/**
 * The grid of squares as Photos shows it: the photos of two days, the same
 * while some are chosen, albums with their names, and squares with a line
 * under them. Then one to try.
 */
@Composable
fun SquareGridsPage(modifier: Modifier = Modifier) {
    ShkScreen(modifier = modifier, scrollable = true) {
        PageTitle(stringResource(R.string.page_square_grids_title))
        PageIntro(stringResource(R.string.square_grid_intro))

        ComponentHeading(stringResource(R.string.square_grid_title), stringResource(R.string.square_grid_use))
        ComponentStates(
            listOf(
                ComponentState(R.string.state_squares) { DaysInAFrame(chosen = null) {} },
                ComponentState(R.string.state_squares_chosen) { DaysInAFrame(chosen = SampleChosenPhotos) {} },
                ComponentState(R.string.state_squares_albums) { Albums() },
                ComponentState(R.string.state_squares_line) { PhotosWithALine() },
                ComponentState(R.string.state_try_squares) { DaysToTry() },
            ),
            wideColumns = 1,
        )
    }
}

/** The days of the samples, where a long press starts choosing and a tap then goes on with it. */
@Composable
private fun DaysToTry() {
    var chosen by rememberSaveable { mutableStateOf(emptyList<Int>()) }
    DaysInAFrame(chosen.ifEmpty { null }) { photos ->
        chosen = if (chosen.containsAll(photos)) chosen - photos.toSet() else (chosen + photos).distinct()
    }
}

/** [SampleDays] in a frame, with the photos [chosen], or none being chosen if that is null. [onChoose] hears which a tap means. */
@Composable
private fun DaysInAFrame(chosen: Collection<Int>?, onChoose: (List<Int>) -> Unit) {
    SampleFrame(DaysHeight) {
        ShkSquareGrid(Modifier.fillMaxSize()) {
            SampleDays.forEach { day -> sampleDay(day, chosen, onChoose) }
        }
    }
}

/** The heading and the photos of [day]. */
private fun LazyGridScope.sampleDay(day: SampleDay, chosen: Collection<Int>?, onChoose: (List<Int>) -> Unit) {
    shkGridRow(key = day) {
        ShkSquareGridHeading(
            text = stringResource(day.heading),
            allDescription = stringResource(day.all),
            onChooseAll = { onChoose(day.photos) },
            allChosen = chosen?.containsAll(day.photos),
        )
    }
    items(day.photos, key = { it }) { photo ->
        val isVideo = photo == VIDEO
        ShkSquare(
            spoken = stringResource(if (isVideo) R.string.sample_video_spoken else R.string.sample_photo_spoken, photo),
            onClick = {},
            image = if (photo == UNREADABLE || photo == ON_ITS_WAY) null else rememberSamplePhoto(photo),
            icon = if (photo == UNREADABLE) painterResource(DesignR.drawable.shk_icon_error) else null,
            sign = if (isVideo) painterResource(R.drawable.sample_icon_play) else null,
            onChoose = { onChoose(listOf(photo)) },
            chosen = chosen?.contains(photo),
        )
    }
}

/** Larger squares, further apart, with a name and a line: as albums are. */
@Composable
private fun Albums() {
    SampleFrame(AlbumsHeight) {
        ShkSquareGrid(Modifier.fillMaxSize(), minSquareSize = AlbumSize, spacing = ShkSpacing.Small) {
            items(SampleAlbums, key = { it.name }) { album ->
                val name = stringResource(album.title)
                val line = if (album.photos == 0) {
                    stringResource(R.string.sample_album_empty)
                } else {
                    pluralStringResource(R.plurals.sample_photos, album.photos, album.photos)
                }
                ShkSquare(
                    spoken = stringResource(R.string.sample_album_spoken, name, line),
                    onClick = {},
                    image = if (album.photos == 0) null else rememberSamplePhoto(album.ordinal),
                    title = name,
                    line = line,
                )
            }
        }
    }
}

/** Squares with a line under them: as photos in the trash are. */
@Composable
private fun PhotosWithALine() {
    SampleFrame(LinesHeight) {
        ShkSquareGrid(Modifier.fillMaxSize()) {
            items(SampleDays.first().photos, key = { it }) { photo ->
                val line = pluralStringResource(R.plurals.sample_days_left, photo, photo)
                ShkSquare(
                    spoken = stringResource(R.string.sample_photo_and_line, stringResource(R.string.sample_photo_spoken, photo), line),
                    onClick = {},
                    image = rememberSamplePhoto(photo),
                    line = line,
                )
            }
        }
    }
}

/** A frame [height] tall with the margins of a screen. A grid scrolls by itself, so it needs a height. */
@Composable
private fun SampleFrame(height: Dp, content: @Composable () -> Unit) {
    WindowFrame(height = height) { Box(Modifier.padding(ShkSpacing.ScreenMargin)) { content() } }
}

/** A made-up day: its heading, the words of its check, and the numbers of its photos. */
private enum class SampleDay(@param:StringRes val heading: Int, @param:StringRes val all: Int, val photos: List<Int>) {
    Newest(R.string.sample_day_newest, R.string.sample_all_of_newest, (1..5).toList()),
    Older(R.string.sample_day_older, R.string.sample_all_of_older, (6..13).toList()),
}

private val SampleDays = SampleDay.entries

/** A made-up album: its name, and how many photos it holds. */
private enum class SampleAlbum(@param:StringRes val title: Int, val photos: Int) {
    Garden(R.string.sample_album_garden, 1),
    Nobody(R.string.sample_album_new, 0),
    Summer(R.string.sample_long_card_title, 214),
}

private val SampleAlbums = SampleAlbum.entries

/** What is chosen in the sample: the whole newest day, and one photo and the unreadable one of the older. */
private val SampleChosenPhotos = (1..5).toList() + listOf(6, UNREADABLE)

/** The photo of the samples that is a video. */
private const val VIDEO = 2

/** The photo of the samples that cannot be shown. */
private const val UNREADABLE = 8

/** The photo of the samples whose picture is still on its way. */
private const val ON_ITS_WAY = 9

/** The smallest square of an album, as in Photos. */
private val AlbumSize = 160.dp

/** The heights of the frames. On a phone the first shows both days, and the others the squares of two rows. */
private val DaysHeight = 560.dp
private val AlbumsHeight = 480.dp
private val LinesHeight = 320.dp
