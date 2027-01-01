package app.shkriuss.photos

import android.media.ApplicationMediaCapabilities
import android.media.MediaFeature
import android.media.MediaFormat
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Android may convert a video for an app that does not say it takes the
 * original. The user may delete the original next, so Photos says so for
 * every kind. This reads the list as Android's media provider does;
 * PhotosManifestTest checks that the manifest names it.
 */
@RunWith(RobolectricTestRunner::class)
class OriginalVideosTest {
    @Test
    fun photosTakesEveryKindOfVideoAsItIs() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val capabilities = context.resources.getXml(R.xml.media_capabilities).use(ApplicationMediaCapabilities::createFromXml)

        assertEquals(listOf(MediaFormat.MIMETYPE_VIDEO_HEVC), capabilities.supportedVideoMimeTypes)
        assertEquals(
            setOf(MediaFeature.HdrType.HDR10, MediaFeature.HdrType.HDR10_PLUS, MediaFeature.HdrType.DOLBY_VISION, MediaFeature.HdrType.HLG),
            capabilities.supportedHdrTypes.toSet(),
        )
        assertEquals(emptyList<String>(), capabilities.unsupportedVideoMimeTypes + capabilities.unsupportedHdrTypes)
    }
}
