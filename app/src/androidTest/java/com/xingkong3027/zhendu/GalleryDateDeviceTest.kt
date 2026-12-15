package com.xingkong3027.zhendu

import android.content.ContentUris
import android.provider.MediaStore
import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class GalleryDateDeviceTest {
    @Test fun selectorUsesFileDateBeforeImportDate() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val resolver = instrumentation.targetContext.contentResolver
        val catalog = queryGallery(resolver)
        val columns = arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.VOLUME_NAME,
            MediaStore.Video.Media.DATE_TAKEN, MediaStore.Video.Media.DATE_MODIFIED, MediaStore.Video.Media.DATE_ADDED)
        val requestedDate = InstrumentationRegistry.getArguments().getString("galleryDate")?.let(LocalDate::parse)
        val requestedFolder = InstrumentationRegistry.getArguments().getString("galleryFolder")
        val zone = ZoneId.systemDefault()
        fun day(millis: Long): LocalDate? = millis.takeIf { it > 0 }?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }

        val oldTimes = mutableMapOf<String, Long>()
        var checked = 0
        val cursor = resolver.query(galleryCollection, columns, "${MediaStore.Video.Media.IS_PENDING}=0", null, null)
        assertNotNull(cursor)
        checkNotNull(cursor).use {
            while (it.moveToNext()) {
                val volume = it.getString(1) ?: MediaStore.VOLUME_EXTERNAL
                val uri = ContentUris.withAppendedId(MediaStore.Video.Media.getContentUri(volume), it.getLong(0)).toString()
                val taken = it.getLong(2)
                val modified = it.getLong(3) * 1000
                val added = it.getLong(4) * 1000
                val expected = when {
                    taken > 0 -> taken
                    modified > 0 -> modified
                    else -> maxOf(0, added)
                }
                assertEquals(expected, catalog.byUri[uri]?.time)
                if (requestedDate != null) oldTimes[uri] = if (taken > 0) taken else if (added > 0) added else modified
                checked++
            }
        }
        assertEquals(checked, catalog.videos.size)
        assertEquals(catalog.videos.map { it.time }.sortedDescending(), catalog.videos.map { it.time })

        val summary = buildList {
            if (requestedDate != null) {
                val oldGroup = oldTimes.filterValues { day(it) == requestedDate }.keys
                val newGroup = catalog.videos.filter { day(it.time) == requestedDate }
                val movedToDays = oldGroup.mapNotNull { uri -> day(catalog.byUri.getValue(uri).time) }.distinct().size
                add("day=$requestedDate videos=$checked old=${oldGroup.size} new=${newGroup.size} oldGroupDatesNow=$movedToDays")
            }
            if (requestedFolder != null) {
                val folder = catalog.videos.filter { it.path == requestedFolder }
                val groups = folder.groupingBy { day(it.time)?.toString() ?: "unknown" }.eachCount()
                add("folderCount=${folder.size} days=$groups")
            }
        }
        if (summary.isNotEmpty()) {
            instrumentation.sendStatus(2, Bundle().apply { putString("galleryAudit", summary.joinToString("\n")) })
        }
    }
}
