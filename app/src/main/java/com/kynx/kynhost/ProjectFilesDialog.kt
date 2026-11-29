package com.kynx.kynhost

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun ProjectFilesDialog(project: String, store: ProjectStore, close: () -> Unit) {
    var directory by remember(project) { mutableStateOf("") }
    var path by remember(project) { mutableStateOf<String?>(null) }
    var entries by remember(project) { mutableStateOf(emptyList<Pair<String, Boolean>>()) }
    var text by remember(project) { mutableStateOf("") }
    var error by remember(project) { mutableStateOf<String?>(null) }
    var busy by remember(project) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun work(action: suspend () -> Unit) {
        busy = true
        error = null
        scope.launch {
            try {
                action()
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                error = failure.localizedMessage ?: "Operasi file gagal."
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(project, directory) {
        work { entries = withContext(Dispatchers.IO) { store.browse(project, directory) } }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { Text(path ?: directory.ifEmpty { project }) },
        text = {
            Column {
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (path != null) {
                    OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(),
                        enabled = !busy, maxLines = 12)
                } else {
                    LazyColumn(Modifier.heightIn(max = 320.dp)) {
                        items(entries, key = { it.first }) { (label, folder) ->
                            TextButton(enabled = !busy, onClick = {
                                val selected = listOf(directory, label).filter { it.isNotEmpty() }.joinToString("/")
                                if (folder) {
                                    entries = emptyList()
                                    directory = selected
                                } else work {
                                    text = withContext(Dispatchers.IO) { store.readSource(project, selected) }
                                    path = selected
                                }
                            }) { Text(if (folder) "$label/" else label) }
                        }
                    }
                }
            }
        },
        confirmButton = {
            val selected = path
            if (selected != null) TextButton(enabled = !busy, onClick = {
                work {
                    withContext(Dispatchers.IO) { store.saveSource(project, selected, text) }
                    path = null
                }
            }) { Text("Simpan") }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = {
                when {
                    path != null -> path = null
                    directory.isNotEmpty() -> {
                        entries = emptyList()
                        directory = directory.substringBeforeLast('/', "")
                    }
                    else -> close()
                }
            }) { Text(if (path != null || directory.isNotEmpty()) "Kembali" else "Tutup") }
        }
    )
}
