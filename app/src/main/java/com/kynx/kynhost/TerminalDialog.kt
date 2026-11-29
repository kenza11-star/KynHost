package com.kynx.kynhost

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.util.Log
import android.util.TypedValue
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient
import java.io.File

internal data class TerminalCommand(val shell: File, val cwd: File, val environment: Array<String>)

@Composable
internal fun TerminalDialog(command: TerminalCommand, close: () -> Unit) {
    val context = LocalContext.current
    var exitCode by remember(command) { mutableStateOf<Int?>(null) }
    val client = remember(command) { TerminalClient(context) { exitCode = it } }
    val session = remember(command) {
        TerminalSession(command.shell.path, command.cwd.path,
            arrayOf("bash", "--noprofile", "--norc", "-i"), command.environment, 2000, client)
    }
    DisposableEffect(session) {
        onDispose {
            val pid = session.pid
            if (session.isRunning && pid > 0) {
                runCatching { android.system.Os.kill(-pid, android.system.OsConstants.SIGHUP) }
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ session.finishIfRunning() }, 500)
            }
            client.view = null
        }
    }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { client.showKeyboard() }) { Text("Keyboard") }
                TextButton(onClick = { session.writeCodePoint(false, 3) }) { Text("Ctrl+C") }
                TextButton(onClick = { session.writeCodePoint(false, 9) }) { Text("Tab") }
                TextButton(onClick = close) { Text("Tutup") }
            }
            exitCode?.let { Text("Shell keluar ($it)", Modifier.padding(horizontal = 12.dp)) }
            AndroidView(modifier = Modifier.fillMaxWidth().weight(1f), factory = {
                TerminalView(it, null).apply {
                    client.view = this
                    setTerminalViewClient(client)
                    setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 14f,
                        resources.displayMetrics).toInt())
                    isFocusableInTouchMode = true
                    attachSession(session)
                    requestFocus()
                }
            })
        }
    }
}

private class TerminalClient(private val context: Context, private val finished: (Int) -> Unit) :
    TerminalSessionClient, TerminalViewClient {
    var view: TerminalView? = null
    private val clipboard get() = context.getSystemService(ClipboardManager::class.java)

    fun showKeyboard() {
        val terminal = view ?: return
        terminal.requestFocus()
        context.getSystemService(InputMethodManager::class.java).showSoftInput(terminal, InputMethodManager.SHOW_IMPLICIT)
    }

    override fun onTextChanged(changedSession: TerminalSession) { view?.onScreenUpdated() }
    override fun onTitleChanged(changedSession: TerminalSession) = Unit
    override fun onSessionFinished(finishedSession: TerminalSession) { finished(finishedSession.exitStatus) }
    override fun onCopyTextToClipboard(session: TerminalSession, text: String) {
        clipboard.setPrimaryClip(ClipData.newPlainText("Terminal", text))
    }
    override fun onPasteTextFromClipboard(session: TerminalSession?) {
        val clip = clipboard.primaryClip?.takeIf { it.itemCount > 0 } ?: return
        session?.emulator?.paste(clip.getItemAt(0).coerceToText(context).toString())
    }
    override fun onBell(session: TerminalSession) = Unit
    override fun onColorsChanged(session: TerminalSession) { view?.invalidate() }
    override fun onTerminalCursorStateChange(state: Boolean) = Unit
    override fun setTerminalShellPid(session: TerminalSession, pid: Int) = Unit
    override fun getTerminalCursorStyle(): Int? = null
    override fun onScale(scale: Float) = scale
    override fun onSingleTapUp(e: MotionEvent) { showKeyboard() }
    override fun shouldBackButtonBeMappedToEscape() = false
    override fun shouldEnforceCharBasedInput() = true
    override fun shouldUseCtrlSpaceWorkaround() = false
    override fun isTerminalViewSelected() = true
    override fun copyModeChanged(copyMode: Boolean) = Unit
    override fun onKeyDown(keyCode: Int, e: KeyEvent, session: TerminalSession) = false
    override fun onKeyUp(keyCode: Int, e: KeyEvent) = false
    override fun onLongPress(event: MotionEvent) = false
    override fun readControlKey() = false
    override fun readAltKey() = false
    override fun readShiftKey() = false
    override fun readFnKey() = false
    override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession) = false
    override fun onEmulatorSet() = Unit
    override fun logError(tag: String, message: String) { Log.e(tag, message) }
    override fun logWarn(tag: String, message: String) { Log.w(tag, message) }
    override fun logInfo(tag: String, message: String) { Log.i(tag, message) }
    override fun logDebug(tag: String, message: String) { Log.d(tag, message) }
    override fun logVerbose(tag: String, message: String) { Log.v(tag, message) }
    override fun logStackTraceWithMessage(tag: String, message: String, e: Exception) { Log.e(tag, message, e) }
    override fun logStackTrace(tag: String, e: Exception) { Log.e(tag, "Terminal error", e) }
}
