package com.kynx.kynhost

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = ProjectStore(File(filesDir, "instances"))
        val runtime = BotRuntime(File(applicationInfo.nativeLibraryDir), File(filesDir, "usr"))
        setContent {
            var consoleOpen by remember { mutableStateOf(false) }
            val processId by BotService.pid.collectAsState()
            val running by BotService.running.collectAsState()
            val runtimeStatus by BotService.status.collectAsState()
            var provisionStatus by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(Unit) {
                provisionStatus = try {
                    withContext(Dispatchers.IO) { RuntimeBootstrap.provision(this@MainActivity) }
                    ""
                } catch (failure: CancellationException) {
                    throw failure
                } catch (failure: Exception) {
                    failure.message ?: "Gagal memasang runtime."
                }
            }
            var selected by rememberSaveable { mutableStateOf<String?>(null) }
            var linking by remember { mutableStateOf<String?>(null) }
            linking?.let { LinkDialog(File(filesDir, "bot-home/$it/link/link.json")) { linking = null } }
            var pending by remember { mutableStateOf<String?>(null) }
            val scope = rememberCoroutineScope()
            var name by rememberSaveable { mutableStateOf("") }
            var status by rememberSaveable { mutableStateOf("") }
            var busy by remember { mutableStateOf(false) }
            var projects by remember { mutableStateOf(emptyList<String>()) }
            var editing by remember { mutableStateOf<String?>(null) }
            var browsing by remember { mutableStateOf<String?>(null) }
            if (editing != null) {
                val project = checkNotNull(editing)
                MaterialTheme(colorScheme = darkColorScheme(
                    surface = Color(0xFF141913), primary = Color(0xFFD0FA59),
                    onPrimary = Color(0xFF182100)
                )) {
                    EnvironmentDialog(project, store) { editing = null }
                }
            }
            LaunchedEffect(Unit) { projects = withContext(Dispatchers.IO) { store.list() } }
            var repository by rememberSaveable { mutableStateOf("") }
            var scriptTarget by remember { mutableStateOf<String?>(null) }
            scriptTarget?.let { target ->
                var script by remember(target) { mutableStateOf("") }
                var error by remember(target) { mutableStateOf<String?>(null) }
                LaunchedEffect(target) {
                    script = withContext(Dispatchers.IO) { store.startScript(target) }
                }
                AlertDialog(
                    onDismissRequest = { scriptTarget = null },
                    title = { Text("Skrip startup npm") },
                    text = {
                        Column {
                            OutlinedTextField(script, { script = it }, singleLine = true)
                            error?.let { Text(it) }
                        }
                    },
                    confirmButton = {
                        TextButton(enabled = script.isNotBlank(), onClick = {
                            scope.launch {
                                try {
                                    withContext(Dispatchers.IO) { store.saveStartScript(target, script) }
                                    scriptTarget = null
                                } catch (failure: CancellationException) {
                                    throw failure
                                } catch (failure: Exception) {
                                    error = failure.message ?: "Gagal menyimpan skrip."
                                }
                            }
                        }) { Text("Simpan") }
                    }
                )
            }
            val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                if (uri != null && !busy) {
                    val projectName = name.trim()
                    busy = true
                    scope.launch {
                        try {
                            projects = withContext(Dispatchers.IO) {
                                val input = contentResolver.openInputStream(uri) ?: error("ZIP tidak bisa dibuka.")
                                input.use { store.importZip(it, projectName) }
                                store.list()
                            }
                            status = "Proyek diimpor ke penyimpanan lokal."
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            status = error.localizedMessage ?: "Impor gagal."
                        } finally {
                            busy = false
                        }
                    }
                }
            }
            MaterialTheme(colorScheme = darkColorScheme(
                background = Color(0xFF0C0E0D), surface = Color(0xFF141913),
                primary = Color(0xFFD0FA59), onPrimary = Color(0xFF182100),
                onSurface = Color(0xFFF0F3EE), onSurfaceVariant = Color(0xFF929A8F)
            )) {
                browsing?.let { project -> ProjectFilesDialog(project, store) { browsing = null } }
                Surface(Modifier.fillMaxSize()) {
                    Column(
                        Modifier.systemBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Text("kynhost.", style = MaterialTheme.typography.headlineLarge)
                        Text("HOST LOKAL", color = MaterialTheme.colorScheme.primary)
                        Text(if (provisionStatus == null) "Memeriksa runtime…" else if (runtime.available()) runtimeStatus else provisionStatus.orEmpty().ifEmpty { "Runtime Node.js belum tersedia untuk ABI ini." })
                        val bot = selected
                        if (bot != null) {
                            Text(bot, style = MaterialTheme.typography.titleLarge)
                            running?.takeIf { it.first == bot }?.let { (_, since) ->
                                var elapsed by remember(since) { mutableLongStateOf(0L) }
                                LaunchedEffect(since) {
                                    while (true) {
                                        elapsed = (android.os.SystemClock.elapsedRealtime() - since) / 1000L
                                        kotlinx.coroutines.delay(1000)
                                    }
                                }
                                val pid = processId
                                if (pid != null) {
                                    var sample by remember(pid) { mutableStateOf<ProcessTelemetry?>(null) }
                                    LaunchedEffect(pid) {
                                        val sampler = ProcessSampler()
                                        while (true) {
                                            sample = withContext(Dispatchers.IO) { sampler.sample(pid) }
                                            kotlinx.coroutines.delay(2000)
                                        }
                                    }
                                    val cpu = sample?.cpuPercent?.let { "$it%" } ?: "—"
                                    val ram = sample?.rssKiB?.let { "$it KiB" } ?: "—"
                                    Text("PID $pid · CPU $cpu · RSS $ram")
                                }
                                Text("Uptime proses · ${elapsed}s")
                            }
                            val recoveryPrefs = getSharedPreferences("recovery", MODE_PRIVATE)
                            var recovery by remember(bot) { mutableStateOf(recoveryPrefs.getBoolean(bot, false)) }
                            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                Text("Pulihkan setelah crash", Modifier.weight(1f))
                                Switch(checked = recovery, onCheckedChange = {
                                    recovery = it
                                    recoveryPrefs.edit().putBoolean(bot, it).apply()
                                })
                            }
                            TextButton(onClick = { scriptTarget = bot }) { Text("Skrip startup") }
                            val awake = running?.first == bot
                            val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
                            OutlinedButton(
                                enabled = runtime.available(),
                                onClick = {
                                    haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                                    if (awake) dispatch(bot, "sleep") else pending = "wake"
                                },
                                modifier = Modifier.size(144.dp),
                                shape = androidx.compose.foundation.shape.CircleShape
                            ) {
                                Text(if (awake) "Sleep" else "Wake Up")
                            }
                            Row {
                                TextButton(enabled = runtime.available(), onClick = { pending = "restart" }) { Text("Restart") }
                                TextButton(enabled = runtime.available(), onClick = { pending = "install" }) { Text("Instal dependensi") }
                            }
                            TextButton(enabled = runtime.available(), onClick = { consoleOpen = true }) {
                                Text("Console")
                            }
                            if (consoleOpen) {
                                val output by BotService.console.collectAsState()
                                AlertDialog(
                                    onDismissRequest = { consoleOpen = false },
                                    title = { Text("Output proses terakhir") },
                                    text = {
                                        Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
                                            Text(output.ifEmpty { "Belum ada output." },
                                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                                        }
                                    },
                                    confirmButton = { TextButton(onClick = { consoleOpen = false }) { Text("Tutup") } }
                                )
                            }
                            TextButton(enabled = running?.first == bot,
                                onClick = { linking = bot }) { Text("Tautkan WhatsApp") }
                            pending?.let { command ->
                                AlertDialog(
                                    onDismissRequest = { pending = null },
                                    title = { Text("Jalankan kode proyek?") },
                                    text = { Text("Kode dan skrip instalasi berjalan dengan akses aplikasi. Lanjutkan hanya jika sumber proyek tepercaya.") },
                                    confirmButton = { TextButton(onClick = { pending = null; dispatch(bot, command) }) { Text("Jalankan") } },
                                    dismissButton = { TextButton(onClick = { pending = null }) { Text("Batal") } }
                                )
                            }
                        }
                        Text(Build.SUPPORTED_ABIS.joinToString() + " · Android " + Build.VERSION.RELEASE)
                        HorizontalDivider()
                        Text("Impor proyek bot", style = MaterialTheme.typography.titleLarge)
                        Text("ZIP disimpan secara lokal. Kode bot tidak dijalankan saat impor.")
                        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(),
                            label = { Text("Nama proyek") }, singleLine = true, enabled = !busy)
                        Button(onClick = { picker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) },
                            enabled = name.isNotBlank() && !busy) { Text("Pilih ZIP") }
                        OutlinedTextField(repository, { repository = it }, Modifier.fillMaxWidth(),
                            label = { Text("URL repositori publik GitHub") }, singleLine = true, enabled = !busy)
                        OutlinedButton(enabled = name.isNotBlank() && repository.isNotBlank() && !busy, onClick = {
                            val url = repository
                            val projectName = name.trim()
                            busy = true
                            scope.launch {
                                try {
                                    projects = withContext(Dispatchers.IO) {
                                        store.importGitHub(url, projectName)
                                        store.list()
                                    }
                                    status = "Repositori diimpor ke penyimpanan lokal."
                                } catch (failure: CancellationException) {
                                    throw failure
                                } catch (failure: Exception) {
                                    status = failure.message ?: "Impor GitHub gagal."
                                } finally {
                                    busy = false
                                }
                            }
                        }) { Text("Impor dari GitHub") }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                        if (status.isNotBlank()) Text(status)
                        HorizontalDivider()
                        Text("Proyek lokal", style = MaterialTheme.typography.titleLarge)
                        if (projects.isEmpty()) Text("Belum ada proyek.")
                        for (project in projects) ListItem(
                            headlineContent = { Text(project) },
                            supportingContent = { Text("Diimpor · Runtime belum tersedia") },
                            trailingContent = {
                                Row {
                                    TextButton(onClick = { selected = project }) { Text("Pilih") }
                                    TextButton(onClick = { browsing = project }) { Text("File") }
                                    TextButton(onClick = { editing = project }) { Text("ENV") }
                                }
                            }
                        )
                    }
                }
            }
        }
    }
    private fun dispatch(project: String, action: String) {
        startForegroundService(android.content.Intent(this, BotService::class.java)
            .setAction(action).putExtra("project", project))
    }
}
