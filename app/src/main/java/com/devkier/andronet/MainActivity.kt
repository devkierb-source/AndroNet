package com.devkier.andronet

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private var isConnected = false
    private lateinit var tvLogs: TextView
    private lateinit var btnConnect: Button

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            startTunnelService()
        } else {
            appendLog("[!] VPN Permission denied by user.")
        }
    }

    private val logReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val msg = intent?.getStringExtra("log") ?: return
            appendLog(msg)
            if (msg.contains("VPN DISCONNECTED")) {
                isConnected = false
                btnConnect.text = "START ANDRONET"
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvLogs = findViewById(R.id.tvLogs)
        btnConnect = findViewById(R.id.btnConnect)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(logReceiver, IntentFilter("ANDRONET_LOG"), RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(logReceiver, IntentFilter("ANDRONET_LOG"))
        }

        btnConnect.setOnClickListener {
            if (!isConnected) {
                val vpnIntent = VpnService.prepare(this)
                if (vpnIntent != null) {
                    vpnPermissionLauncher.launch(vpnIntent)
                } else {
                    startTunnelService()
                }
            } else {
                stopTunnelService()
            }
        }
    }

    private fun startTunnelService() {
        val host = findViewById<EditText>(R.id.etHost).text.toString().trim()
        val port = findViewById<EditText>(R.id.etPort).text.toString().trim().toIntOrNull() ?: 22
        val proxy = findViewById<EditText>(R.id.etProxy).text.toString().trim()
        val user = findViewById<EditText>(R.id.etUser).text.toString().trim()
        val pass = findViewById<EditText>(R.id.etPass).text.toString().trim()
        val payload = findViewById<EditText>(R.id.etPayload).text.toString()

        if (host.isEmpty() || user.isEmpty()) {
            appendLog("[!] Error: Ilagay ang SSH Host at Username.")
            return
        }

        val intent = Intent(this, TunnelVpnService::class.java).apply {
            action = "START"
            putExtra("host", host)
            putExtra("port", port)
            putExtra("proxy", proxy)
            putExtra("user", user)
            putExtra("pass", pass)
            putExtra("payload", payload)
        }
        startService(intent)
        isConnected = true
        btnConnect.text = "STOP ANDRONET"
    }

    private fun stopTunnelService() {
        val intent = Intent(this, TunnelVpnService::class.java).apply {
            action = "STOP"
        }
        startService(intent)
        isConnected = false
        btnConnect.text = "START ANDRONET"
    }

    private fun appendLog(message: String) {
        tvLogs.append("\n$message")
    }

    override fun onDestroy() {
        super.onDestroy()
        unregisterReceiver(logReceiver)
    }
}
