package com.kynx.kynhost

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.IBinder
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class BotService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val controller = BotProcess()
    private var operation: Job? = null
    private var reader: Job? = null
    private var retry: Job? = null
    private var failures = 0
    private var active: String? = null
    private val store by lazy { ProjectStore(File(filesDir, "instances")) }
    private val runtime by lazy { BotRuntime(File(applicationInfo.nativeLibraryDir), File(filesDir, "usr")) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val project = intent?.getStringExtra("project")
        val action = intent?.action
        if (project == null || action !in setOf("wake", "sleep", "restart", "install")) {
            if (active == null) stopSelf(startId)
            return START_NOT_STICKY
        }
        if (active != null && active != project || operation?.isActive == true) return START_NOT_STICKY
        retry?.cancel()
        retry = null
        if (intent?.getBooleanExtra("automatic", false) != true) failures = 0
        val notifications = getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(NotificationChannel("runtime", "Runtime bot", NotificationManager.IMPORTANCE_LOW))
        startForeground(1, Notification.Builder(this, "runtime")
            .setContentTitle("KynHost · $project").setSmallIcon(android.R.drawable.ic_media_play)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Sleep",
                android.app.PendingIntent.getService(this, 1,
                    Intent(this, BotService::class.java).setAction("sleep").putExtra("project", project),
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE))
                .build())
            .build())
        operation = scope.launch {
            try {
                check(active == null || active == project) { "Bot lain masih berjalan." }
                if (action == "sleep" || action == "restart") stopBot()
                if (action != "sleep" && active == null) {
                    mutableStatus.value = if (action == "install") "Memasang dependensi…" else "Menjalankan $project…"
                    val child = withContext(Dispatchers.IO) {
                        val directory = store.botRoot(project)
                        val home = File(File(filesDir, "bot-home"), project)
                        val variables = store.readEnvironment(project).lineSequence()
                            .filter { it.isNotBlank() && !it.trimStart().startsWith("#") }
                            .associate { it.substringBefore('=') to it.substringAfter('=') }
                        controller.start { runtime.start(directory, home, variables, action == "install", store.startScript(project)) }
                    }
                    mutablePid.value = if (android.os.Build.VERSION.SDK_INT >= 33 && action != "install") child.pid() else null
                    mutableConsole.value = ""
                    active = project
                    mutableRunning.value = if (action == "install") null
                        else project to android.os.SystemClock.elapsedRealtime()
                    mutableStatus.value = if (action == "install") "Memasang dependensi…" else "Proses $project dimulai"
                    val launchedAt = android.os.SystemClock.elapsedRealtime()
                    reader = scope.launch {
                        try {
                            val exit = withContext(Dispatchers.IO) {
                                child.inputStream.reader().use { input ->
                                    val buffer = CharArray(2048)
                                    while (true) {
                                        val count = input.read(buffer)
                                        if (count < 0) break
                                        ensureActive()
                                        mutableConsole.value = (mutableConsole.value +
                                            String(buffer, 0, count)).takeLast(8192)
                                    }
                                }
                                child.waitFor()
                            }
                            stopBot()
                            mutableStatus.value = "Proses $project keluar ($exit)"
                            if (exit != 0 && action != "install" &&
                                getSharedPreferences("recovery", MODE_PRIVATE).getBoolean(project, false)) {
                                if (android.os.SystemClock.elapsedRealtime() - launchedAt >= 300000) failures = 0
                                if (failures < 3) {
                                    val wait = 2000L shl failures++
                                    mutableStatus.value = "Proses gagal ($exit). Percobaan ulang dalam ${wait / 1000} dtk."
                                    retry = scope.launch {
                                        delay(wait)
                                        retry = null
                                        onStartCommand(Intent(this@BotService, BotService::class.java)
                                            .setAction("wake").putExtra("project", project)
                                            .putExtra("automatic", true), 0, startId)
                                    }
                                }
                            }
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            mutableStatus.value = error.message ?: "Proses gagal."
                        } finally {
                            if (active == null && retry == null && operation?.isActive != true) stopSelf()
                        }
                    }
                } else if (action == "sleep") {
                    mutableStatus.value = "$project tidur"
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                mutableStatus.value = error.message ?: "Operasi bot gagal."
            } finally {
                if (active == null) stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun stopBot() {
        val monitoring = reader
        if (monitoring != currentCoroutineContext()[Job]) monitoring?.cancel()
        withContext(Dispatchers.IO) { controller.stop() }
        reader = null
        active = null
        mutablePid.value = null
        mutableRunning.value = null
    }

    override fun onDestroy() {
        scope.cancel()
        mutablePid.value = null
        mutableRunning.value = null
        Thread { runCatching { controller.stop() } }.start()
        super.onDestroy()
    }

    companion object {
        private val mutableStatus = MutableStateFlow("Runtime belum berjalan")
        private val mutablePid = MutableStateFlow<Long?>(null)
        internal val pid = mutablePid.asStateFlow()
        private val mutableRunning = MutableStateFlow<Pair<String, Long>?>(null)
        internal val running = mutableRunning.asStateFlow()
        private val mutableConsole = MutableStateFlow("")
        internal val console = mutableConsole.asStateFlow()
        internal val status = mutableStatus.asStateFlow()
    }
}
