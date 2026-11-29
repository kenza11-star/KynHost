package com.kynx.kynhost

import java.io.File
import java.io.InputStream
import java.util.UUID
import org.apache.commons.compress.archivers.zip.ZipFile
import org.json.JSONObject

internal class ProjectStore(private val root: File) {
    fun list(): List<String> = root.listFiles().orEmpty()
        .filter { it.isDirectory && !it.name.startsWith(".") }
        .map { it.name }.sorted()

    @Synchronized
    fun readEnvironment(name: String): String {
        val file = environmentFile(name)
        return if (file.exists()) android.util.AtomicFile(file).readFully().decodeToString() else ""
    }

    @Synchronized
    fun saveEnvironment(name: String, text: String) {
        require(text.toByteArray().size <= 65536) { "ENV melebihi 64 KiB." }
        val keys = mutableSetOf<String>()
        text.lineSequence().forEach { line ->
            if (line.isBlank() || line.trimStart().startsWith("#")) return@forEach
            val key = line.substringBefore('=')
            require('=' in line && Regex("[a-zA-Z_][a-zA-Z0-9_]*").matches(key)
                && keys.add(key) && 0.toChar() !in line) { "Gunakan KEY=value dengan nama unik." }
        }
        val file = android.util.AtomicFile(environmentFile(name))
        val output = file.startWrite()
        try {
            output.write(text.toByteArray())
            file.finishWrite(output)
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
    }

    fun variables(name: String): Map<String, String> = readEnvironment(name).lineSequence()
        .filter { it.isNotBlank() && !it.trimStart().startsWith("#") }
        .associate { it.substringBefore('=') to it.substringAfter('=') }

    fun authDirectory(project: File, home: File, variables: Map<String, String>): File {
        val relative = variables["KYNHOST_AUTH_PATH"]
        if (relative.isNullOrBlank()) return File(home, "session").also {
            require(it.canonicalFile == it.absoluteFile) { "Folder sesi tidak valid." }
        }
        val inHome = relative.startsWith("~/")
        val path = relative.removePrefix("~/")
        val parts = path.split('/')
        require(parts.size <= 16 && parts.all { it.matches(Regex("[A-Za-z0-9_.-]{1,80}")) &&
            it !in setOf(".", "..", ".git", "node_modules") && !it.startsWith(".kynhost-session-") }) {
            "KYNHOST_AUTH_PATH harus menunjuk folder sesi di dalam proyek atau HOME."
        }
        val directory = File(if (inHome) home else project.canonicalFile, path)
        require(directory.canonicalFile == directory.absoluteFile && (!directory.exists() || directory.isDirectory)) {
            "Folder sesi tidak valid."
        }
        return directory
    }

    fun importGitHub(repository: String, name: String) {
        val match = Regex("https://github[.]com/([A-Za-z0-9-]+)/([A-Za-z0-9_.-]+)/?")
            .matchEntire(repository.trim()) ?: error("Gunakan URL repositori publik github.com.")
        val (owner, rawRepository) = match.destructured
        val slug = rawRepository.removeSuffix(".git")
        require(slug.isNotEmpty() && slug != "." && slug != "..") { "Nama repositori tidak valid." }
        val connection = java.net.URL("https://codeload.github.com/$owner/$slug/zip/HEAD")
            .openConnection() as javax.net.ssl.HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15000
            connection.readTimeout = 20000
            val response = connection.responseCode
            check(response == 200) { "Unduhan GitHub gagal (HTTP $response)." }
            connection.inputStream.use { importZip(it, name) }
        } finally {
            connection.disconnect()
        }
    }

    fun startScript(name: String): String {
        val saved = File(runtimeSettings(name), "start-script")
        return if (saved.isFile) android.util.AtomicFile(saved).readFully().decodeToString() else "start"
    }

    fun saveStartScript(name: String, script: String) {
        require(Regex("[A-Za-z0-9_:.-]{1,80}").matches(script) && !script.startsWith('-')) {
            "Nama skrip npm tidak valid."
        }
        val manifest = org.json.JSONObject(File(botRoot(name), "package.json").readText())
        require(manifest.optJSONObject("scripts")?.has(script) == true || script == "start") {
            "Skrip npm tidak ditemukan dalam package.json."
        }
        val file = android.util.AtomicFile(File(runtimeSettings(name), "start-script"))
        val stream = file.startWrite()
        try {
            stream.write(script.encodeToByteArray())
            file.finishWrite(stream)
        } catch (failure: Exception) {
            file.failWrite(stream)
            throw failure
        }
    }

    private fun runtimeSettings(name: String): File {
        require(name in list())
        return File(File(root, ".runtime-settings"), name).apply { mkdirs() }
    }

    fun botRoot(name: String): File {
        val base = projectPath(name, "")
        val queue = ArrayDeque<File>().apply { add(base) }
        while (queue.isNotEmpty()) {
            val matches = mutableListOf<File>()
            repeat(queue.size) {
                val directory = queue.removeFirst()
                if (File(directory, "package.json").isFile) matches.add(directory)
                directory.listFiles().orEmpty().filter { it.isDirectory && it.name != "node_modules" }
                    .forEach { queue.add(it) }
            }
            if (matches.isNotEmpty()) return matches.single()
        }
        error("package.json tidak ditemukan.")
    }

