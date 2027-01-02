package app.shkriuss.core.testing

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.photos.PictureTries
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** The preferences file [name] of the test's app. */
fun testPreferences(name: String = "app"): SharedPreferences =
    ApplicationProvider.getApplicationContext<Application>().getSharedPreferences(name, Context.MODE_PRIVATE)

/**
 * The app ends while it decodes the picture [id], [times] times, and starts
 * again, as Android ends one whose memory a picture filled. What was on its
 * way never goes on. [file] is where the app keeps it ([PictureTries]).
 */
fun endsTheApp(id: String, times: Int, file: SharedPreferences = testPreferences()) = repeat(times) {
    val isDecoding = CountDownLatch(1)
    thread(isDaemon = true) {
        PictureTries(file).decode<Any>(id) {
            isDecoding.countDown()
            CountDownLatch(1).await()
            null
        }
    }
    check(isDecoding.await(30, TimeUnit.SECONDS)) { "The picture was not decoded" }
}
