package com.kynx.kynhost

import android.content.Context
import android.os.Build
import android.os.Process
import android.system.Os
import java.io.File
import java.util.zip.ZipInputStream

internal object RuntimeBootstrap {
    private var verified = false
    @Synchronized
    fun provision(context: Context): Boolean {
        if (verified) return true
        val root = File(context.filesDir, "usr")
        val files = context.assets.list("runtime").orEmpty()
        val abi = Build.SUPPORTED_ABIS.firstOrNull {
            (it in Build.SUPPORTED_64_BIT_ABIS) == Process.is64Bit() && "$it.zip" in files
        } ?: return false
        val native = File(context.applicationInfo.nativeLibraryDir)
        val identity = "$abi:${context.applicationInfo.sourceDir}:${File(context.applicationInfo.sourceDir).lastModified()}"
        val rollback = File(context.filesDir, ".usr-previous")
        if (rollback.exists() && !File(root, ".kynhost-runtime").isFile) {
            root.deletePrivateTree()
            check(rollback.renameTo(root))
        }
        val adapter = android.util.AtomicFile(File(context.filesDir, "kynhost-link.mjs"))
        val stream = adapter.startWrite()
        try {
            context.assets.open("baileys/kynhost-link.mjs").use { it.copyTo(stream) }
            adapter.finishWrite(stream)
        } catch (error: Exception) {
            adapter.failWrite(stream)
            throw error
        }
        val runtime = BotRuntime(native, root)
        if (File(root, ".kynhost-runtime").takeIf { it.isFile }?.readText() == identity) {
            runtime.smokeTest()
            rollback.deletePrivateTree()
            verified = true
            return true
        }
        val stage = File(context.filesDir, ".usr-stage")
        stage.deletePrivateTree()
        check(stage.mkdir())
        try {
            val executables = mutableListOf<String>()
            val links = mutableListOf<Pair<String, String>>()
            ZipInputStream(context.assets.open("runtime/$abi.zip")).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.name == "KYNHOST-EXECUTABLES") {
                        executables.addAll(zip.readBytes().decodeToString().lineSequence().filter { it.isNotEmpty() })
                    } else if (entry.name == "KYNHOST-LINKS") {
                        zip.readBytes().decodeToString().lineSequence().filter { it.isNotEmpty() }.forEach {
                            val pair = it.split('←', limit = 2)
                            require(pair.size == 2)
                            links.add(pair[0] to pair[1])
                        }
                    } else {
                        val target = path(stage, entry.name)
                        if (entry.isDirectory) target.mkdirs()
                        else {
                            target.parentFile?.mkdirs()
                            target.outputStream().use { zip.copyTo(it) }
                        }
                    }
                    zip.closeEntry()
                }
            }
            for (name in executables) check(path(stage, name).setExecutable(true, true))
            val destinations = links.map { (raw, name) ->
                val target = path(stage, name)
                val source = if (raw.startsWith("@native/")) {
                    path(native, raw.removePrefix("@native/")).apply { check(isFile) }.path
                } else {
                    require(!raw.startsWith("/") || raw.startsWith("/data/data/com.kynx.kynhost/files/usr/") || raw.startsWith("/system/"))
                    if (!raw.startsWith("/")) {
                        require(File(target.parentFile, raw).canonicalPath.startsWith(stage.path + "/"))
                    }
                    raw
                }
                source to target
            }
            for ((source, target) in destinations) {
                target.parentFile?.mkdirs()
                Os.symlink(source, target.path)
            }
            File(stage, "tmp").mkdir()
            rollback.deletePrivateTree()
            if (root.exists()) check(root.renameTo(rollback))
            try {
                check(stage.renameTo(root))
                runtime.smokeTest()
                File(root, ".kynhost-runtime").writeText(identity)
                verified = true
            } catch (error: Exception) {
                root.deletePrivateTree()
                if (rollback.exists()) check(rollback.renameTo(root))
                throw error
            }
            rollback.deletePrivateTree()
            return true
        } finally {
            stage.deletePrivateTree()
        }
    }

    private fun path(base: File, name: String): File {
        require(!name.startsWith('/') && name.split('/').none { it == ".." })
        return File(base, name)
    }
}
