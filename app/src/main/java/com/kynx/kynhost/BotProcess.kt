package com.kynx.kynhost

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.util.concurrent.TimeUnit

/** Serialized ownership of one launched process group. */
internal class BotProcess {
    data class Child(val process: Process, val pid: Int)

    private var running: Child? = null

    @Synchronized
    fun start(launch: () -> Child): Child {
        check(running == null) { "Hentikan proses sebelumnya terlebih dahulu." }
        return launch().also { running = it }
    }

    @Synchronized
    fun stop(expected: Child?) {
        val child = expected?.takeIf { it === running } ?: return
        val (process, pid) = child
        signal(pid, OsConstants.SIGTERM)
        if (!process.waitFor(2, TimeUnit.SECONDS)) process.destroyForcibly()
        signal(pid, OsConstants.SIGKILL)
        check(process.waitFor(2, TimeUnit.SECONDS)) { "Proses belum berhenti." }
        val deadline = android.os.SystemClock.elapsedRealtime() + 2000
        while (signal(pid, 0)) {
            check(android.os.SystemClock.elapsedRealtime() < deadline) { "Grup proses belum berhenti." }
            Thread.sleep(25)
        }
        running = null
    }

    @Synchronized
    fun <T> whileIdle(operation: () -> T): T {
        check(running == null) { "Hentikan proses bot sebelum mengelola sesi." }
        return operation()
    }

    private fun signal(pid: Int, signal: Int): Boolean = try {
        Os.kill(-pid, signal)
        true
    } catch (error: ErrnoException) {
        if (error.errno == OsConstants.ESRCH) false else throw error
    }

    companion object { val shared = BotProcess() }
}
