package com.example.shoemonitor

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDateTime

class RecordingStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val time = LocalDateTime.of(2026, 12, 5, 14, 3, 9)

    @Test
    fun namesFilesAfterTheStartTimeWithoutOverwriting() {
        val store = RecordingStore(folder.root.resolve("recordings"))

        val first = store.createFile("Shoe_R", time)
        val second = store.createFile("Shoe_R", time)
        val third = store.createFile("a/b c", time.plusMinutes(1))

        assertEquals("2026-12-05_14-03-09_Shoe_R.csv", first.name)
        assertEquals("2026-12-05_14-03-09_Shoe_R_2.csv", second.name)
        assertEquals("2026-12-05_14-04-09_a_b_c.csv", third.name)
        assertEquals(third.name, store.list().first().name)
        assertEquals(3, store.list().size)
    }

    @Test
    fun deletesRecording() {
        val store = RecordingStore(folder.root)
        val file = store.createFile(null, time)

        store.delete(file.name)

        assertEquals(emptyList<StoredRecording>(), store.list())
    }
}
