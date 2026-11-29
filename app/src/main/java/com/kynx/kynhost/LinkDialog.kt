package com.kynx.kynhost

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import java.io.File
import kotlinx.coroutines.*
import org.json.JSONObject

@Composable
internal fun LinkDialog(file: File, close: () -> Unit) {
    var payload by remember(file) { mutableStateOf<String?>(null) }
    LaunchedEffect(file) {
        while (true) {
            payload = withContext(Dispatchers.IO) {
                runCatching {
                    val data = file.takeIf { it.isFile && it.length() in 1..8192 }?.readText()
                    if (data != null && (JSONObject(data).has("connection") ||
                        System.currentTimeMillis() - file.lastModified() in 0..120000)) data else null
                }.getOrNull()
            }
            delay(1000)
        }
    }
    val event = remember(payload) { payload?.let { runCatching { JSONObject(it) }.getOrNull() } }
    AlertDialog(onDismissRequest = close, title = { Text("Tautkan WhatsApp") }, text = {
        val code = event?.optString("code").orEmpty()
        val qr = event?.optString("qr").orEmpty()
        if (event?.optString("connection") == "open") Text("WhatsApp terhubung.")
        else if (event?.optString("connection") == "close") Text("Koneksi WhatsApp terputus.")
        else if (code.matches(Regex("[A-Za-z0-9-]{6,20}"))) Text(code, style = MaterialTheme.typography.headlineMedium)
        else if (qr.isNotEmpty()) {
            val image = remember(qr) {
                runCatching {
                    val matrix = QRCodeWriter().encode(qr, BarcodeFormat.QR_CODE, 360, 360)
                    val colors = IntArray(360 * 360) { if (matrix[it % 360, it / 360]) android.graphics.Color.BLACK else android.graphics.Color.WHITE }
                    Bitmap.createBitmap(colors, 360, 360, Bitmap.Config.ARGB_8888).asImageBitmap()
                }.getOrNull()
            }
            if (image != null) Image(image, "QR perangkat tertaut WhatsApp", Modifier.size(240.dp))
            else Text("QR tidak dapat ditampilkan.")
        } else Text("Menunggu adapter Baileys. Proyek dapat memuat adapter dari KYNHOST_BAILEYS_ADAPTER.")
    }, confirmButton = { TextButton(onClick = close) { Text("Tutup") } })
}
