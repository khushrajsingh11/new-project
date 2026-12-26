package com.relayview.mobile

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val projectionManager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Color(0xFFB8DCFB),
                background = Color(0xFF090D14),
                surface = Color(0xFF101822)
            )) {
                var code by remember { mutableStateOf("") }
                var paired by remember { mutableStateOf(false) }
                var sharing by remember { mutableStateOf(false) }
                Surface(Modifier.fillMaxSize(), color = Color(0xFF090D14)) {
                    Column(
                        Modifier.fillMaxSize().padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Text("relayview", style = MaterialTheme.typography.headlineMedium, color = Color(0xFFE9EDF5))
                        Text("Connect this phone to your private laptop dashboard.", color = Color(0xFF91A3B5))
                        OutlinedTextField(
                            value = code,
                            onValueChange = { code = it.uppercase().take(9) },
                            label = { Text("One-time pairing code") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            onClick = { paired = code.matches(Regex("[A-Z0-9]{4}-[A-Z0-9]{4}")) },
                            enabled = !paired && code.length == 9,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(if (paired) "Code accepted locally" else "Continue pairing") }
                        if (paired) {
                            Text("Next: approve this phone in the laptop dashboard. Network pairing is being wired in this milestone.", color = Color(0xFF8FC5ED))
                        }
                        Spacer(Modifier.height(8.dp))
                        Text("SCREEN SHARING", style = MaterialTheme.typography.labelLarge, color = Color(0xFF8FC5ED))
                        Text("Android will show its system screen-capture consent dialog. Nothing is captured until you approve it.", color = Color(0xFF91A3B5))
                        val captureLauncher = rememberLauncherForActivityResult(
                            ActivityResultContracts.StartActivityForResult()
                        ) { result ->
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
                        Button(
                            onClick = { captureLauncher.launch(projectionManager.createScreenCaptureIntent()) },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Approve & start screen capture") }
                        if (sharing) {
                            Text("Screen capture permission granted. The foreground service is active; live WebRTC transport is the next integration step.", color = Color(0xFF8FD6B3))
                            Button(onClick = {
                                stopService(Intent(this@MainActivity, ScreenCaptureService::class.java))
                                sharing = false
                            }, modifier = Modifier.fillMaxWidth()) { Text("Stop screen capture") }
                        }
                        Spacer(Modifier.weight(1f))
                        Text("You stay in control. Stop sharing at any time.", color = Color(0xFF718397))
                    }
                }
            }
        }
    }
}
