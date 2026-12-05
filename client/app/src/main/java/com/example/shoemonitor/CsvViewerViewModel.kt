package com.example.shoemonitor

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream

data class CsvViewerState(
    val storedRecordings: List<StoredRecording> = emptyList(),
    val isLoading: Boolean = false,
    val fileName: String? = null,
    /** True if the opened file is one of [storedRecordings], so it can be exported */
    val isStored: Boolean = false,
    val recording: CsvRecording? = null,
    val message: String? = null,
    val error: String? = null,
)

/** Manages the stored recordings and keeps the opened one across tab switches and configuration changes. */
class CsvViewerViewModel(application: Application) : AndroidViewModel(application) {

    private val store = RecordingStore(application)
    private val resolver = application.contentResolver

    private val _state = MutableStateFlow(CsvViewerState())
    val state = _state.asStateFlow()

    private var loadJob: Job? = null

    fun refresh() {
        viewModelScope.launch {
            val recordings = withContext(Dispatchers.IO) { store.list() }
            _state.update { it.copy(storedRecordings = recordings) }
        }
    }

    fun openStored(name: String) {
        load(isStored = true) { name to store.file(name).inputStream() }
    }

    /** Opens a file from outside of the app. */
    fun openExternal(uri: Uri) {
        load(isStored = false) {
            val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
            val input = resolver.openInputStream(uri) ?: throw IOException("A fájl nem nyitható meg")
            name to input
        }
    }

    /** Returns from the opened file to the list. */
    fun close() {
        loadJob?.cancel()
        _state.update { CsvViewerState(storedRecordings = it.storedRecordings) }
    }

    /** Copies a stored recording to the location chosen by the user. */
    fun export(name: String, target: Uri) {
        viewModelScope.launch {
            val error = withContext(Dispatchers.IO) {
                try {
                    val output = resolver.openOutputStream(target, "wt")
                        ?: throw IOException("A célfájl nem nyitható meg")
                    output.use { out -> store.file(name).inputStream().use { it.copyTo(out) } }
                    null
                } catch (e: IOException) {
                    "Exportálási hiba: ${e.message}"
                } catch (e: SecurityException) {
                    "Nincs hozzáférés a célfájlhoz"
                }
            }
            _state.update { it.copy(message = if (error == null) "Exportálva: $name" else null, error = error) }
        }
    }

    fun delete(name: String) {
        viewModelScope.launch {
            val isDeleted = withContext(Dispatchers.IO) { store.delete(name) }
            _state.update {
                it.copy(message = null, error = if (isDeleted) null else "A törlés nem sikerült")
            }
            refresh()
        }
    }

    /** @param open returns the name and the content of the file */
    private fun load(isStored: Boolean, open: () -> Pair<String?, InputStream>) {
        loadJob?.cancel()
        _state.update { CsvViewerState(storedRecordings = it.storedRecordings, isLoading = true) }
        loadJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    val (name, input) = open()
                    val recording = input.bufferedReader().useLines { CsvParser.parse(it) }
                    CsvViewerState(fileName = name, isStored = isStored, recording = recording)
                } catch (e: IOException) {
                    CsvViewerState(error = "Olvasási hiba: ${e.message}")
                } catch (e: SecurityException) {
                    CsvViewerState(error = "Nincs hozzáférés a fájlhoz")
                } catch (e: IllegalArgumentException) {
                    CsvViewerState(error = e.message)
                }
            }
            ensureActive()
            _state.update { result.copy(storedRecordings = it.storedRecordings) }
        }
    }
}
