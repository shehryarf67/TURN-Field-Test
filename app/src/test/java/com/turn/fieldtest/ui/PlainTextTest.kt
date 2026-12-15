package com.turn.fieldtest.ui

import com.turn.fieldtest.core.BarometerHealth
import com.turn.fieldtest.core.FloorState
import com.turn.fieldtest.data.settings.TurnSettings
import com.turn.fieldtest.platform.wifi.WifiScanIssue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlainTextTest {
    @Test fun wifiOffOffersTheWifiPanel() {
        val notice = assertNotNull(wifiNotice(WifiScanIssue.WIFI_DISABLED))
        assertEquals(WifiNoticeAction.TURN_ON_WIFI, notice.action)
        assertEquals("Wi-Fi is off", notice.title)
    }

    @Test fun throttledScansAreWaitingNotErrors() {
        assertEquals("Waiting for the next Wi-Fi scan", wifiNotice(WifiScanIssue.REQUEST_REJECTED_OR_THROTTLED)?.title)
        assertEquals("Waiting for the next Wi-Fi scan", wifiNotice(WifiScanIssue.CLIENT_RATE_LIMITED)?.title)
    }

    @Test fun everyIssueHasPlainTextAndNoneIsNull() {
        assertNull(wifiNotice(null))
        WifiScanIssue.entries.forEach { issue ->
            val notice = assertNotNull(wifiNotice(issue), issue.name)
            assertTrue(notice.text.isNotBlank() && !notice.text.contains("exception", ignoreCase = true), issue.name)
        }
    }

    @Test fun confidenceBecomesPlainAdvice() {
        assertEquals("Hold the phone still for a moment", NavigationConfidence.HEADING_STALE.advice())
        assertEquals("Walk a few steps to improve your position", NavigationConfidence.LOW.advice())
        assertEquals("Heading unavailable · movement paused", NavigationConfidence.HEADING_UNAVAILABLE.technicalText(null))
    }

    @Test fun mapDescriptionNamesWhereYouAre() {
        assertEquals("You are near C-307, 12 m to Stairs 1", mapStateDescription("C-307", "Stairs 1", 12.2))
        assertEquals("You are near C-307", mapStateDescription("C-307", null, null))
        assertNull(mapStateDescription(null, null, null))
    }

    @Test fun testerToolsOffDropsThePercentageAndTheSource() {
        val floor = LiveFloorUi("f3", "C-F3", 3, 0.92, FloorState.CONFIRMED, BarometerHealth.OK, 1L, emptyList(), "f1", "Barometer")
        assertEquals("C-F3 · 92%", floorChipText(floor))
        assertEquals("C-F3", floorChipText(floor, testerTools = false))
        assertEquals("You're on C-F3", floorBannerText(floor, testerTools = false))
        assertEquals("", fullscreenFloorSuffix(floor, testerTools = false))
    }

    @Test fun testerToolsDefaultToOn() {
        assertTrue(TurnSettings().testerTools)
        assertTrue(TurnAppState().testerTools)
    }
}
