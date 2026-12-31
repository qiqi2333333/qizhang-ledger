package net.ankio.ledger.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class AutoExportSpecTest {
    @Test fun defaultsDenyEveryTrigger() {
        val config = AutoExportSpec.Config()
        assertFalse(config.enabled)
        assertFalse(config.externalEnabled)
        assertEquals(AutoExportSpec.Format.GENERAL, config.format)
        assertEquals(AutoExportSpec.Schedule.NONE, config.schedule)
        assertEquals(AutoExportSpec.DEFAULT_RETENTION, config.retention)
        AutoExportSpec.Trigger.entries.forEach { assertFalse(config.allows(it)) }
    }

    @Test fun externalInterfaceRequiresBothSwitches() {
        val enabledOnly = AutoExportSpec.Config(enabled = true)
        assertTrue(enabledOnly.allows(AutoExportSpec.Trigger.INTERNAL))
        assertFalse(enabledOnly.allows(AutoExportSpec.Trigger.EXTERNAL))
        assertFalse(enabledOnly.allows(AutoExportSpec.Trigger.SCHEDULE))
        assertFalse(enabledOnly.allows(AutoExportSpec.Trigger.ON_CHANGE))

        val external = enabledOnly.copy(externalEnabled = true)
        assertTrue(external.allows(AutoExportSpec.Trigger.EXTERNAL))
        assertFalse(external.allows(AutoExportSpec.Trigger.SCHEDULE))
        assertFalse(external.allows(AutoExportSpec.Trigger.ON_CHANGE))

        val daily = enabledOnly.copy(schedule = AutoExportSpec.Schedule.DAILY)
        assertTrue(daily.allows(AutoExportSpec.Trigger.SCHEDULE))
        assertFalse(daily.allows(AutoExportSpec.Trigger.ON_CHANGE))

        val onChange = enabledOnly.copy(schedule = AutoExportSpec.Schedule.ON_CHANGE)
        assertTrue(onChange.allows(AutoExportSpec.Trigger.ON_CHANGE))
        assertFalse(onChange.allows(AutoExportSpec.Trigger.SCHEDULE))
    }

    @Test fun fileNamesAreSafeSortableAndFormatSpecific() {
        val zone = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
            val first = AutoExportSpec.fileName(AutoExportSpec.Format.GENERAL, 1_700_000_000_123L)
            val second = AutoExportSpec.fileName(AutoExportSpec.Format.WECHAT, 1_700_000_001_000L)
            assertEquals("柒账-自动导出-通用-20231114-221320-123.csv", first)
            assertEquals("柒账-自动导出-微信-20231114-221321-000.csv", second)
            assertFalse(first.contains("/"))
            assertFalse(first.contains("\\"))
            assertFalse(first.contains(".."))
        } finally {
            TimeZone.setDefault(zone)
        }
    }

    @Test fun parseRequestValidatesWithoutSilentFallback() {
        assertEquals(
            AutoExportSpec.Request(AutoExportSpec.Format.GENERAL, AutoExportSpec.Trigger.INTERNAL),
            AutoExportSpec.parseRequest(null, null),
        )
        assertEquals(
            AutoExportSpec.Request(AutoExportSpec.Format.QIANJI, AutoExportSpec.Trigger.EXTERNAL),
            AutoExportSpec.parseRequest("qianji", "external"),
        )
        assertNull(AutoExportSpec.parseRequest("unknown", null))
        assertNull(AutoExportSpec.parseRequest(null, "shell"))
        assertNull(AutoExportSpec.parseRequest("general", "x".repeat(64)))
        assertNull(AutoExportSpec.parseRequest("x".repeat(64), "external"))
    }

    @Test fun retentionIsBoundedAndOnlyAutomaticFilesExpire() {
        assertEquals(AutoExportSpec.MIN_RETENTION, AutoExportSpec.sanitizeRetention(-5))
        assertEquals(AutoExportSpec.MAX_RETENTION, AutoExportSpec.sanitizeRetention(999))
        assertEquals(4, AutoExportSpec.sanitizeRetention(4))

        val names = listOf(
            "柒账-自动导出-通用-20231114-221320-000.csv",
            "柒账-自动导出-通用-20231115-221320-000.csv",
            "柒账-自动导出-支付宝-20231116-221320-000.csv",
            "柒账-自动导出-通用-20231120-221320-000.csv",
            "柒账-自动导出-手动保留.csv",
            "柒账-自动导出-其他-20231117-221320-000.csv",
            "柒账-完整备份-20231117-221320.zip",
            "柒账-全部账单-20231118.csv",
            "柒账-自动导出-通用-20231119-221320-000.csv",
        )
        assertEquals(
            listOf(
                "柒账-自动导出-通用-20231115-221320-000.csv",
                "柒账-自动导出-通用-20231114-221320-000.csv",
            ),
            AutoExportSpec.expiredNames(names, 3),
        )
        assertTrue(AutoExportSpec.expiredNames(names, 10).isEmpty())
    }

    @Test fun fallbackFormatOnlyWhenOmitted() {
        val format = AutoExportSpec.Format.WECHAT
        for (trigger in AutoExportSpec.Trigger.entries) {
            assertEquals(format, AutoExportSpec.parseRequest(null, trigger.key, format)?.format)
            assertEquals(format, AutoExportSpec.parseRequest("", trigger.key, format)?.format)
            assertEquals(AutoExportSpec.Format.GENERAL, AutoExportSpec.parseRequest("general", trigger.key, format)?.format)
            assertNull(AutoExportSpec.parseRequest("wrong", trigger.key, format))
        }
    }

    @Test fun externalIdsAreMandatoryAndInternalExportsNeedNoId() {
        assertFalse(AutoExportSpec.validRequestId(""))
        assertFalse(AutoExportSpec.acceptsRequestId(AutoExportSpec.Trigger.EXTERNAL, ""))
        assertFalse(AutoExportSpec.validRequestId("g".repeat(32)))
        assertFalse(AutoExportSpec.validRequestId(" ".repeat(32)))
        for (trigger in AutoExportSpec.Trigger.entries) {
            assertEquals(trigger != AutoExportSpec.Trigger.EXTERNAL, AutoExportSpec.acceptsRequestId(trigger, ""))
            assertEquals(trigger == AutoExportSpec.Trigger.EXTERNAL, AutoExportSpec.acceptsRequestId(trigger, "Af".repeat(16)))
        }
        assertTrue(AutoExportSpec.validRequestId("ab12".repeat(8)))
        assertTrue(AutoExportSpec.validRequestId("A".repeat(32)))
        assertFalse(AutoExportSpec.validRequestId("a".repeat(33)))
        assertFalse(AutoExportSpec.validRequestId("../file"))
    }

    @Test fun changesAreCoalescedWithoutPostponingTheLastWriteIndefinitely() {
        assertEquals(1000L, AutoExportSpec.nextChangeAt(1000, 0))
        assertEquals(301000L, AutoExportSpec.nextChangeAt(1001, 1000))
        assertEquals(301000L, AutoExportSpec.nextChangeAt(300999, 1000))
        assertEquals(400000L, AutoExportSpec.nextChangeAt(400000, 1000))
        assertEquals(500L, AutoExportSpec.nextChangeAt(500, 1000))
        assertEquals(3, AutoExportSpec.sanitizeRetention(1))
    }

    @Test fun utcNamesRemainMonotonicAcrossTheRepeatedHourAndZoneChanges() {
        val original = TimeZone.getDefault()
        try {
            val instant = java.time.Instant.parse("2025-11-02T05:59:59.900Z").toEpochMilli()
            val format = AutoExportSpec.Format.GENERAL
            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"))
            val a = AutoExportSpec.fileName(format, instant)
            val b = AutoExportSpec.fileName(format, instant + 200)
            assertTrue(a < b)
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"))
            assertEquals(a, AutoExportSpec.fileName(format, instant))
            assertTrue(b.endsWith("20251102-060000-100.csv"))
        } finally { TimeZone.setDefault(original) }
    }

    @Test fun rotationUsesCreationOrderEvenWithOldLocalTimeNames() {
        val newest = "柒账-自动导出-通用-20251102-010001-000.csv"
        val middle = "柒账-自动导出-微信-20251102-015959-000.csv"
        val older = "柒账-自动导出-钱迹-20251102-015958-000.csv"
        val oldest = "柒账-自动导出-支付宝-20251102-015957-000.csv"
        val rows = listOf(newest, "柒账-自动导出-我的副本.csv", middle, older, oldest)
        assertEquals(listOf(oldest), AutoExportSpec.expiredInCreationOrder(rows, 3))
    }
}
