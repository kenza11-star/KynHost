package com.kynx.kynhost

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.os.SystemClock
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class BotService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val commands = Mutex()
    private val controller = BotProcess.shared
    @Volatile private var child: BotProcess.Child? = null
    private var reader: Job? = null
    private var retry: Job? = null
    private var failures = 0
    private var lastStartId = 0
    private var queued = 0
    private val store by lazy { ProjectStore(File(filesDir, "instances")) }
    private val runtime by lazy { BotRuntime(File(applicationInfo.nativeLibraryDir), File(filesDir, "usr")) }
    private val desired by lazy { DesiredState(this) }
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: "recover"
        val project = if (action == "recover") desired.awake else intent?.getStringExtra("project")
        lastStartId = startId
        queued++
        notifications.createNotificationChannel(NotificationChannel("runtime", "Runtime bot", NotificationManager.IMPORTANCE_LOW))
        startForeground(RUNTIME_NOTIFICATION, notification(project, "Menyiapkan runtime…", running = true))
        notifications.cancel(ASLEEP_NOTIFICATION)
        scope.launch {
            commands.withLock {
                try {
                    if (project != null && action in setOf("wake", "sleep", "restart", "install", "recover")) {
                        handle(project, action)
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    mutableStatus.value = error.message ?: "Operasi bot gagal."
                } finally {
                    queued--
                    finishCommand()
                }
            }
        }
        return if (action == "install" || action == "sleep") START_NOT_STICKY else START_STICKY
    }

    private suspend fun handle(project: String, action: String) {
        mutableDesired.value = desired.awake
        val owned = mutableActive.value
        check(owned == null || owned == project) { "Bot lain masih berjalan." }
        if (action == "install") check(child == null && desired.awake == null) { "Tidurkan bot sebelum instalasi." }
        if (action == "recover" && (child != null || retry != null || desired.awake != project)) return
        if (action != "recover") {
            retry?.cancel()
            retry = null
            failures = 0
        }
        if (action == "sleep") {
            if (desired.awake == project) setDesired(null)
            stopBot()
            mutableStatus.value = "$project tidur"
            if (android.os.Build.VERSION.SDK_INT < 33 ||
                checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                notifications.notify(ASLEEP_NOTIFICATION, notification(project, mutableStatus.value, running = false))
            }
        } else {
            if (action == "restart") stopBot()
            if (child != null) return
            mutableActive.value = project
            if (action == "wake" || action == "restart") {
                withContext(Dispatchers.IO) { store.botRoot(project) }
                setDesired(project)
            }
            launchBot(project, action == "install")
        }
    }

    private suspend fun setDesired(project: String?) {
        withContext(Dispatchers.IO) { desired.setAwake(project) }
        mutableDesired.value = project
    }

    private suspend fun launchBot(project: String, install: Boolean) {
        mutableActive.value = project
        mutableStatus.value = if (install) "Memasang dependensi…" else "Menjalankan $project…"
        val process = withContext(Dispatchers.IO) {
            check(RuntimeBootstrap.provision(this@BotService)) { "Runtime belum tersedia untuk ABI ini." }
            val directory = store.botRoot(project)
            val home = File(filesDir, "bot-home/$project")
            val variables = store.variables(project)
            if (!install) File(home, "link/link.json").delete()
            val auth = store.authDirectory(directory, home, variables)
            val process = controller.start {
                if (!install) SessionBackup.recover(auth)
                runtime.start(directory, home, auth, variables, install, store.startScript(project))
            }
            child = process
            if (!isActive) controller.stop(process)
            process
        }
        val since = SystemClock.elapsedRealtime()
        mutablePid.value = if (install) null else process.pid.toLong()
        mutableConsole.value = ""
        mutableRunning.value = if (install) null else project to since
        mutableStatus.value = if (install) "Memasang dependensi…" else "Proses $project dimulai"
        startForeground(RUNTIME_NOTIFICATION, notification(project, mutableStatus.value, running = true))
        reader = scope.launch(Dispatchers.IO) {
            try {
                process.process.inputStream.reader().use { input ->
                    val buffer = CharArray(2048)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        ensureActive()
                        mutableConsole.value = (mutableConsole.value + String(buffer, 0, count)).takeLast(8192)
                    }
                }
            } catch (error: java.io.IOException) {
                ensureActive()
                android.util.Log.w("KynHost", "Bot output stream closed with an error", error)
            }
        }
        scope.launch {
            val exit = runInterruptible(Dispatchers.IO) { process.process.waitFor() }
            commands.withLock {
                if (child !== process) return@withLock
                try {
                    stopBot()
                    mutableStatus.value = "Proses $project keluar ($exit)"
                    if (!install && exit == 0 && desired.awake == project) setDesired(null)
                    if (!install && exit != 0 && desired.awake == project &&
                        getSharedPreferences("recovery", MODE_PRIVATE).getBoolean(project, false)) {
                        if (SystemClock.elapsedRealtime() - since >= 300000) failures = 0
                        scheduleRetry(project, exit)
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    mutableStatus.value = error.message ?: "Proses gagal dihentikan."
                } finally {
                    finishCommand()
                }
            }
        }
    }

    private fun scheduleRetry(project: String, exit: Int) {
        if (failures >= 3) return
        val wait = 2000L shl failures++
        mutableActive.value = project
        mutableStatus.value = "Proses gagal ($exit). Percobaan ulang dalam ${wait / 1000} dtk."
        retry = scope.launch {
            delay(wait)
            commands.withLock {
                retry = null
                try {
                    if (desired.awake == project &&
                        getSharedPreferences("recovery", MODE_PRIVATE).getBoolean(project, false)) {
                        launchBot(project, install = false)
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    mutableStatus.value = error.message ?: "Pemulihan bot gagal."
                    scheduleRetry(project, -1)
                } finally {
                    finishCommand()
                }
            }
        }
    }

    private suspend fun stopBot() {
        withContext(Dispatchers.IO) { controller.stop(child) }
        reader?.let { output ->
            withTimeoutOrNull(250) { output.join() }
            output.cancel()
        }
        reader = null
        child = null
        mutableActive.value = null
        mutablePid.value = null
        mutableRunning.value = null
    }

    private fun finishCommand() {
        if (child == null && retry == null) {
            mutableActive.value = null
            if (queued == 0) stopSelfResult(lastStartId)
        } else {
            startForeground(RUNTIME_NOTIFICATION,
                notification(mutableActive.value, mutableStatus.value, running = true))
        }
    }

    private fun notification(project: String?, message: String, running: Boolean): Notification {
        val immutable = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), immutable)
        return Notification.Builder(this, "runtime")
            .setContentTitle(project?.let { "KynHost · $it" } ?: "KynHost")
            .setContentText(message)
            .setSmallIcon(if (running) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause)
            .setContentIntent(open)
            .setOngoing(running)
            .apply {
                if (project != null) {
                    val action = Intent(this@BotService, BotService::class.java)
                        .setAction(if (running) "sleep" else "wake").putExtra("project", project)
                    val button = PendingIntent.getForegroundService(this@BotService, if (running) 1 else 2, action, immutable)
                    addAction(Notification.Action.Builder(null, if (running) "Sleep" else "Wake Up", button).build())
                }
            }.build()
    }

    override fun onDestroy() {
        scope.cancel()
        mutableActive.value = null
        mutablePid.value = null
        mutableRunning.value = null
        val previous = child
        if (previous != null) Thread { runCatching { controller.stop(previous) } }.start()
        super.onDestroy()
    }

    companion object {
        private const val RUNTIME_NOTIFICATION = 1
        private const val ASLEEP_NOTIFICATION = 2
        private val mutableStatus = MutableStateFlow("Runtime belum berjalan")
        internal val status = mutableStatus.asStateFlow()
        private val mutablePid = MutableStateFlow<Long?>(null)
        internal val pid = mutablePid.asStateFlow()
        private val mutableActive = MutableStateFlow<String?>(null)
        internal val activeProject = mutableActive.asStateFlow()
        private val mutableDesired = MutableStateFlow<String?>(null)
        internal val desiredProject = mutableDesired.asStateFlow()
        private val mutableRunning = MutableStateFlow<Pair<String, Long>?>(null)
        internal val running = mutableRunning.asStateFlow()
        private val mutableConsole = MutableStateFlow("")
        internal val console = mutableConsole.asStateFlow()
    }
}
