package com.relayview.mobile

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class MainActivity : ComponentActivity() {
    private val http = OkHttpClient.Builder().callTimeout(12, TimeUnit.SECONDS).build()
    private var pairingSocket: WebSocket? = null
    private var mediaSession: WebRtcMediaSession? = null

    override fun onDestroy() {
        mediaSession?.close()
        mediaSession = null
        pairingSocket?.close(1000, "App closed")
        stopService(Intent(this, ScreenCaptureService::class.java).setAction(ScreenCaptureService.ACTION_STOP))
        http.dispatcher.executorService.shutdown()
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val projectionManager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager

        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFFB8DCFB), background = Color(0xFF090D14), surface = Color(0xFF101822))) {
                var code by remember { mutableStateOf("") }
                var serverUrl by remember { mutableStateOf("https://relayview-core-production.up.railway.app") }
                var status by remember { mutableStateOf("Enter the backend address and pairing code.") }
                var paired by remember { mutableStateOf(false) }
                var approved by remember { mutableStateOf(false) }
                var socketAuthenticated by remember { mutableStateOf(false) }
                var phoneApprovalSent by remember { mutableStateOf(false) }
                var mediaReady by remember { mutableStateOf(false) }
                var mediaMode by remember { mutableStateOf("none") }
                var fileStatus by remember { mutableStateOf("Files are sent only after you choose them.") }
                val scope = rememberCoroutineScope()

                fun setStatus(message: String) { status = message }

                fun handleSessionEnded() {
                    mediaSession?.stopSharing()
                    stopService(Intent(this@MainActivity, ScreenCaptureService::class.java).setAction(ScreenCaptureService.ACTION_STOP))
                    mediaReady = false
                    mediaMode = "none"
                    approved = false
                    phoneApprovalSent = false
                    socketAuthenticated = false
                    paired = false
                    status = "Session ended. Pair again to reconnect."
                }

                val captureLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
                    val grant = result.data
                    if (result.resultCode == Activity.RESULT_OK && grant != null) {
                        try {
                            ContextCompat.startForegroundService(
                                this@MainActivity,
                                Intent(this@MainActivity, ScreenCaptureService::class.java).setAction(ScreenCaptureService.ACTION_START)
                            )
                            mediaSession?.startScreenCapture(grant)
                            mediaReady = true
                            mediaMode = "screen"
                            status = "Screen capture is active. Click Request screen on the laptop."
                        } catch (error: Exception) {
                            stopService(Intent(this@MainActivity, ScreenCaptureService::class.java).setAction(ScreenCaptureService.ACTION_STOP))
                            status = "Could not start screen capture: " + (error.message ?: "unknown error")
                        }
                    } else {
                        status = "Screen sharing was not started. The Android permission prompt was cancelled."
                    }
                }

                val cameraPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                    if (granted) {
                        try {
                            mediaSession?.startCameraCapture()
                            mediaReady = true
                            mediaMode = "camera"
                            status = "Camera capture is active. Click Request screen on the laptop."
                        } catch (error: Exception) {
                            status = "Could not start camera: " + (error.message ?: "unknown error")
                        }
                    } else {
                        status = "Camera permission was not granted."
                    }
                }

                suspend fun sendSelectedFiles(uris: List<Uri>) {
                    if (uris.isEmpty()) return
                    scope.launch {
                        try {
                            fileStatus = "Preparing ${uris.size} selected item(s)…"
                            var completed = 0
                            for (uri in uris) {
                                val details = withContext(Dispatchers.IO) { readFileDetails(uri) }
                                fileStatus = "Sending ${details.first} (${completed + 1}/${uris.size})…"
                                mediaSession?.sendFile(uri, details.first, details.second, details.third) { sent, total ->
                                    runOnUiThread {
                                        fileStatus = "Sending ${details.first} · ${(sent * 100 / total).toInt()}%"
                                    }
                                } ?: error("Connect the phone for file transfer from the laptop first.")
                                completed++
                                fileStatus = "Sent ${completed}/${uris.size} files."
                            }
                            fileStatus = "Transfer complete. ${completed} file(s) sent to your laptop."
                        } catch (error: Exception) {
                            fileStatus = error.message ?: "File transfer failed."
                        }
                    }
                }

                val multiFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
                    scope.launch { sendSelectedFiles(uris) }
                }

                val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
                    if (treeUri != null) {
                        scope.launch {
                            try {
                                contentResolver.takePersistableUriPermission(
                                    treeUri,
                                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                                )
                                fileStatus = "Scanning selected folder…"
                                val files = withContext(Dispatchers.IO) { collectFolderFiles(treeUri) }
                                if (files.isEmpty()) {
                                    fileStatus = "No readable files found in that folder."
                                } else {
                                    sendSelectedFiles(files)
                                }
                            } catch (error: Exception) {
                                fileStatus = error.message ?: "Could not read the selected folder."
                            }
                        }
                    }
                }

                Surface(Modifier.fillMaxSize(), color = Color(0xFF090D14)) {
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text("relayview", style = MaterialTheme.typography.headlineMedium, color = Color(0xFFE9EDF5))
                        Text("Connect this phone to your private laptop dashboard.", color = Color(0xFF91A3B5))

                        OutlinedTextField(
                            value = serverUrl,
                            onValueChange = { serverUrl = it.trim().trimEnd('/') },
                            label = { Text("Backend HTTPS address") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = code,
                            onValueChange = { code = it.uppercase().take(9) },
                            label = { Text("One-time pairing code") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            enabled = !paired && code.length == 9 && serverUrl.startsWith("https://"),
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                scope.launch {
                                    status = "Requesting pairing…"
                                    try {
                                        val joined = withContext(Dispatchers.IO) {
                                            val body = JSONObject().put("name", android.os.Build.MODEL).put("platform", "Android")
                                            val request = Request.Builder().url(serverUrl + "/api/pairings/" + code + "/join")
                                                .post(body.toString().toRequestBody("application/json".toMediaType())).build()
                                            http.newCall(request).execute().use { response ->
                                                val json = JSONObject(response.body?.string().orEmpty())
                                                if (!response.isSuccessful) error(json.optString("error", "Pairing failed"))
                                                json.getString("deviceToken")
                                            }
                                        }
                                        val wsUrl = serverUrl.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://")
                                        mediaSession?.close()
                                        mediaSession = WebRtcMediaSession(this@MainActivity, { pairingSocket }) { message ->
                                            runOnUiThread { status = message }
                                        }
                                        pairingSocket = http.newWebSocket(Request.Builder().url(wsUrl).build(), object : WebSocketListener() {
                                            override fun onOpen(webSocket: WebSocket, response: Response) {
                                                webSocket.send(JSONObject().put("type", "authenticate").put("token", joined).toString())
                                            }
                                            override fun onMessage(webSocket: WebSocket, text: String) {
                                                runOnUiThread {
                                                    val message = JSONObject(text)
                                                    when (message.optString("type")) {
                                                        "authenticated" -> {
                                                            socketAuthenticated = true
                                                            status = "Connected securely. Review the dashboard, then approve this phone."
                                                            if (message.optString("status") == "active") {
                                                                approved = true
                                                                status = "Secure session restored. Start screen or camera sharing when ready."
                                                            }
                                                        }
                                                        "device-confirmed" -> {
                                                            phoneApprovalSent = true
                                                            if (!approved) status = "Phone approval received. Waiting for dashboard approval."
                                                        }
                                                        "pairing-approved" -> {
                                                            approved = true
                                                            phoneApprovalSent = true
                                                            status = "Device paired. Choose screen or camera sharing on this phone."
                                                        }
                                                        "offer", "answer", "ice-candidate" -> mediaSession?.handleSignal(message)
                                                        "stop-media" -> {
                                                            mediaSession?.stopSharing()
                                                            stopService(Intent(this@MainActivity, ScreenCaptureService::class.java).setAction(ScreenCaptureService.ACTION_STOP))
                                                            mediaReady = false
                                                            mediaMode = "none"
                                                            status = "The dashboard stopped media sharing on this phone."
                                                        }
                                                        "session-revoked", "session-expired", "session-ended" -> handleSessionEnded()
                                                        "error" -> status = message.optString("message", "Signalling error")
                                                    }
                                                }
                                            }
                                            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                                                runOnUiThread {
                                                    handleSessionEnded()
                                                    status = "Secure signalling connection failed: " + (t.message ?: "unknown error")
                                                }
                                            }
                                        })
                                        paired = true
                                        status = "Pairing request sent. Confirm it on the dashboard, then approve on this phone."
                                    } catch (error: Exception) {
                                        status = error.message ?: "Pairing failed."
                                    }
                                }
                            }
                        ) { Text(if (paired) "Pairing requested" else "Request pairing") }

                        if (paired && socketAuthenticated && !approved) {
                            Button(
                                enabled = !phoneApprovalSent,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    val sent = pairingSocket?.send(JSONObject().put("type", "confirm-device").toString()) == true
                                    if (sent) {
                                        phoneApprovalSent = true
                                        status = "Phone approval sent. Waiting for dashboard approval."
                                    } else {
                                        status = "The secure connection is not ready. Reconnect before approving."
                                    }
                                }
                            ) { Text(if (phoneApprovalSent) "Approval sent" else "Approve this phone") }
                        }

                        Text(status, color = Color(0xFF8FC5ED))
                        HorizontalDivider(color = Color(0xFF263342))

                        Text("SCREEN SHARING", style = MaterialTheme.typography.labelLarge, color = Color(0xFF8FC5ED))
                        Text(
                            "Android will show its system screen-capture prompt. Start sharing here first, then request the stream from the laptop dashboard.",
                            color = Color(0xFF91A3B5)
                        )
                        Button(
                            enabled = approved,
                            onClick = { captureLauncher.launch(projectionManager.createScreenCaptureIntent()) },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Start screen sharing") }

                        Text("CAMERA STREAMING", style = MaterialTheme.typography.labelLarge, color = Color(0xFF8FC5ED))
                        Text("Camera is requested only when you tap Start camera sharing.", color = Color(0xFF91A3B5))
                        Button(
                            enabled = approved,
                            onClick = { cameraPermissionLauncher.launch(Manifest.permission.CAMERA) },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Start camera sharing") }

                        if (mediaReady) {
                            Text("Active source: " + mediaMode, color = Color(0xFF8FD6B3))
                            Button(
                                onClick = {
                                    mediaSession?.stopSharing()
                                    stopService(Intent(this@MainActivity, ScreenCaptureService::class.java).setAction(ScreenCaptureService.ACTION_STOP))
                                    mediaReady = false
                                    mediaMode = "none"
                                    status = "Screen and camera sharing stopped."
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF612C35))
                            ) { Text("Stop media sharing") }
                        }

                        HorizontalDivider(color = Color(0xFF263342))
                        Text("SEND A FILE", style = MaterialTheme.typography.labelLarge, color = Color(0xFF8FC5ED))
                        Text(
                            "Choose multiple files or a folder. First click Connect phone for file transfer on the laptop dashboard. Selected files are sent peer-to-peer, one at a time. Limit: 100 MB per file and 500 files per folder selection.",
                            color = Color(0xFF91A3B5)
                        )
                        OutlinedButton(
                            enabled = approved,
                            onClick = { multiFilePicker.launch(arrayOf("*/*")) },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Choose files") }
                        OutlinedButton(
                            enabled = approved,
                            onClick = { folderPicker.launch(null) },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Choose a folder") }
                        Text("You choose exactly which files or folder to share. Android does not expose private app data or the entire phone storage.", color = Color(0xFF718397), style = MaterialTheme.typography.bodySmall)
                        Text(fileStatus, color = Color(0xFF91A3B5), style = MaterialTheme.typography.bodySmall)

                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Keep RelayView open while sharing. Android displays a persistent system notification during screen capture. You can stop sharing at any time.",
                            color = Color(0xFF718397),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }
    }

    private fun collectFolderFiles(treeUri: Uri): List<Uri> {
        val result = mutableListOf<Uri>()
        val rootId = android.provider.DocumentsContract.getTreeDocumentId(treeUri)
        fun visit(documentId: String, depth: Int) {
            if (depth > 12 || result.size >= 500) return
            val childrenUri = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, documentId)
            contentResolver.query(
                childrenUri,
                arrayOf(
                    android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE
                ),
                null, null, null
            )?.use { cursor ->
                val idIndex = cursor.getColumnIndex(android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val mimeIndex = cursor.getColumnIndex(android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE)
                while (cursor.moveToNext() && result.size < 500) {
                    if (idIndex < 0 || mimeIndex < 0) continue
                    val childId = cursor.getString(idIndex) ?: continue
                    val mime = cursor.getString(mimeIndex) ?: "application/octet-stream"
                    if (mime == android.provider.DocumentsContract.Document.MIME_TYPE_DIR) {
                        visit(childId, depth + 1)
                    } else {
                        result.add(android.provider.DocumentsContract.buildDocumentUriUsingTree(treeUri, childId))
                    }
                }
            }
        }
        visit(rootId, 0)
        return result
    }

    private fun readFileDetails(uri: Uri): Triple<String, String, Long> {
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "shared-file"
        var size = -1L
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIndex >= 0) name = cursor.getString(nameIndex) ?: name
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) size = cursor.getLong(sizeIndex)
            }
        }
        if (size < 0) {
            contentResolver.openFileDescriptor(uri, "r")?.use { size = it.statSize }
        }
        require(size in 1..WebRtcMediaSession.MAX_FILE_BYTES) { "This file is too large or its size could not be determined. Choose a file smaller than 100 MB." }
        return Triple(name, contentResolver.getType(uri) ?: "application/octet-stream", size)
    }
}
