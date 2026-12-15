package com.xingkong3027.zhendu

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class GalleryDateTest {
    private val captured = Instant.parse("2021-06-26T20:00:00Z").toEpochMilli()
    private val modified = Instant.parse("2021-07-01T13:00:00Z").toEpochMilli()
    private val migrated = Instant.parse("2024-11-03T10:00:00Z").toEpochMilli()

    @Test fun captureDateTakesPriorityOverFileDates() {
        assertEquals(captured, gallerySortTime(captured, modified, migrated))
    }

    @Test fun migratedVideoWithoutCaptureDateUsesPreservedFileDate() {
        assertEquals(modified, gallerySortTime(0, modified, migrated))
    }

    @Test fun dateAddedIsUsedOnlyWhenBothOlderSourcesAreMissing() {
        assertEquals(migrated, gallerySortTime(-1, 0, migrated))
        assertEquals(0L, gallerySortTime(0, -1, -1))
    }
}
