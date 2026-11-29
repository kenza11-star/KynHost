package com.kynx.kynhost

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun EnvironmentDialog(project: String, store: ProjectStore, close: () -> Unit) {
    var text by remember(project) { mutableStateOf("") }
    var error by remember(project) { mutableStateOf<String?>(null) }
    var reveal by remember(project) { mutableStateOf(false) }
    var ready by remember(project) { mutableStateOf(false) }
    var saving by remember(project) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(project) {
        try {
            text = withContext(Dispatchers.IO) { store.readEnvironment(project) }
            ready = true
        } catch (failure: CancellationException) {
            throw failure
        } catch (_: Exception) {
            error = "Gagal membaca ENV lokal."
        }
    }
    AlertDialog(
        onDismissRequest = { if (!saving) close() },
        title = { Text("ENV · $project") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Satu KEY=value per baris. Tersimpan privat di luar folder proyek.")
                TextButton(onClick = { reveal = !reveal }) {
                    Text(if (reveal) "Sembunyikan" else "Tampilkan")
                }
                OutlinedTextField(
                    text, { text = it }, Modifier.fillMaxWidth(),
                    enabled = ready && !saving, maxLines = 6,
                    visualTransformation = if (reveal) VisualTransformation.None else PasswordVisualTransformation()
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = ready && !saving, onClick = {
                saving = true
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) { store.saveEnvironment(project, text) }
                        close()
                    } catch (failure: CancellationException) {
                        throw failure
                    } catch (failure: IllegalArgumentException) {
                        error = failure.message
                    } catch (_: Exception) {
                        error = "Gagal menyimpan ENV lokal."
                    } finally {
                        saving = false
                    }
                }
            }) { Text("Simpan") }
        },
        dismissButton = { TextButton(enabled = !saving, onClick = close) { Text("Batal") } }
    )
}
