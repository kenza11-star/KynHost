package com.kynx.kynhost

import android.os.SystemClock
import java.io.File

internal data class ProcessTelemetry(val cpuPercent: Int?, val rssKiB: Long?)

internal class ProcessSampler {
    private var previous: Pair<Long, Long>? = null
    private val tickRate = runCatching {
        android.system.Os.sysconf(android.system.OsConstants._SC_CLK_TCK)
    }.getOrDefault(-1L)

    fun sample(pid: Long): ProcessTelemetry {
        val root = File("/proc/$pid")
        val cpu = runCatching {
            val stat = File(root, "stat").readText()
            val fields = stat.substringAfterLast(") ").trim().split(Regex("\\s+"))
            val ticks = fields[11].toLong() + fields[12].toLong()
            val now = SystemClock.elapsedRealtime()
            val prior = previous
            previous = ticks to now
            if (prior != null && now > prior.second && ticks >= prior.first && tickRate > 0) {
                ((ticks - prior.first) * 100000.0 / tickRate / (now - prior.second)).toInt()
            } else null
        }.getOrNull()
        val rss = runCatching {
            File(root, "status").useLines { lines ->
                lines.firstOrNull { it.startsWith("VmRSS:") }
                    ?.substringAfter(':')?.trim()?.substringBefore(' ')?.toLongOrNull()
            }
        }.getOrNull()
        return ProcessTelemetry(cpu, rss)
    }
}
