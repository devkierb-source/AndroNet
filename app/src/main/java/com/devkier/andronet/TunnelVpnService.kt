package com.devkier.andronet

import android.content.Intent
import android.net.VpnService
import android.os.ParcelFileDescriptor
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import kotlinx.coroutines.*
import java.io.OutputStream
import java.net.Socket

class TunnelVpnService : VpnService() {

    private var vpnInterface: ParcelFileDescriptor? = null
    private var sshSession: Session? = null
    private val serviceJob = SupervisorJob()
    private val scope = CoroutineScope(Dispatchers.IO + serviceJob)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "STOP") {
            disconnect()
            return START_NOT_STICKY
        }

        val host = intent?.getStringExtra("host") ?: ""
        val port = intent?.getIntExtra("port", 22) ?: 22
        val proxy = intent?.getStringExtra("proxy") ?: ""
        val user = intent?.getStringExtra("user") ?: ""
        val pass = intent?.getStringExtra("pass") ?: ""
        val payload = intent?.getStringExtra("payload") ?: ""

        scope.launch {
            connectSshTunnel(host, port, proxy, user, pass, payload)
        }

        return START_STICKY
    }

    private fun connectSshTunnel(
        host: String,
        port: Int,
        proxy: String,
        user: String,
        pass: String,
        payload: String
    ) {
        try {
            sendLog("[*] AndroNet - DevKier Project Initializing...")

            if (proxy.contains(":")) {
                val parts = proxy.split(":")
                val proxyHost = parts.getOrElse(0) { "" }
                val proxyPort = parts.getOrElse(1) { "8080" }.toIntOrNull() ?: 8080
                sendLog("[*] Injecting Payload via $proxyHost:$proxyPort...")

                val socket = Socket(proxyHost, proxyPort)
                protect(socket)
                val formattedPayload = payload
                    .replace("[crlf]", "\r\n")
                    .replace("[host]", host)
                    .replace("[port]", port.toString())

                val out: OutputStream = socket.getOutputStream()
                out.write(formattedPayload.toByteArray())
                out.flush()
                sendLog("[+] Payload Sent!")
                socket.close()
            }

            sendLog("[*] Connecting SSH to $host:$port...")
            val jsch = JSch()
            val session = jsch.getSession(user, host, port)
            session.setPassword(pass)
            session.setConfig("StrictHostKeyChecking", "no")
            session.timeout = 15000
            session.connect()
            sshSession = session

            session.setPortForwardingD("127.0.0.1", 1080)
            sendLog("[+] SSH Connected! Local SOCKS5 active at 127.0.0.1:1080")

            val builder = Builder()
                .setSession("AndroNet - DevKier Project")
                .addAddress("10.0.0.2", 24)
                .addDnsServer("8.8.8.8")
                .addRoute("0.0.0.0", 0)
                .setMtu(1500)

            vpnInterface = builder.establish()
            sendLog("[✔] VPN TUN Interface Active! Ready to browse.")

        } catch (e: Exception) {
            sendLog("[!] Connection Failed: ${e.message}")
            disconnect()
        }
    }

    private fun disconnect() {
        try {
            sshSession?.disconnect()
            vpnInterface?.close()
        } catch (_: Exception) {
        }
        sendLog("[-] VPN DISCONNECTED")
        stopSelf()
    }

    private fun sendLog(msg: String) {
        val intent = Intent("ANDRONET_LOG").apply {
            setPackage(packageName)
            putExtra("log", msg)
        }
        sendBroadcast(intent)
    }

    override fun onDestroy() {
        disconnect()
        serviceJob.cancel()
        super.onDestroy()
    }
}
