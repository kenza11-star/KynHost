package com.kynx.kynhost

import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SessionBackupTest {
    @get:Rule val temporary = TemporaryFolder()
    private val password = "personal-backup".toCharArray()

    @Test fun roundTripReplacesOldSession() {
        val source = temporary.newFolder("source")
        File(source, "creds.json").writeText("test credential")
        File(source, "keys").mkdir()
        File(source, "keys/key.json").writeText("test key")
        val encrypted = ByteArrayOutputStream()
        SessionBackup.export(source, encrypted, password)
        assertFalse(encrypted.toString().contains("test credential"))
        val target = temporary.newFolder("target")
        File(target, "old-key.json").writeText("previous")
        SessionBackup.restore(target, encrypted.toByteArray().inputStream(), password)
        assertEquals("test credential", File(target, "creds.json").readText())
        assertEquals("test key", File(target, "keys/key.json").readText())
        assertFalse(File(target, "old-key.json").exists())
    }

    @Test fun wrongPasswordAndCorruptionLeaveSessionIntact() {
        val source = temporary.newFolder("source")
        File(source, "creds.json").writeText("backup")
        val output = ByteArrayOutputStream()
        SessionBackup.export(source, output, password)
        val target = temporary.newFolder("target")
        File(target, "creds.json").writeText("original")
        val bytes = output.toByteArray()
        assertThrows(IllegalArgumentException::class.java) {
            SessionBackup.restore(target, bytes.inputStream(), "wrong-password".toCharArray())
        }
        bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
        assertThrows(IllegalArgumentException::class.java) {
            SessionBackup.restore(target, bytes.inputStream(), password)
        }
        assertEquals("original", File(target, "creds.json").readText())
    }

    @Test fun interruptedRestoreRecoversPreviousDirectory() {
        val source = temporary.newFolder(".kynhost-session-previous-session")
        File(source, "creds.json").writeText("previous")
        val target = File(temporary.root, "session")
        SessionBackup.recover(target)
        assertEquals("previous", File(target, "creds.json").readText())
        assertFalse(source.exists())
    }
}
