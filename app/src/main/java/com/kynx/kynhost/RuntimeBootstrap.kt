package com.kynx.kynhost

import android.content.Context
import android.os.Build
import android.system.Os
import java.io.File
import java.util.zip.ZipInputStream

internal object RuntimeBootstrap {
    @Synchronized
    fun provision(context: Context): Boolean {
        val root = File(context.filesDir, "usr")
        val files = context.assets.list("runtime").orEmpty()
        val abi = Build.SUPPORTED_ABIS.firstOrNull { "$it.zip" in files } ?: return false
        if (File(root, ".kynhost-abi").takeIf { it.isFile }?.readText() == abi) return true
        check(!root.exists()) { "Prefix runtime lama memerlukan migrasi." }
        val stage = File(context.filesDir, ".usr-stage")
        stage.deleteRecursively()
        check(stage.mkdir())
        try {
            val links = mutableListOf<Pair<String, String>>()
            ZipInputStream(context.assets.open("runtime/$abi.zip")).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.name == "KYNHOST-LINKS") {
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
                            if (entry.name.startsWith("bin/") || entry.name.startsWith("libexec/")) {
                                target.setExecutable(true, true)
                            }
                        }
                    }
                    zip.closeEntry()
                }
            }
            val native = File(context.applicationInfo.nativeLibraryDir)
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
            File(stage, ".kynhost-abi").writeText(abi)
            check(stage.renameTo(root))
            return true
        } finally {
            stage.deleteRecursively()
        }
    }

    private fun path(base: File, name: String): File {
        require(!name.startsWith('/') && name.split('/').none { it == ".." })
        return File(base, name)
    }
}
