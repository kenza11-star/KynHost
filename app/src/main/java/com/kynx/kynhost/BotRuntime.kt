package com.kynx.kynhost

import java.io.File
import java.util.concurrent.TimeUnit

internal class BotRuntime(private val binaries: File, private val prefix: File) {
    private val node = File(prefix, "bin/node")
    private val npm = File(prefix, "lib/node_modules/npm/bin/npm-cli.js")
    private val git = File(prefix, "bin/git")
    val shell = File(prefix, "bin/bash")
    private val setsid = File(binaries, "libsetsid_exec.so")
    private val preload = File(prefix, "lib/libtermux-exec-ld-preload.so")

    fun available(): Boolean = listOf(node, git, setsid, shell).all { it.isFile && it.canExecute() }
        && npm.isFile && preload.isFile

    fun environment(home: File, variables: Map<String, String>, auth: File = File(home, "session")): Map<String, String> {
        check(home.mkdirs() || home.isDirectory)
        return variables + mapOf(
            "HOME" to home.path,
            "KYNHOST_AUTH_DIR" to auth.path,
            "KYNHOST_BAILEYS_ADAPTER" to File(prefix.parentFile, "kynhost-link.mjs").path,
            "KYNHOST_LINK_DIR" to File(home, "link").path,
            "SHELL" to shell.path,
            "TERM" to "xterm-256color",
            "PREFIX" to prefix.path,
            "LD_LIBRARY_PATH" to File(prefix, "lib").path,
            "LD_PRELOAD" to preload.path,
            "PATH" to File(prefix, "bin").path + ":/system/bin",
            "TMPDIR" to File(prefix, "tmp").path,
            "npm_config_script_shell" to shell.path,
            "GIT_EXEC_PATH" to File(prefix, "libexec/git-core").path
        )
    }

    fun smokeTest() {
        check(available()) { "Runtime Android tidak lengkap." }
        val directory = File(prefix, "tmp")
        val log = File.createTempFile("runtime-check-", ".log", directory)
        try {
            val child = ProcessBuilder(setsid.path, shell.path, "--noprofile", "--norc", "-ec",
                "node --version; npm --version; git --version")
                .directory(directory)
                .redirectErrorStream(true)
                .redirectOutput(log)
                .apply { environment().putAll(environment(directory, emptyMap())) }
                .start()
            if (!child.waitFor(15, TimeUnit.SECONDS)) {
                child.destroyForcibly()
                error("Pemeriksaan Node.js/npm/Git melampaui batas waktu.")
            }
            check(child.exitValue() == 0) {
                "Node.js/npm/Git tidak dapat dijalankan: " + log.inputStream().use {
                    val buffer = ByteArray(1024)
                    val size = it.read(buffer)
                    if (size > 0) String(buffer, 0, size).trim() else "exit ${child.exitValue()}"
                }
            }
        } finally {
            log.delete()
        }
    }

    fun start(project: File, home: File, auth: File, variables: Map<String, String>, install: Boolean, script: String): BotProcess.Child {
        check(available()) { "Runtime Android belum dipasang." }
        check(project.isDirectory)
        val args = if (install) {
            listOf(if (File(project, "package-lock.json").isFile) "ci" else "install")
        } else if (script == "start") listOf("start") else listOf("run", script)
        val pidFile = File.createTempFile("bot-pid-", ".txt", File(prefix, "tmp"))
        try {
            val launcher = """
                printf '%s\n' "${'$'}${'$'}" > "${'$'}1" || exit 125
                shift
                exec "${'$'}@"
            """.trimIndent()
            val process = ProcessBuilder(
                listOf(setsid.path, shell.path, "--noprofile", "--norc", "-p", "-c", launcher,
                    "kynhost", pidFile.path, node.path, npm.path) + args
            ).directory(project).redirectErrorStream(true)
                .apply { environment().putAll(environment(home, variables, auth)) }
                .start()
            try {
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                while (true) {
                    val finished = !process.isAlive
                    val result = pidFile.readText()
                    if (result.endsWith('\n')) {
                        val pid = result.trim().toIntOrNull()
                        check(pid != null && pid > 1) { "PID proses tidak valid." }
                        return BotProcess.Child(process, pid)
                    }
                    check(!finished && System.nanoTime() < deadline) { "Launcher gagal membuat grup proses." }
                    Thread.sleep(20)
                }
            } catch (error: Exception) {
                process.destroyForcibly()
                throw error
            }
        } finally {
            pidFile.delete()
        }
    }
}
