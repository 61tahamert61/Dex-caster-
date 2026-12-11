# Mimari ve Teknik Gerçeklik

## 1. Varsayımlar
- Samsung Kablosuz DeX, telefondan hedef ekrana **Miracast (Wi-Fi Display, WFD)** ile bağlanır; DeX'e özgü Samsung uzantılarının ayrıntıları herkese açık belgelenmemiştir. Bu proje yalnızca standart WFD sink davranışını uygular. DeX masaüstü modunun üçüncü taraf sink'te açılıp açılmayacağı **test edilmeden garanti edilemez** (en kötü durumda ekran yansıtma olur).
- Hedef cihaz henüz kesin değil (TV / TV box / tablet / telefon). Aşağıdaki tablo hepsini kapsar.
- Mimari: sunucu yok; her şey yerel Wi-Fi Direct (P2P) + TCP/UDP.

## 2. Miracast sink akışı
1. **Keşif:** Sink, Wi-Fi Direct yayınlarında WFD Information Element (cihaz tipi = primary sink, kontrol portu 7236) taşır. Kaynak (telefon) bunu görüp listeler.
2. **P2P bağlantı:** Kaynak bağlanır (GO negotiation); sistem davet/onay gösterebilir.
3. **RTSP (TCP 7236):** TCP bağlantısını **sink** kaynağın IP:7236 adresine açar. M1/M2 OPTIONS, M3 GET_PARAMETER (yetenekler), M4 SET_PARAMETER (seçilen format, sunum URL'si), M5 trigger SETUP, sink M6 SETUP, M7 PLAY. Keep-alive: kaynak periyodik boş GET_PARAMETER yollar.
4. **Medya:** RTP (payload 33) / UDP içinde MPEG-TS; H.264 video + AAC (LATM) ses. Kod `RtpReceiver` → `TsPipe` → `TsPipeDataSource` → Media3 `TsExtractor` → `MediaCodec` → `SurfaceView`.

## 3. Android sürüm/cihaz gerçeği
| Durum | Sink olarak görünür mü? |
|---|---|
| Stok Android (telefon/tablet/TV), normal kurulum | **Hayır.** `WifiP2pWfdInfo` / `setWfdInfo` gizli API; `CONFIGURE_WIFI_DISPLAY` ayrıcalıklı izin. Android 9+ gizli API kısıtlaması yansımayı (reflection) da engeller. |
| Root + priv-app olarak yüklenmiş APK (+ privapp-permissions XML, gizli API muafiyeti) | Mümkün; ROM'a göre değişir, denenmelidir. |
| Özel ROM / AOSP derlemesi (platform imzalı) | Mümkün; en temiz yol. |
| Üreticinin firmware'inde zaten Miracast sink olan TV/box | Üreticinin kendi alıcısı çalışır; bu uygulama gerekmez ve ona müdahale etmez. |
- Gizli API isimleri/imzaları sürüme göre değişir (`setWFDInfo` ↔ `setWfdInfo`); kod ikisini de dener. Hedef ROM'un framework kaynağından doğrulayın.
- Android 10+ uygulamalar `/proc/net/arp` okuyamayabilir: sink Group Owner olursa kaynak IP'si bulunamayabilir (kodda ARP denemesi vardır; priv-app'te sorun olmaz).
- Android 13+ `NEARBY_WIFI_DEVICES`, 12 ve altı konum izni gerekir (çalışma zamanı izni).
- Düz API ile kaçınılmaz sonuç: Play Store'dan kurulan sıradan bir APK ile "Samsung telefonda cihaz listesinde görünmek" **mümkün değildir**. Bunu gizli tutmayın; kullanıcıya UI'da "UNSUPPORTED" olarak gösterilir.

## 4. DRM / HDCP
Sink `wfd_content_protection: none` bildirir; kaynak HDCP gerektiren içeriği (Netflix vb.) göndermez veya siyah ekran verir. HDCP aşma kodu yoktur ve eklenmemelidir.

## 5. Teknoloji yığını
Kotlin · Foreground Service (`connectedDevice`) · `WifiP2pManager` · ham TCP (RTSP) / UDP (RTP) · AndroidX Media3 ExoPlayer (TS demux + MediaCodec) · StateFlow ile UI.
Ses: iskelet yalnızca AAC bildirir (LPCM, Media3 TS'de desteklenmez).

## 6. Modül yapısı
```
app/src/main/java/app/dexcaster/
  MainActivity.kt      UI: bekleme ekranı, durum, cihaz adı, çözünürlük/FPS, PlayerView
  ReceiverService.kt   Foreground servis: P2P olayları, RTSP başlatma, test girişleri
  WfdAdvertiser.kt     WFD sink IE (gizli API, yalnızca ayrıcalıklı ortam)
  RtspSink.kt          RTSP sink durum makinesi (M1–M7)
  TsPipe.kt            RTP alıcı + kuyruk + Media3 DataSource
  SessionState.kt      Servis↔UI durum köprüsü
```

## 7. GitHub Actions
`.github/workflows/android.yml`: push/PR/etiket → JDK 17 + Android SDK + Gradle 8.9 → `assembleDebug` → artifact; `v*` etiketinde Release'e APK. Canlı akışla ilgisi yoktur. Release imzası için keystore'u GitHub Secrets'a koyup `assembleRelease` + imzalama adımı ekleyin.
