package com.moneroid.app.security

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceChecksTest {
    @Test fun theWorstCheckDecidesTheLight() {
        fun light(vararg levels: CheckLevel) = DeviceChecks.overall(levels.map { DeviceCheck(0, 0, it) })
        assertEquals(CheckLevel.GOOD, light(CheckLevel.GOOD, CheckLevel.GOOD))
        assertEquals(CheckLevel.WARNING, light(CheckLevel.GOOD, CheckLevel.WARNING))
        assertEquals(CheckLevel.BAD, light(CheckLevel.WARNING, CheckLevel.BAD, CheckLevel.GOOD))
    }

    @Test fun securityUpdatesAreRecentFor90Days() {
        val today = LocalDate.of(2026, 12, 23)
        assertTrue(DeviceChecks.isRecent("2026-12-05", today))
        assertTrue(DeviceChecks.isRecent("2026-09-24", today))
        assertFalse(DeviceChecks.isRecent("2026-09-23", today))
        assertFalse(DeviceChecks.isRecent("", today))
        assertFalse(DeviceChecks.isRecent(null, today))
    }
}
