package com.kynx.kynhost

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.CipherOutputStream
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

internal object SessionBackup {
    private val magic = "KYNHOST-SESSION-1\n".encodeToByteArray()
    private const val SALT = 16
    private const val NONCE = 12
    private const val MAX_ENCRYPTED = 16 * 1024 * 1024
    private const val MAX_CONTENT = 64L * 1024 * 1024
    private const val MAX_ENTRIES = 10000

    fun export(directory: File, target: OutputStream, password: CharArray) {
        recover(directory)
        check(directory.isDirectory && directory.list().orEmpty().isNotEmpty()) { "Folder sesi kosong." }
        val header = ByteArray(magic.size + SALT + NONCE).also {
            SecureRandom().nextBytes(it)
            magic.copyInto(it)
        }
        val encryption = cipher(Cipher.ENCRYPT_MODE, password, header)
        val archived = ByteArrayOutputStream()
        val bounded = object : OutputStream() {
            override fun write(value: Int) {
                require(archived.size() < MAX_ENCRYPTED - 16) { "Arsip sesi terlalu besar." }
                archived.write(value)
            }

            override fun write(bytes: ByteArray, offset: Int, length: Int) {
                require(length <= MAX_ENCRYPTED - 16 - archived.size()) { "Arsip sesi terlalu besar." }
                archived.write(bytes, offset, length)
            }
        }
        var remaining = MAX_CONTENT
        var entries = 0
        ZipOutputStream(bounded).use { zip ->
            directory.walkTopDown().onEnter { require(it.canonicalFile == it.absoluteFile); true }
                .onFail { _, error -> throw error }
                .drop(1).forEach { item ->
                    require(++entries <= MAX_ENTRIES && item.canonicalFile == item.absoluteFile) {
                        "Folder sesi berisi terlalu banyak entri atau symlink."
                    }
                    val relative = item.relativeTo(directory).invariantSeparatorsPath
                    validatePath(relative)
                    zip.putNextEntry(ZipEntry(if (item.isDirectory) "$relative/" else relative))
                    if (!item.isDirectory) {
                        require(item.isFile) { "Folder sesi berisi entri yang tidak didukung." }
                        item.inputStream().use { remaining -= copyBounded(it, zip, remaining) }
                    }
                    zip.closeEntry()
                }
        }
        target.write(header)
        CipherOutputStream(target, encryption).use { archived.writeTo(it) }
    }

    fun restore(directory: File, source: InputStream, password: CharArray) {
        val header = ByteArray(magic.size + SALT + NONCE)
        java.io.DataInputStream(source).readFully(header)
        require(header.copyOf(magic.size).contentEquals(magic)) { "Format cadangan sesi tidak dikenal." }
        val encrypted = ByteArrayOutputStream().apply { copyBounded(source, this, MAX_ENCRYPTED.toLong()) }
        val contents = try {
            cipher(Cipher.DECRYPT_MODE, password, header).doFinal(encrypted.toByteArray())
        } catch (error: javax.crypto.AEADBadTagException) {
            throw IllegalArgumentException("Kata sandi salah atau cadangan rusak.", error)
        }
        recover(directory)
        val parent = checkNotNull(directory.parentFile)
        check(parent.mkdirs() || parent.isDirectory)
        val stage = java.nio.file.Files.createTempDirectory(parent.toPath(), ".kynhost-session-stage-").toFile()
        val previous = previous(directory)
        try {
            extract(contents, stage)
            if (directory.exists()) check(directory.renameTo(previous)) { "Gagal memindahkan sesi lama." }
            if (!stage.renameTo(directory)) {
                recover(directory)
                error("Gagal memulihkan sesi.")
            }
            previous.deletePrivateTree()
        } finally {
            stage.deletePrivateTree()
            contents.fill(0)
        }
    }

    fun recover(directory: File) {
        val previous = previous(directory)
        if (java.nio.file.Files.exists(previous.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            require(previous.isDirectory && previous.canonicalFile == previous.absoluteFile) {
                "Folder pemulihan sesi tidak valid."
            }
            if (directory.exists()) previous.deletePrivateTree()
            else check(previous.renameTo(directory)) { "Gagal memulihkan sesi lama." }
        }
    }

    private fun previous(directory: File) = File(directory.parentFile, ".kynhost-session-previous-${directory.name}")

    private fun extract(contents: ByteArray, stage: File) {
        var remaining = MAX_CONTENT
        val seen = mutableSetOf<String>()
        ZipInputStream(contents.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name.removeSuffix("/")
                validatePath(name)
                require(seen.add(name) && seen.size <= MAX_ENTRIES) { "Arsip sesi berisi entri ganda atau terlalu banyak." }
                val path = File(stage, name)
                if (entry.isDirectory) {
                    check(path.mkdirs() || path.isDirectory)
                } else {
                    path.parentFile?.mkdirs()
                    check(path.createNewFile())
                    path.outputStream().use { remaining -= copyBounded(zip, it, remaining) }
                }
                zip.closeEntry()
            }
        }
        require(seen.isNotEmpty()) { "Arsip sesi kosong." }
    }

    private fun validatePath(path: String) {
        val parts = path.split('/')
        require(parts.size <= 32 && parts.none { it.isEmpty() || it == "." || it == ".." } &&
            path.none { it.code < 32 || it == '\\' || it == ':' }) { "Path arsip sesi tidak valid." }
    }

    private fun cipher(mode: Int, password: CharArray, header: ByteArray): Cipher {
        require(password.size >= 8) { "Gunakan kata sandi minimal 8 karakter." }
        val spec = PBEKeySpec(password, header.copyOfRange(magic.size, magic.size + SALT), 600000, 256)
        val key = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
        try {
            return Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(mode, SecretKeySpec(key, "AES"),
                    GCMParameterSpec(128, header.copyOfRange(magic.size + SALT, header.size)))
                updateAAD(header)
            }
        } finally {
            key.fill(0)
        }
    }

    private fun copyBounded(source: InputStream, target: OutputStream, limit: Long): Long {
        val buffer = ByteArray(65536)
        var total = 0L
        while (true) {
            val count = source.read(buffer)
            if (count < 0) return total
            total += count
            require(total <= limit) { "Ukuran cadangan sesi melampaui batas." }
            target.write(buffer, 0, count)
        }
    }
}
