package com.kynx.kynhost

import android.os.SystemClock
import java.io.File

internal data class ProcessTelemetry(val cpuPercent: Int?, val rssKiB: Long?)

internal class ProcessSampler {
    private data class Counters(val started: Long, val ticks: Long, val rssKiB: Long?)
    private var previous = emptyMap<Long, Counters>()
    private var previousTime = 0L
    private val tickRate = runCatching {
        android.system.Os.sysconf(android.system.OsConstants._SC_CLK_TCK)
    }.getOrDefault(-1L)
    private val pageSize = runCatching {
        android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE)
    }.getOrDefault(-1L)

    fun sample(pid: Long): ProcessTelemetry {
        val proc = File("/proc")
        val processes = (proc.list().orEmpty().mapNotNull { it.toLongOrNull() } + pid).toSet()
        val group = processes.mapNotNull { member ->
            runCatching {
                val fields = File(proc, "$member/stat").readText()
                    .substringAfterLast(") ").trim().split(Regex("\\s+"))
                if (fields[2].toLong() != pid) return@runCatching null
                val rss = fields[21].toLong().takeIf { it >= 0 && pageSize > 0 }?.let { it * pageSize / 1024 }
                member to Counters(fields[19].toLong(), fields[11].toLong() + fields[12].toLong(), rss)
            }.getOrNull()
        }.toMap()
        val now = SystemClock.elapsedRealtime()
        val elapsed = now - previousTime
        val comparable = group.mapNotNull { (member, counter) ->
            previous[member]?.takeIf { it.started == counter.started && it.ticks <= counter.ticks }
                ?.let { counter.ticks - it.ticks }
        }
        val cpu = if (comparable.isNotEmpty() && elapsed > 0 && tickRate > 0) {
            (comparable.sum() * 100000.0 / tickRate / elapsed).toInt()
        } else null
        previous = group
        previousTime = now
        val rss = group.values.mapNotNull { it.rssKiB }.takeIf { it.isNotEmpty() }?.sum()
        return ProcessTelemetry(cpu, rss)
    }
}
