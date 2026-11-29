package com.kynx.kynhost

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BotRuntimeTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun launcherReportsSamePidAsExecChild() {
        val setsid = File("/usr/bin/setsid")
        val bash = File("/bin/bash")
        assumeTrue(setsid.canExecute() && bash.canExecute())
        val prefix = temporary.newFolder("prefix")
        val bin = File(prefix, "bin").apply { mkdir() }
        val native = temporary.newFolder("native")
        File(prefix, "tmp").mkdir()
        Files.createSymbolicLink(File(native, "libsetsid_exec.so").toPath(), setsid.toPath())
        Files.createSymbolicLink(File(bin, "bash").toPath(), bash.toPath())
        Files.createSymbolicLink(File(bin, "git").toPath(), bash.toPath())
        File(bin, "node").apply {
            writeText("#!/bin/bash\nprintf '%s\\n' \"\$\$\"\n")
            setExecutable(true)
        }
        val npm = File(prefix, "lib/node_modules/npm/bin/npm-cli.js")
        requireNotNull(npm.parentFile).mkdirs()
        npm.createNewFile()
        File(prefix, "lib/libtermux-exec-ld-preload.so").createNewFile()
        val home = temporary.newFolder("home")
        val child = BotRuntime(native, prefix)
            .start(temporary.newFolder("project"), home, File(home, "session"), emptyMap(), false, "start")
        try {
            assertTrue(child.process.waitFor(5, TimeUnit.SECONDS))
            assertEquals(0, child.process.exitValue())
            val reported = child.process.inputStream.bufferedReader().useLines { lines ->
                lines.mapNotNull { it.toIntOrNull() }.single()
            }
            assertEquals(child.pid, reported)
        } finally {
            child.process.destroyForcibly()
        }
    }
}
