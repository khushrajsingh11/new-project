package com.relayview.mobile

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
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

    override fun onDestroy() {
        pairingSocket?.close(1000, "App closed")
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
                var deviceToken by remember { mutableStateOf<String?>(null) }
                var status by remember { mutableStateOf("Enter the backend address and pairing code.") }
                var paired by remember { mutableStateOf(false) }
                var approved by remember { mutableStateOf(false) }
                var socketAuthenticated by remember { mutableStateOf(false) }
                var phoneApprovalSent by remember { mutableStateOf(false) }
                var sharing by remember { mutableStateOf(false) }
                val scope = rememberCoroutineScope()
                Surface(Modifier.fillMaxSize(), color = Color(0xFF090D14)) {
                    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text("relayview", style = MaterialTheme.typography.headlineMedium, color = Color(0xFFE9EDF5))
                        Text("Connect this phone to your private laptop dashboard.", color = Color(0xFF91A3B5))
                        OutlinedTextField(value = serverUrl, onValueChange = { serverUrl = it.trim().trimEnd('/') }, label = { Text("Backend HTTPS address") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = code, onValueChange = { code = it.uppercase().take(9) }, label = { Text("One-time pairing code") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Button(enabled = !paired && code.length == 9 && serverUrl.startsWith("https://"), modifier = Modifier.fillMaxWidth(), onClick = {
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
                                    deviceToken = joined
                                    val wsUrl = serverUrl.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://")
                                    pairingSocket = http.newWebSocket(Request.Builder().url(wsUrl).build(), object : WebSocketListener() {
                                        override fun onOpen(webSocket: WebSocket, response: Response) {
                                            webSocket.send(JSONObject().put("type", "authenticate").put("token", joined).toString())
                                        }
                                        override fun onMessage(webSocket: WebSocket, text: String) {
                                            runOnUiThread {
                                                val message = JSONObject(text)
                                                when (message.optString("type")) {
                                                    "authenticated" -> { socketAuthenticated = true; status = "Connected securely. Review the dashboard, then approve this phone." }
                                                    "device-confirmed" -> { phoneApprovalSent = true; if (!approved) status = "Phone approval received. Waiting for dashboard approval." }
                                                    "pairing-approved" -> { approved = true; phoneApprovalSent = true; status = "Device paired. You can now request screen sharing." }
                                                    "session-revoked", "session-expired", "session-ended" -> { stopService(Intent(this@MainActivity, ScreenCaptureService::class.java)); sharing = false; approved = false; phoneApprovalSent = false; socketAuthenticated = false; paired = false; status = "Session ended. Pair again to reconnect." }
                                                    "error" -> status = message.optString("message", "Signalling error")
                                                }
                                            }
                                        }
                                        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                                            runOnUiThread {
                                                stopService(Intent(this@MainActivity, ScreenCaptureService::class.java))
                                                sharing = false
                                                approved = false
                                                phoneApprovalSent = false
                                                socketAuthenticated = false
                                                paired = false
                                                status = "Secure signalling connection failed: " + (t.message ?: "unknown error")
                                            }
                                        }
                                    })
                                    paired = true
                                    status = "Pairing request sent. Confirm it on the dashboard, then approve on this phone."
                                } catch (error: Exception) { status = error.message ?: "Pairing failed." }
                            }
                        }) { Text(if (paired) "Pairing requested" else "Request pairing") }
                        if (paired && socketAuthenticated && !approved) {
                            Button(enabled = !phoneApprovalSent, modifier = Modifier.fillMaxWidth(), onClick = {
                                val sent = pairingSocket?.send(JSONObject().put("type", "confirm-device").toString()) == true
                                if (sent) {
                                    phoneApprovalSent = true
                                    status = "Phone approval sent. Waiting for dashboard approval."
                                } else {
                                    status = "The secure connection is not ready. Reconnect before approving."
                                }
                            }) { Text(if (phoneApprovalSent) "Approval sent" else "Approve this phone") }
                        }
                        Text(status, color = Color(0xFF8FC5ED))
                        Spacer(Modifier.height(8.dp))
                        Text("SCREEN SHARING", style = MaterialTheme.typography.labelLarge, color = Color(0xFF8FC5ED))
                        Text("Android displays its system screen-capture consent dialog. Capture starts only after you approve it.", color = Color(0xFF91A3B5))
                        val captureLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
                            if (result.resultCode == Activity.RESULT_OK && result.data != null) {
                                val serviceIntent = Intent(this@MainActivity, ScreenCaptureService::class.java).apply {
                                    action = ScreenCaptureService.ACTION_START
                                    putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, result.resultCode)
                                    putExtra(ScreenCaptureService.EXTRA_RESULT_DATA, result.data)
                                }
                                ContextCompat.startForegroundService(this@MainActivity, serviceIntent)
                                sharing = true
                            }
                        }
                        Button(enabled = approved, onClick = { captureLauncher.launch(projectionManager.createScreenCaptureIntent()) }, modifier = Modifier.fillMaxWidth()) { Text("Approve & start screen capture") }
                        if (sharing) {
                            Text("Screen-capture permission is active. Frame capture and WebRTC transport are not implemented yet.", color = Color(0xFF8FD6B3))
                            Button(onClick = { stopService(Intent(this@MainActivity, ScreenCaptureService::class.java)); sharing = false }, modifier = Modifier.fillMaxWidth()) { Text("Stop screen capture") }
                        }
                        Spacer(Modifier.weight(1f))
                        Text("Use the HTTPS backend address deployed for your RelayView workspace. You stay in control.", color = Color(0xFF718397))
                    }
                }
            }
        }
    }
}
