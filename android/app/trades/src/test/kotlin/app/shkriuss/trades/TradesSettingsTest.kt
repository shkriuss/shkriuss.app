package app.shkriuss.trades

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.trades.R
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The section About of Settings with Licences (docs/apps/water/spec.md,
 * "Licences", which docs/apps/trades/spec.md follows), with the real
 * activity on a phone. How the screen works on a tablet is tested in
 * `core/design`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedTradesApp::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TradesSettingsTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var scenario: ActivityScenario<TradesActivity>

    @Before
    fun openLicences() {
        use24HourClock()
        scenario = ActivityScenario.launch(TradesActivity::class.java)
        compose.waitForText(words(R.string.trades_empty_title))
        compose.openLicences()
    }

    @After
    fun closeTheScreen() = scenario.close()

    private fun pressBack() {
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    @Test
    fun licencesListsEveryPartByNameAndATapShowsItsNoticeAndItsLicence() {
        listOf(
            "AndroidX libraries",
            "BIP-39 English word list",
            "Jetpack Compose and Material 3",
            "Kotlin standard library",
            "kotlinx.coroutines",
            "Protocol Buffers, inside Tink",
            "Tink for Java",
        ).forEach { compose.onNode(hasText(it) and hasClickAction()).assertExists() }

        compose.tap("BIP-39 English word list")
        compose.waitForText("Copyright (c) 2013-2016 Pavol Rusnak", substring = true)
        compose.onNode(hasText("MIT License")).assert(isHeading())
        compose.onNode(hasText("Permission is hereby granted, free of charge", substring = true)).assertExists()
    }

    @Test
    fun backClosesTheNoticeThenLicencesThenGoesToTrades() {
        val intro = words(DesignR.string.shk_licences_intro, "Trades")
        compose.tap("Tink for Java")
        compose.waitForText("Copyright 2017 Google Inc.", substring = true)

        pressBack()
        compose.waitForText(intro)
        pressBack()
        compose.waitForText(words(R.string.trades_version))
        compose.onAllNodes(hasText(intro)).assertCountEquals(0)
        pressBack()
        compose.waitForText(words(R.string.trades_empty_title))
    }

    @Test
    fun aTurnOfThePhoneKeepsLicencesAndItsOpenNotice() {
        compose.tap("Tink for Java")
        compose.waitForText("Copyright 2017 Google Inc.", substring = true)
        scenario.recreate()

        compose.waitForText("Copyright 2017 Google Inc.", substring = true)
        pressBack()
        compose.waitForText(words(DesignR.string.shk_licences_intro, "Trades"))
    }

    @Test
    fun theNoticeOfAndroidXNamesTrades() {
        compose.tap("AndroidX libraries")

        compose.waitForText("In Trades: Activity", substring = true)
    }
}

/** A phone, close to the Pixel 9 Pro, as in the screenshots. */
private const val PHONE = "w411dp-h914dp-normal-long-notround-port-420dpi"
