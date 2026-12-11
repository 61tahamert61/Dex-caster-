package app.dexcaster

import android.net.Uri
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** RTP başlığı soyulmuş MPEG-TS parçalarının (genelde 7x188 bayt) kuyruğu. */
object TsPipe {
    val queue = LinkedBlockingQueue<ByteArray>(4096)
    @Volatile var closed = false
    fun reset() { queue.clear(); closed = false }
}

/** UDP/RTP (payload type 33 = MP2T) alıcı. Basit: yeniden sıralama/kayıp telafisi yok. */
class RtpReceiver(private val port: Int) : Thread("rtp-rx") {
    @Volatile private var running = true
    private var socket: DatagramSocket? = null

    override fun run() {
        try {
            val s = DatagramSocket(null).apply {
                reuseAddress = true
                receiveBufferSize = 1 shl 20
                bind(InetSocketAddress(port))
            }
            socket = s
            val buf = ByteArray(2048)
            val pkt = DatagramPacket(buf, buf.size)
            while (running) {
                pkt.length = buf.size
                s.receive(pkt)
                val len = pkt.length
                if (len < 12) continue
                val b0 = buf[0].toInt() and 0xFF
                if ((b0 shr 6) != 2) continue                    // RTP v2
                if ((buf[1].toInt() and 0x7F) != 33) continue    // MP2T
                var off = 12 + (b0 and 0x0F) * 4                 // CSRC
                if ((b0 and 0x10) != 0) {                        // extension
                    if (off + 4 > len) continue
                    val extWords = ((buf[off + 2].toInt() and 0xFF) shl 8) or (buf[off + 3].toInt() and 0xFF)
                    off += 4 + extWords * 4
                }
                var end = len
                if ((b0 and 0x20) != 0) end -= (buf[len - 1].toInt() and 0xFF) // padding
                if (off >= end) continue
                val payload = buf.copyOfRange(off, end)
                if (!TsPipe.queue.offer(payload)) { TsPipe.queue.poll(); TsPipe.queue.offer(payload) }
            }
        } catch (e: Exception) {
            if (running) Log.w("DexCaster", "RTP alıcı durdu: ${e.message}")
        } finally {
            socket?.close()
        }
    }

    fun shutdown() { running = false; socket?.close() }
}

/** Media3 için kuyruktan okuyan DataSource. */
@UnstableApi
class TsPipeDataSource : BaseDataSource(/* isNetwork = */ true) {
    private var current: ByteArray? = null
    private var pos = 0
    private var opened = false
    private var uri: Uri? = null

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        opened = true
        transferStarted(dataSpec)
        return C.LENGTH_UNSET.toLong()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        var c = current
        while (c == null || pos >= c.size) {
            if (TsPipe.closed && TsPipe.queue.isEmpty()) return C.RESULT_END_OF_INPUT
            c = TsPipe.queue.poll(200, TimeUnit.MILLISECONDS)
            pos = 0
            current = c
        }
        val n = minOf(length, c.size - pos)
        System.arraycopy(c, pos, buffer, offset, n)
        pos += n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        if (opened) { opened = false; transferEnded() }
        current = null
    }
}
