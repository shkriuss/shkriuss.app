package app.shkriuss.feature.meals

import java.util.concurrent.atomic.AtomicBoolean

/**
 * Whether this run of Meals waits for the camera: from the moment the
 * form made the empty capture file and the camera may start, until the
 * camera returned, could not start, or its form closed. Only then does
 * [CameraProvider] open the capture file (docs/apps/meals/spec.md,
 * "Taking a photo", point 2). It lives in memory only, so a new run of
 * Meals, after Android stopped it while the camera was open, refuses the
 * camera.
 */
class CameraWait {
    private val waiting = AtomicBoolean(false)

    /** True while this run waits for the camera. */
    val isWaiting: Boolean
        get() = waiting.get()

    /** The camera may start now. */
    fun start() = waiting.set(true)

    /** The camera returned, could not start, or its form closed. */
    fun end() = waiting.set(false)
}
