package com.turn.fieldtest.ui

import com.turn.fieldtest.platform.wifi.WifiScanIssue
import com.turn.fieldtest.ui.screens.cardWifiNotice
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.Test

class CardWifiNoticeTest {
    @Test fun locationOffWithNoPermissionCardIsShown() {
        assertNotNull(cardWifiNotice(WifiScanIssue.LOCATION_SERVICES_DISABLED, navigationPermissionCardShowing = false))
    }

    @Test fun locationOffWithANavigationPermissionCardIsHidden() {
        assertNull(cardWifiNotice(WifiScanIssue.LOCATION_SERVICES_DISABLED, navigationPermissionCardShowing = true))
    }

    @Test fun wifiOffIsShownEvenWhileAnotherNavigationNoticeIsUp() {
        assertNotNull(cardWifiNotice(WifiScanIssue.WIFI_DISABLED, navigationPermissionCardShowing = true))
    }
}
