package app.dexcaster

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@OptIn(UnstableApi::class)
class MainActivity : AppCompatActivity() {
    private lateinit var player: ExoPlayer
    private lateinit var waiting: View
    private lateinit var tvStatus: TextView
    private lateinit var tvDevice: TextView
    private lateinit var tvHint: TextView
    private lateinit var tvInfo: TextView
    private var playing = false

    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { startReceiver() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        waiting = findViewById(R.id.waiting)
        tvStatus = findViewById(R.id.tvStatus)
        tvDevice = findViewById(R.id.tvDevice)
        tvHint = findViewById(R.id.tvHint)
        tvInfo = findViewById(R.id.tvInfo)
        val playerView = findViewById<PlayerView>(R.id.playerView)

        // Düşük gecikme için küçük tamponlar
        val load = DefaultLoadControl.Builder().setBufferDurationsMs(200, 800, 50, 100).build()
        player = ExoPlayer.Builder(this).setLoadControl(load).build().also { playerView.player = it }
        player.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) = publishVideoInfo(videoSize.width, videoSize.height)
            override fun onRenderedFirstFrame() {
                val vs = player.videoSize
                publishVideoInfo(vs.width, vs.height)
            }
        })

        val name = Settings.Global.getString(contentResolver, "device_name") ?: Build.MODEL
        SessionState.update { it.copy(deviceName = name) }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                SessionState.state.collect { render(it) }
            }
        }
        ensurePermissions()
    }

    private fun publishVideoInfo(w: Int, h: Int) {
        val fps = player.videoFormat?.frameRate?.takeIf { it > 0f } ?: 0f
        SessionState.update { it.copy(width = w, height = h, fps = fps) }
    }

    private fun render(s: UiState) {
        waiting.visibility = if (s.phase == Phase.STREAMING) View.GONE else View.VISIBLE
        tvStatus.text = when (s.phase) {
            Phase.IDLE -> "Başlatılıyor…"
            Phase.ADVERTISING -> "Bağlantı bekleniyor"
            Phase.UNSUPPORTED -> "Bu cihazda sink olarak görünemiyor"
            Phase.P2P_CONNECTED -> "Bağlandı, oturum kuruluyor"
            Phase.NEGOTIATING -> "Oturum müzakere ediliyor"
            Phase.STREAMING -> "Akış sürüyor"
            Phase.ERROR -> "Hata"
        }
        tvDevice.text = "Cihaz adı: ${s.deviceName}"
        tvHint.text = s.detail
        tvInfo.text = if (s.width > 0) {
            "${s.width}x${s.height}" + if (s.fps > 0f) " @ ${s.fps.roundToInt()} FPS" else ""
        } else ""

        if (s.phase == Phase.STREAMING && !playing) startPlayback()
        else if (s.phase != Phase.STREAMING && playing) stopPlayback()
    }

    private fun startPlayback() {
        playing = true
        val extractors = DefaultExtractorsFactory()
        val src = ProgressiveMediaSource
            .Factory(DataSource.Factory { TsPipeDataSource() }, extractors)
            .createMediaSource(MediaItem.fromUri("tspipe://wfd"))
        player.setMediaSource(src)
        player.playWhenReady = true
        player.prepare()
    }

    private fun stopPlayback() {
        playing = false
        player.stop()
        player.clearMediaItems()
        SessionState.update { it.copy(width = 0, height = 0, fps = 0f) }
    }

    private fun ensurePermissions() {
        val needed = buildList {
            if (Build.VERSION.SDK_INT >= 33) {
                add(Manifest.permission.NEARBY_WIFI_DEVICES)
                add(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
            }
        }.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (needed.isEmpty()) startReceiver() else permLauncher.launch(needed.toTypedArray())
    }

    private fun startReceiver() {
        ContextCompat.startForegroundService(this, Intent(this, ReceiverService::class.java))
    }

    override fun onDestroy() {
        player.release()
        if (isFinishing) stopService(Intent(this, ReceiverService::class.java))
        super.onDestroy()
    }
}