    fun browse(name: String, directory: String): List<Pair<String, Boolean>> =
        projectPath(name, directory).listFiles().orEmpty()
            .sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name })
            .map { it.name to it.isDirectory }

    fun readSource(name: String, path: String): String {
        val file = projectPath(name, path)
        require(file.isFile && file.length() <= 262144) { "Editor mendukung teks hingga 256 KiB." }
        val text = file.readBytes().decodeToString(throwOnInvalidSequence = true)
        require(text.none { it.code < 32 && it !in listOf(9.toChar(), 10.toChar(), 13.toChar()) }) {
            "File biner tidak bisa diedit."
        }
        return text
    }

    @Synchronized
    fun saveSource(name: String, path: String, text: String) {
        val bytes = text.encodeToByteArray()
        require(bytes.size <= 262144) { "Teks melampaui 256 KiB." }
        val target = projectPath(name, path)
        require(target.isFile) { "File tidak ditemukan." }
        val temporary = File.createTempFile(".edit-", ".tmp", target.parentFile)
        try {
            temporary.outputStream().use { output -> output.write(bytes); output.fd.sync() }
            check(temporary.renameTo(target)) { "Gagal menyimpan file." }
        } finally {
            temporary.delete()
        }
    }

    private fun projectPath(name: String, path: String): File {
        require(name in list()) { "Proyek tidak ditemukan." }
        val project = File(root, name).canonicalFile
        val resolved = File(project, path).canonicalFile
        require(resolved == project || resolved.path.startsWith(project.path + File.separator)) {
            "Path berada di luar proyek."
        }
        return resolved
    }

    private fun environmentFile(name: String): File {
        require(name in list()) { "Proyek tidak ditemukan." }
        val metadata = File(root, ".env").apply { mkdirs() }
        return File(metadata, name)
    }

    @Synchronized
    fun importZip(input: InputStream, name: String) {
        require(Regex("[a-zA-Z0-9_-]{1,64}").matches(name)) { "Nama proyek tidak valid." }
        root.mkdirs()
        val destination = File(root, name)
        require(!destination.exists()) { "Nama proyek sudah dipakai." }
        val stage = File(root, ".import-" + UUID.randomUUID())
        check(stage.mkdir()) { "Folder sementara gagal dibuat." }
        try {
            val archive = File(stage, "source.zip")
            val project = File(stage, "project").apply { mkdir() }
            input.use { source ->
                archive.outputStream().use { sink -> copyBounded(source, sink, LIMIT) }
            }
            ZipFile(archive).use { zip ->
                val entries = zip.entries
                var count = 0
                require(entries.hasMoreElements()) { "Jumlah entri ZIP tidak valid." }
                val seen = mutableSetOf<String>()
                val manifests = mutableListOf<File>()
                var remaining = minOf(LIMIT, stage.usableSpace)
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    require(++count <= 10000) { "ZIP berisi terlalu banyak entri." }
                    require(!entry.isUnixSymlink) { "Symlink dalam ZIP ditolak." }
                    val path = entry.name.removeSuffix("/")
                    val parts = path.split("/")
                    require(parts.size <= 32 && parts.none { it.isEmpty() || it == "." || it == ".." }
                        && path.none { it.code < 32 || it == 92.toChar() || it == ':' }
                        && seen.add(path)) { "Path ZIP berbahaya atau ganda." }
                    val file = File(project, path)
                    if (entry.isDirectory) {
                        require(file.mkdirs() || file.isDirectory) { "Konflik folder ZIP." }
                        continue
                    }
                    require(entry.size in 0..remaining) { "ZIP melebihi ruang atau batas ekstraksi." }
                    file.parentFile?.mkdirs()
                    require(file.createNewFile()) { "Konflik file ZIP." }
                    zip.getInputStream(entry).use { source ->
                        file.outputStream().use { sink ->
                            remaining -= copyBounded(source, sink, remaining)
                        }
                    }
                    if (file.name == "package.json" && "node_modules" !in parts) manifests.add(file)
                }
                val manifestsByDepth = manifests.groupBy { it.relativeTo(project).invariantSeparatorsPath.count { c -> c == '/' } }
                val manifest = manifestsByDepth.minByOrNull { it.key }?.value?.singleOrNull()
                    ?: error("Root package.json tidak ditemukan atau ambigu.")
                require(manifest.length() <= 1024 * 1024) { "package.json terlalu besar." }
                JSONObject(manifest.readText())
                check(project.renameTo(destination)) { "Penyimpanan proyek gagal." }
            }
        } finally {
            stage.deleteRecursively()
        }
    }

    private fun copyBounded(source: InputStream, sink: java.io.OutputStream, limit: Long): Long {
        val buffer = ByteArray(65536)
        var total = 0L
        while (true) {
            val count = source.read(buffer)
            if (count < 0) return total
            total += count
            require(total <= limit) { "ZIP melampaui batas ukuran." }
            sink.write(buffer, 0, count)
        }
    }

    private companion object {
        const val LIMIT = 256L * 1024 * 1024
    }
}
