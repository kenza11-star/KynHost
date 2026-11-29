package com.kynx.kynhost

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.util.concurrent.TimeUnit

/** Serialized ownership of one launched process group. */
internal class BotProcess {
    private var process: Process? = null
    private var group: Int? = null

    @Synchronized
    fun start(launch: () -> Process): Process {
        check(android.os.Build.VERSION.SDK_INT >= 33) { "Supervisor memerlukan Android 13+." }
        check(process == null) { "Hentikan proses sebelumnya terlebih dahulu." }
        val child = launch()
        process = child
        group = Math.toIntExact(child.pid())
        return child
    }

    @Synchronized
    fun stop() {
        val child = process ?: return
        val pid = checkNotNull(group)
        signal(pid, OsConstants.SIGTERM)
        child.destroy()
        if (!child.waitFor(2, TimeUnit.SECONDS)) child.destroyForcibly()
        signal(pid, OsConstants.SIGKILL)
        check(child.waitFor(2, TimeUnit.SECONDS)) { "Proses belum berhenti." }
        val deadline = android.os.SystemClock.elapsedRealtime() + 2000
        while (signal(pid, 0)) {
            check(android.os.SystemClock.elapsedRealtime() < deadline) { "Grup proses belum berhenti." }
            Thread.sleep(25)
        }
        process = null
        group = null
    }

    private fun signal(pid: Int, signal: Int): Boolean = try {
        Os.kill(-pid, signal)
        true
    } catch (error: ErrnoException) {
        if (error.errno == OsConstants.ESRCH) false else throw error
    }
}
