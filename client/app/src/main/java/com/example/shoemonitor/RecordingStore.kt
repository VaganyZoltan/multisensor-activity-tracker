package com.example.shoemonitor

import android.content.Context
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

data class StoredRecording(val name: String, val sizeBytes: Long)

/** The CSV recordings kept in the private storage of the app, named after their start time. */
class RecordingStore(private val directory: File) {

    constructor(context: Context) : this(File(context.filesDir, "recordings"))

    /** Creates an empty file for a new recording. */
    fun createFile(deviceName: String?, startedAt: LocalDateTime = LocalDateTime.now()): File {
        directory.mkdirs()
        // The name comes from the device, so it may contain characters not allowed in file names
        val device = (deviceName ?: "shoe").replace(Regex("[^A-Za-z0-9_-]"), "_")
        val baseName = "${nameTimeFormat.format(startedAt)}_$device"
        var file = File(directory, "$baseName.csv")
        var number = 2
        while (!file.createNewFile()) {
            file = File(directory, "${baseName}_${number++}.csv")
        }
        return file
    }

    /** Newest first */
    fun list(): List<StoredRecording> = directory.listFiles { file -> file.extension == "csv" }
        .orEmpty()
        .sortedByDescending { it.name }
        .map { StoredRecording(it.name, it.length()) }

    fun file(name: String): File = File(directory, name)

    fun delete(name: String): Boolean = file(name).delete()

    private companion object {
        val nameTimeFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss", Locale.US)
    }
}
