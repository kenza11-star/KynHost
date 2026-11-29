package com.kynx.kynhost

import java.io.File

/** Launches a provisioned Android-native runtime from the APK's executable library directory. */
internal class BotRuntime(private val binaries: File, private val prefix: File) {
    private val node = File(binaries, "libnode_exec.so")
    private val npm = File(prefix, "lib/node_modules/npm/bin/npm-cli.js")
    private val git = File(binaries, "libgit_exec.so")
    private val setsid = File(binaries, "libsetsid_exec.so")

    fun available(): Boolean = listOf(node, git, setsid).all { it.isFile && it.canExecute() }
        && npm.isFile && File(prefix, "bin").isDirectory

    fun start(project: File, home: File, variables: Map<String, String>, install: Boolean, script: String): Process {
        check(available()) { "Runtime Android belum dipasang." }
        check(project.isDirectory && (home.mkdirs() || home.isDirectory))
        val args = if (install) {
            listOf(if (File(project, "package-lock.json").isFile) "ci" else "install")
        } else if (script == "start") listOf("start") else listOf("run", script)
        return ProcessBuilder(listOf(setsid.path, node.path, npm.path) + args)
            .directory(project)
            .redirectErrorStream(true)
            .apply {
                environment().apply {
                    putAll(variables)
                    put("HOME", home.path)
                    put("KYNHOST_LINK_DIR", File(home, "link").path)
                    put("PREFIX", prefix.path)
                    put("LD_LIBRARY_PATH", File(prefix, "lib").path)
                    put("PATH", File(prefix, "bin").path + ":/system/bin")
                    put("TMPDIR", home.path)
                    put("npm_config_script_shell", File(prefix, "bin/bash").path)
                    put("GIT_EXEC_PATH", File(prefix, "libexec/git-core").path)
                }
            }.start()
    }
}
