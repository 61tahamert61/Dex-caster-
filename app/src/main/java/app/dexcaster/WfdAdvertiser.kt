package app.dexcaster

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.p2p.WifiP2pManager
import android.os.Looper
import android.util.Log

/**
 * Wi-Fi Direct üzerinde "ben bir Wi-Fi Display SINK'im" (WFD IE) bilgisini yayınlar.
 *
 * ÖNEMLİ: WifiP2pWfdInfo ve setWfdInfo/setWFDInfo public SDK'da YOKTUR (@hide/@SystemApi) ve
 * CONFIGURE_WIFI_DISPLAY izni ister. Normal (Play/sideload) kurulumda bu çağrı başarısız olur ve
 * cihaz Samsung telefonda sink olarak GÖRÜNMEZ. Yalnızca priv-app / özel ROM / AOSP derlemesinde çalışır.
 * İmza ve isimler Android sürümüne göre değişir; hedef ROM'un framework kaynağından doğrulayın.
 */
@SuppressLint("MissingPermission", "PrivateApi", "DiscouragedPrivateApi")
class WfdAdvertiser(private val ctx: Context) {
    private val manager = ctx.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    var channel: WifiP2pManager.Channel? = null
        private set

    val p2pManager: WifiP2pManager? get() = manager

    fun init(): Boolean {
        val m = manager ?: return false
        channel = m.initialize(ctx, Looper.getMainLooper(), null)
        return channel != null
    }

    /** @return WFD sink IE başarıyla ayarlandıysa true. */
    fun enableSinkIe(): Boolean {
        val m = manager ?: return false
        val ch = channel ?: return false
        return try {
            val cls = Class.forName("android.net.wifi.p2p.WifiP2pWfdInfo")
            val info = cls.getDeclaredConstructor().newInstance()
            val bool = Boolean::class.javaPrimitiveType!!
            val int = Int::class.javaPrimitiveType!!
            cls.getMethod("setWfdEnabled", bool).invoke(info, true)
            cls.getMethod("setDeviceType", int).invoke(info, 1)        // 1 = primary sink
            cls.getMethod("setSessionAvailable", bool).invoke(info, true)
            cls.getMethod("setControlPort", int).invoke(info, 7236)
            cls.getMethod("setMaxThroughput", int).invoke(info, 50)

            val setter = WifiP2pManager::class.java.methods.firstOrNull {
                (it.name == "setWfdInfo" || it.name == "setWFDInfo") && it.parameterTypes.size == 3
            } ?: throw NoSuchMethodException("setWfdInfo/setWFDInfo bulunamadı")

            setter.invoke(m, ch, info, object : WifiP2pManager.ActionListener {
                override fun onSuccess() { Log.i(TAG, "WFD sink IE ayarlandı") }
                override fun onFailure(reason: Int) { Log.w(TAG, "WFD IE reddedildi, reason=$reason") }
            })
            true
        } catch (t: Throwable) {
            Log.w(TAG, "WFD IE ayarlanamadı (hidden API / izin): $t")
            false
        }
    }

    fun discover() {
        val ch = channel ?: return
        manager?.discoverPeers(ch, object : WifiP2pManager.ActionListener {
            override fun onSuccess() { Log.i(TAG, "discoverPeers başladı") }
            override fun onFailure(reason: Int) { Log.w(TAG, "discoverPeers hata=$reason") }
        })
    }

    fun stop() {
        val ch = channel ?: return
        manager?.stopPeerDiscovery(ch, null)
        manager?.removeGroup(ch, null)
    }

    companion object { private const val TAG = "DexCaster" }
}
