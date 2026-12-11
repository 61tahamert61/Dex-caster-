package app.dexcaster

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.io.File

/**
 * Yerel ağ/Wi-Fi Direct tarafını yönetir. Harici sunucu YOKTUR.
 *
 * Test için adb ile:
 *  - Kaynak IP'ye doğrudan RTSP:  --es source_ip 192.168.49.1
 *  - Sadece RTP/TS çözme hattı:   --ez rtp_test true   (UDP 1028'e MPEG-TS/RTP gönderin)
 */
@SuppressLint("MissingPermission")
class ReceiverService : Service() {
    private var advertiser: WfdAdvertiser? = null
    private var sink: RtspSink? = null
    private var testRtp: RtpReceiver? = null
    private var registered = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action == WifiP2pManager.WIFI_P2P_CONNECTION_STATE_CHANGED_ACTION) {
                onConnectionChanged()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startAsForeground()

        if (intent?.getBooleanExtra("rtp_test", false) == true) {
            TsPipe.reset()
            testRtp?.shutdown()
            testRtp = RtpReceiver(1028).also { it.start() }
            publish(Phase.STREAMING, "RTP test modu: UDP 1028 dinleniyor")
            return START_STICKY
        }
        intent?.getStringExtra("source_ip")?.let {
            startSink(it)
            return START_STICKY
        }

        if (advertiser == null) setupP2p()
        return START_STICKY
    }

    private fun setupP2p() {
        val adv = WfdAdvertiser(this).also { advertiser = it }
        if (!adv.init()) {
            publish(Phase.ERROR, "Wi-Fi Direct (P2P) bu cihazda yok")
            return
        }

        ContextCompat.registerReceiver(
            this,
            receiver,
            IntentFilter(WifiP2pManager.WIFI_P2P_CONNECTION_STATE_CHANGED_ACTION),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        registered = true

        if (adv.enableSinkIe()) {
            publish(Phase.ADVERTISING, "Kaynak cihazın (Samsung DeX / Smart View) bağlanması bekleniyor")
        } else {
            publish(
                Phase.UNSUPPORTED,
                "WFD sink bilgisi yayınlanamadı: bu cihazda sistem ayrıcalığı/ROM desteği yok. " +
                    "Samsung telefon bu cihazı göremeyecek. Bkz. docs/ARCHITECTURE.md"
            )
        }
        adv.discover()
    }

    private fun onConnectionChanged() {
        val adv = advertiser ?: return
        val mgr = adv.p2pManager ?: return
        val ch = adv.channel ?: return
        mgr.requestConnectionInfo(ch) { info: WifiP2pInfo? ->
            if (info == null || !info.groupFormed) {
                sink?.shutdown()
                sink = null
                publish(Phase.ADVERTISING, "Bağlantı bekleniyor")
                return@requestConnectionInfo
            }
            publish(Phase.P2P_CONNECTED, "Wi-Fi Direct grubu kuruldu")
            if (sink?.isAlive == true) return@requestConnectionInfo
            if (!info.isGroupOwner) {
                startSink(info.groupOwnerAddress.hostAddress ?: return@requestConnectionInfo)
            } else {
                // Biz GO'yuz: kaynağın IP'sini ARP'tan bul (Android 10+ uygulamalara kapalı olabilir)
                Thread {
                    val ip = findPeerIp()
                    if (ip != null) startSink(ip)
                    else publish(Phase.ERROR, "Kaynak IP bulunamadı (/proc/net/arp erişimi yok olabilir)")
                }.start()
            }
        }
    }

    private fun findPeerIp(): String? {
        repeat(15) {
            try {
                File("/proc/net/arp").readLines().drop(1)
                    .map { it.trim().split(Regex("\\s+")) }
                    .firstOrNull { it.size >= 6 && it[5].startsWith("p2p") && it[2] != "0x0" }
                    ?.let { return it[0] }
            } catch (_: Exception) {
            }
            Thread.sleep(1000)
        }
        return null
    }

    private fun startSink(host: String) {
        sink?.shutdown()
        sink = RtspSink(host) { phase, detail -> publish(phase, detail) }.also { it.start() }
    }

    private fun publish(phase: Phase, detail: String) {
        Log.i("DexCaster", "$phase: $detail")
        SessionState.update { it.copy(phase = phase, detail = detail) }
    }

    private fun startAsForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel("dexcaster", "DexCaster", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val n: Notification = NotificationCompat.Builder(this, "dexcaster")
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("DexCaster çalışıyor")
            .setContentText("Kablosuz ekran bağlantısı bekleniyor")
            .setOngoing(true)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        ServiceCompat.startForeground(this, 1, n, type)
    }

    override fun onDestroy() {
        if (registered) unregisterReceiver(receiver)
        sink?.shutdown()
        testRtp?.shutdown()
        advertiser?.stop()
        publish(Phase.IDLE, "")
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
