package dev.dimension.flare.ui.screen.home

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationScreenPolicyTest {
    @Test
    fun compactScreenSwitchesToAccountDropdownAboveThreeAccounts() {
        assertFalse(shouldUseNotificationAccountDropdown(accountCount = 0, isCompactScreen = true))
        assertFalse(shouldUseNotificationAccountDropdown(accountCount = 1, isCompactScreen = true))
        assertFalse(shouldUseNotificationAccountDropdown(accountCount = 3, isCompactScreen = true))
        assertTrue(shouldUseNotificationAccountDropdown(accountCount = 4, isCompactScreen = true))
        assertTrue(shouldUseNotificationAccountDropdown(accountCount = 10, isCompactScreen = true))
    }

    @Test
    fun wideScreenSwitchesToAccountDropdownAboveSixAccounts() {
        assertFalse(shouldUseNotificationAccountDropdown(accountCount = 4, isCompactScreen = false))
        assertFalse(shouldUseNotificationAccountDropdown(accountCount = 6, isCompactScreen = false))
        assertTrue(shouldUseNotificationAccountDropdown(accountCount = 7, isCompactScreen = false))
    }
}
