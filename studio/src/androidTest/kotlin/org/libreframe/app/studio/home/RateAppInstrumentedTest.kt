package org.libreframe.app.studio.home

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.libreframe.app.studio.RateApp

@RunWith(AndroidJUnit4::class)
class RateAppInstrumentedTest {
    @Test
    fun aTapOpensThePlayListingForThisPackageWithoutLaunchingAnotherTarget() {
        val calls = mutableListOf<Intent>()
        assertTrue(RateApp.open("org.libreframe.app") { calls += it })
        val intent = calls.single()
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("market://details?id=org.libreframe.app", intent.data.toString())
        assertEquals("com.android.vending", intent.`package`)
    }

    @Test
    fun missingPlayStoreOpensTheSameListingInABrowser() {
        val calls = mutableListOf<Intent>()
        assertTrue(RateApp.open("org.libreframe.app") {
            calls += it
            if (calls.size == 1) throw ActivityNotFoundException("No Play Store")
        })
        assertEquals(2, calls.size)
        assertEquals("https://play.google.com/store/apps/details?id=org.libreframe.app", calls.last().data.toString())
        assertNull(calls.last().`package`)
    }

    @Test
    fun deniedOrUnavailableHandlersAreReportedAsUnavailable() {
        var calls = 0
        assertFalse(RateApp.open("org.libreframe.app") {
            calls++
            if (calls == 1) throw SecurityException("Store blocked")
            throw ActivityNotFoundException("No browser")
        })
        assertEquals(2, calls)
    }

    @Test(expected = IllegalStateException::class)
    fun unrelatedFailuresAreNotSilentlyTreatedAsSuccessfulRating() {
        RateApp.open("org.libreframe.app") { throw IllegalStateException("Unexpected failure") }
    }
}
