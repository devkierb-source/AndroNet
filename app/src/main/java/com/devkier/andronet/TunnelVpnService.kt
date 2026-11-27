package com.devkier.andronet

import android.content.Intent
import android.net.VpnService
import android.os.ParcelFileDescriptor
import com.jcraft.jsch.ChannelDirectTCPIP
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import kotlinx.coroutines.*
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

class TunnelVpnService : VpnService() {

    private var vpnInterface: ParcelFileDescriptor? = null
    private var sshSession: Session? = null
    private var socksServer: ServerSocket? = null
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

            startLocalSocks5(session, 1080)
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

    private fun startLocalSocks5(session: Session, localPort: Int) {
        socksServer = ServerSocket(localPort, 50, InetAddress.getByName("127.0.0.1"))
        scope.launch {
            while (session.isConnected && socksServer?.isClosed == false) {
                try {
                    val client = socksServer?.accept() ?: break
                    launch { handleSocksClient(session, client) }
                } catch (_: Exception) {
                    break
                }
            }
        }
    }

    private fun handleSocksClient(session: Session, client: Socket) {
        try {
            val input = client.getInputStream()
            val output = client.getOutputStream()

            val ver = input.read()
            val nMethods = input.read()
            if (ver != 5 || nMethods <= 0) {
                client.close()
                return
            }
            val methods = ByteArray(nMethods)
            input.read(methods)
            output.write(byteArrayOf(0x05, 0x00))
            output.flush()

            val reqHeader = ByteArray(4)
            input.read(reqHeader)
            val addrType = reqHeader[3].toInt() and 0xFF
            val destHost = when (addrType) {
                1 -> {
                    val ip = ByteArray(4)
                    input.read(ip)
                    InetAddress.getByAddress(ip).hostAddress ?: ""
                }
                3 -> {
                    val len = input.read()
                    val domain = ByteArray(len)
                    input.read(domain)
                    String(domain)
                }
                else -> {
                    client.close()
                    return
                }
            }
            val portBytes = ByteArray(2)
            input.read(portBytes)
            val destPort = ((portBytes[0].toInt() and 0xFF) shl 8) or (portBytes[1].toInt() and 0xFF)

            val channel = session.openChannel("direct-tcpip") as ChannelDirectTCPIP
            channel.setHost(destHost)
            channel.setPort(destPort)
            channel.connect(10000)

            output.write(byteArrayOf(0x05, 0x00, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
            output.flush()

            val chIn = channel.inputStream
            val chOut = channel.outputStream

            val t1 = Thread { pipeStream(input, chOut) }
            val t2 = Thread { pipeStream(chIn, output) }
            t1.start()
            t2.start()
            t1.join()
            t2.join()

            channel.disconnect()
            client.close()
        } catch (_: Exception) {
            try { client.close() } catch (_: Exception) {}
        }
    }

    private fun pipeStream(src: InputStream, dst: OutputStream) {
        try {
            val buf = ByteArray(4096)
            var len: Int
            while (src.read(buf).also { len = it } != -1) {
                dst.write(buf, 0, len)
                dst.flush()
            }
        } catch (_: Exception) {
        }
    }

    private fun disconnect() {
        try {
            socksServer?.close()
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
