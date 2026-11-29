package com.kynx.kynhost

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun SessionDialog(context: Context, project: String, store: ProjectStore, restoring: Boolean, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    fun process(uri: Uri?) {
        if (uri == null) {
            pending = false
            return
        }
        val secret = password.toCharArray()
        password = ""
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    BotProcess.shared.whileIdle {
                        val home = File(context.filesDir, "bot-home/$project")
                        val directory = store.authDirectory(store.botRoot(project), home, store.variables(project))
                        val resolver = context.contentResolver
                        if (restoring) {
                            val source = resolver.openInputStream(uri) ?: error("Cadangan tidak bisa dibuka.")
                            source.use { SessionBackup.restore(directory, it, secret) }
                        } else {
                            val target = resolver.openOutputStream(uri, "wt") ?: error("Cadangan tidak bisa disimpan.")
                            target.use { SessionBackup.export(directory, it, secret) }
                        }
                    }
                }
                message = if (restoring) "Sesi dipulihkan." else "Cadangan sesi tersimpan."
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                message = error.message ?: "Operasi sesi gagal."
            } finally {
                secret.fill('\u0000')
                pending = false
            }
        }
    }

    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream"), ::process)
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument(), ::process)
    AlertDialog(
        onDismissRequest = { if (!pending) close() },
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text(if (restoring) "Pulihkan sesi" else "Cadangkan sesi") },
        text = {
            Column {
                Text(if (restoring) "Cadangan yang berhasil dibuka akan mengganti folder sesi $project."
                    else "Simpan folder sesi $project dengan kata sandi.")
                OutlinedTextField(password, { password = it }, enabled = !pending,
                    label = { Text("Kata sandi (minimal 8 karakter)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = PasswordVisualTransformation())
                message?.let { Text(it) }
            }
        },
        confirmButton = {
            TextButton(enabled = !pending && password.length >= 8, onClick = {
                pending = true
                message = null
                if (restoring) open.launch(arrayOf("*/*")) else create.launch("$project.khs")
            }) { Text(if (restoring) "Pilih cadangan" else "Simpan cadangan") }
        },
        dismissButton = { TextButton(enabled = !pending, onClick = close) { Text("Tutup") } }
    )
}
