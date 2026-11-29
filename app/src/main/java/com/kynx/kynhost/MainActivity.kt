package com.kynx.kynhost

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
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
        val desired = DesiredState(this)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                background = Color(0xFF0C0E0D), surface = Color(0xFF141913),
                surfaceVariant = Color(0xFF20261D), surfaceContainer = Color(0xFF141913),
                primary = Color(0xFFD0FA59), onPrimary = Color(0xFF182100),
                onSurface = Color(0xFFF0F3EE), onSurfaceVariant = Color(0xFFACB5A7)
            )) {
                var consoleOpen by remember { mutableStateOf(false) }
                val processId by BotService.pid.collectAsState()
                val active by BotService.activeProject.collectAsState()
                val savedDesired by BotService.desiredProject.collectAsState()
                val scope = rememberCoroutineScope()
                var terminal by remember { mutableStateOf<TerminalCommand?>(null) }
                var sessionAction by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
                terminal?.let { TerminalDialog(it) { terminal = null } }
                sessionAction?.let { (project, restore) ->
                    SessionDialog(this@MainActivity, project, store, restore) { sessionAction = null }
                }
                var notificationAllowed by remember {
                    mutableStateOf(Build.VERSION.SDK_INT < 33 ||
                        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
                }
                val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
                    notificationAllowed = it
                }
                val running by BotService.running.collectAsState()
                val runtimeStatus by BotService.status.collectAsState()
                var provisionStatus by remember { mutableStateOf<String?>(null) }
                LaunchedEffect(Unit) {
                    if (desired.awake != null && BotService.activeProject.value == null) {
                        runCatching {
                            startForegroundService(Intent(this@MainActivity, BotService::class.java).setAction("recover"))
                        }
                    }
                    provisionStatus = try {
                        if (withContext(Dispatchers.IO) { RuntimeBootstrap.provision(this@MainActivity) }) ""
                        else "Runtime belum tersedia untuk ABI perangkat ini."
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
                var name by rememberSaveable { mutableStateOf("") }
                var status by rememberSaveable { mutableStateOf("") }
                var busy by remember { mutableStateOf(false) }
                var projects by remember { mutableStateOf(emptyList<String>()) }
                var editing by remember { mutableStateOf<String?>(null) }
                var browsing by remember { mutableStateOf<String?>(null) }
                editing?.let { EnvironmentDialog(it, store) { editing = null } }
                LaunchedEffect(Unit) {
                    projects = withContext(Dispatchers.IO) { store.list() }
                    if (selected == null) selected = desired.awake?.takeIf { it in projects } ?: projects.firstOrNull()
                }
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
                browsing?.let { project -> ProjectFilesDialog(project, store) { browsing = null } }
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Column(
                        Modifier.systemBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Text("KynHost", style = MaterialTheme.typography.headlineLarge)
                        val runtimeReady = provisionStatus == ""
                        val bot = selected ?: projects.firstOrNull()
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text(provisionStatus?.ifEmpty { runtimeStatus } ?: "Memeriksa runtime…",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                                            Text("PID $pid · Grup CPU $cpu · RSS $ram")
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
                                    val wantsAwake = (savedDesired ?: desired.awake) == bot
                                    val canControl = runtimeReady && (active == null || active == bot)
                                    val powerColor by animateColorAsState(
                                        if (awake) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                                        label = "Power"
                                    )
                                    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
                                    OutlinedButton(
                                        enabled = (wantsAwake || active == bot || canControl) && (active == null || active == bot),
                                        onClick = {
                                            haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                                            if (wantsAwake || active == bot) dispatch(bot, "sleep") else pending = "wake"
                                        },
                                        modifier = Modifier.align(Alignment.CenterHorizontally).size(144.dp),
                                        shape = androidx.compose.foundation.shape.CircleShape,
                                        colors = ButtonDefaults.outlinedButtonColors(containerColor = powerColor,
                                            contentColor = if (awake) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                                    ) {
                                        Text(if (wantsAwake || active == bot) "Sleep" else "Wake Up",
                                            style = MaterialTheme.typography.titleMedium)
                                    }
                                    Row {
                                        TextButton(enabled = canControl, onClick = { pending = "restart" }) { Text("Restart") }
                                        TextButton(enabled = canControl && active == null && desired.awake == null,
                                            onClick = { pending = "install" }) { Text("Instal dependensi") }
                                    }
                                    Row {
                                        TextButton(enabled = runtimeReady, onClick = {
                                            scope.launch {
                                                try {
                                                    terminal = withContext(Dispatchers.IO) {
                                                        val cwd = store.botRoot(bot)
                                                        val home = File(filesDir, "bot-home/$bot")
                                                        val variables = store.variables(bot)
                                                        val auth = store.authDirectory(cwd, home, variables)
                                                        val env = System.getenv() + runtime.environment(home, variables, auth)
                                                        TerminalCommand(runtime.shell, cwd, env.map { "${it.key}=${it.value}" }.toTypedArray())
                                                    }
                                                } catch (error: CancellationException) {
                                                    throw error
                                                } catch (error: Exception) {
                                                    status = error.message ?: "Terminal tidak dapat dibuka."
                                                }
                                            }
                                        }) { Text("Terminal") }
                                        TextButton(onClick = { consoleOpen = true }) { Text("Log proses") }
                                    }
                                    Row {
                                        TextButton(enabled = active == null, onClick = { sessionAction = bot to false }) {
                                            Text("Cadangkan sesi")
                                        }
                                        TextButton(enabled = active == null, onClick = { sessionAction = bot to true }) {
                                            Text("Pulihkan sesi")
                                        }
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
                            }
                        }
                        if (Build.VERSION.SDK_INT >= 33 && !notificationAllowed) {
                            TextButton(onClick = { notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) }) {
                                Text("Aktifkan notifikasi Wake / Sleep")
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
                            supportingContent = {
                                Text(when (project) {
                                    running?.first -> "Berjalan"
                                    active -> "Sedang diproses"
                                    bot -> "Dipilih"
                                    else -> "Tersimpan lokal"
                                })
                            },
                            trailingContent = {
                                Row {
                                    TextButton(enabled = bot != project, onClick = { selected = project }) { Text("Pilih") }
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
