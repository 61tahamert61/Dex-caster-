package app.dexcaster

import android.util.Log
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Wi-Fi Display (Miracast) SINK tarafı RTSP durum makinesi.
 * Not: TCP bağlantısını SINK açar (kaynağın 7236 portuna); RTSP isteklerinin M1-M5'ini kaynak gönderir,
 * M2/M6/M7'yi (OPTIONS, SETUP, PLAY) sink gönderir.
 * Yalnızca temel akış; HDCP/içerik koruma KASITLI olarak "none" bildirilir.
 */
class RtspSink(
    private val sourceHost: String,
    private val sourcePort: Int = 7236,
    private val rtpPort: Int = 1028,
    private val onPhase: (Phase, String) -> Unit
) : Thread("rtsp-sink") {

    private class Msg(val startLine: String, val headers: Map<String, String>, val body: String) {
        val isResponse get() = startLine.startsWith("RTSP/")
        val method get() = startLine.substringBefore(' ')
        val cseq get() = headers["cseq"]?.trim()?.toIntOrNull() ?: 0
    }

    @Volatile private var running = true
    private var socket: Socket? = null
    private var rtp: RtpReceiver? = null
    private var nextCseq = 100
    private val pending = HashMap<Int, String>()
    private var presentationUrl: String? = null
    private var session: String? = null

    override fun run() {
        try {
            val s = connectWithRetry()
            if (s == null) {
                onPhase(Phase.ERROR, "RTSP bağlantısı kurulamadı ($sourceHost:$sourcePort)")
                return
            }
            socket = s
            val input = BufferedInputStream(s.getInputStream())
            val output = s.getOutputStream()
            onPhase(Phase.NEGOTIATING, "RTSP müzakere ediliyor")
            while (running) {
                val msg = readMessage(input) ?: break
                Log.d(TAG, "<< ${msg.startLine} ${msg.body.replace("\r\n", " | ")}")
                if (msg.isResponse) handleResponse(msg, output) else handleRequest(msg, output)
            }
            if (running) onPhase(Phase.ADVERTISING, "Kaynak bağlantıyı kapattı, bekleniyor")
        } catch (e: IOException) {
            if (running) onPhase(Phase.ERROR, "Bağlantı koptu: ${e.message}")
        } finally {
            cleanup()
        }
    }

    fun shutdown() { running = false; cleanup() }

    private fun cleanup() {
        TsPipe.closed = true
        rtp?.shutdown(); rtp = null
        try { socket?.close() } catch (_: IOException) {}
    }

    private fun connectWithRetry(): Socket? {
        repeat(10) {
            if (!running) return null
            try {
                return Socket().apply {
                    tcpNoDelay = true
                    connect(InetSocketAddress(sourceHost, sourcePort), 2000)
                }
            } catch (e: IOException) {
                Log.w(TAG, "connect ${it + 1}/10: ${e.message}")
                try { sleep(700) } catch (_: InterruptedException) { return null }
            }
        }
        return null
    }

    // ---- RTSP mesaj işleme ----

    private fun handleRequest(m: Msg, out: OutputStream) {
        when (m.method) {
            "OPTIONS" -> { // M1 -> yanıt, ardından M2
                reply(out, m.cseq, headers = listOf("Public: org.wfa.wfd1.0, GET_PARAMETER, SET_PARAMETER"))
                sendRequest(out, "OPTIONS", "*", listOf("Require: org.wfa.wfd1.0"))
            }
            "GET_PARAMETER" -> { // M3 veya keep-alive (boş gövde)
                val wanted = m.body.lines().map { it.trim() }.filter { it.isNotEmpty() }
                val sb = StringBuilder()
                for (p in wanted) capability(p)?.let { sb.append(it).append("\r\n") }
                reply(out, m.cseq, body = sb.toString())
            }
            "SET_PARAMETER" -> { // M4 / M5 / M16...
                reply(out, m.cseq)
                var trigger: String? = null
                for (line in m.body.lines()) {
                    val i = line.indexOf(':')
                    if (i <= 0) continue
                    val key = line.substring(0, i).trim()
                    val value = line.substring(i + 1).trim()
                    when (key) {
                        "wfd_presentation_URL" -> presentationUrl = value.split(' ').first()
                        "wfd_trigger_method" -> trigger = value
                    }
                }
                when (trigger) {
                    "SETUP" -> startSetup(out)
                    "TEARDOWN" -> running = false
                }
            }
            "TEARDOWN" -> { reply(out, m.cseq); running = false }
            else -> reply(out, m.cseq, status = "501 Not Implemented")
        }
    }

    private fun handleResponse(m: Msg, out: OutputStream) {
        val method = pending.remove(m.cseq) ?: return
        val ok = m.startLine.contains(" 200")
        when (method) {
            "SETUP" -> if (ok) {
                session = m.headers["session"]?.substringBefore(';')?.trim()
                sendRequest(out, "PLAY", playUrl(), listOfNotNull(session?.let { "Session: $it" }))
            } else onPhase(Phase.ERROR, "SETUP reddedildi: ${m.startLine}")
            "PLAY" -> if (ok) onPhase(Phase.STREAMING, "Akış başladı") else onPhase(Phase.ERROR, "PLAY reddedildi")
        }
    }

    private fun startSetup(out: OutputStream) {
        TsPipe.reset()
        rtp?.shutdown()
        rtp = RtpReceiver(rtpPort).also { it.start() }
        sendRequest(out, "SETUP", playUrl(), listOf("Transport: RTP/AVP/UDP;unicast;client_port=$rtpPort"))
    }

    private fun playUrl() = presentationUrl ?: "rtsp://$sourceHost/wfd1.0/streamid=0"

    /** Sink yetenekleri. DEĞERLER ÖRNEKTİR: gerçek cihazlarda sürekli ayar gerektirir (docs/TESTING.md). */
    private fun capability(param: String): String? = when (param) {
        "wfd_video_formats" ->
            "wfd_video_formats: 00 00 03 0F 0001FFFF 1FFFFFFF 00000FFF 00 0000 0000 00 none none"
        "wfd_audio_codecs" -> "wfd_audio_codecs: AAC 00000001 00"
        "wfd_client_rtp_ports" -> "wfd_client_rtp_ports: RTP/AVP/UDP;unicast $rtpPort 0 mode=play"
        "wfd_content_protection" -> "wfd_content_protection: none" // HDCP desteklenmez, aşılmaya çalışılmaz
        else -> null
    }

    // ---- RTSP yazma/okuma ----

    private fun reply(
        out: OutputStream, cseq: Int, status: String = "200 OK",
        headers: List<String> = emptyList(), body: String = ""
    ) {
        val sb = StringBuilder("RTSP/1.0 $status\r\nCSeq: $cseq\r\n")
        headers.forEach { sb.append(it).append("\r\n") }
        if (body.isNotEmpty()) {
            sb.append("Content-Type: text/parameters\r\nContent-Length: ${body.toByteArray().size}\r\n")
        }
        sb.append("\r\n").append(body)
        Log.d(TAG, ">> RTSP/1.0 $status (CSeq $cseq)")
        out.write(sb.toString().toByteArray()); out.flush()
    }

    private fun sendRequest(out: OutputStream, method: String, uri: String, headers: List<String>) {
        val c = nextCseq++
        pending[c] = method
        val sb = StringBuilder("$method $uri RTSP/1.0\r\nCSeq: $c\r\n")
        headers.forEach { sb.append(it).append("\r\n") }
        sb.append("\r\n")
        Log.d(TAG, ">> $method $uri (CSeq $c)")
        out.write(sb.toString().toByteArray()); out.flush()
    }

    private fun readLine(i: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val c = i.read()
            if (c < 0) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(c.toChar())
        }
    }

    private fun readMessage(i: InputStream): Msg? {
        var start = readLine(i) ?: return null
        while (start.isEmpty()) start = readLine(i) ?: return null
        val headers = LinkedHashMap<String, String>()
        while (true) {
            val l = readLine(i) ?: return null
            if (l.isEmpty()) break
            val idx = l.indexOf(':')
            if (idx > 0) headers[l.substring(0, idx).trim().lowercase()] = l.substring(idx + 1).trim()
        }
        val len = headers["content-length"]?.toIntOrNull() ?: 0
        val body = if (len > 0) {
            val b = ByteArray(len)
            var r = 0
            while (r < len) {
                val n = i.read(b, r, len - r)
                if (n < 0) return null
                r += n
            }
            String(b, Charsets.UTF_8)
        } else ""
        return Msg(start, headers, body)
    }

    companion object { private const val TAG = "DexCaster" }
}
