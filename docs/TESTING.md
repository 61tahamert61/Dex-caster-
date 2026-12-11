# Test ve Hata Ayıklama

## A. Medya hattını Samsung'suz test (her cihazda çalışır)
1. APK'yı kurun, uygulamayı bir kez açın (izinleri verin).
2. Test modu: `adb shell am start-foreground-service -n app.dexcaster/.ReceiverService --ez rtp_test true`
3. PC'den RTP/MPEG-TS gönderin:
   `gst-launch-1.0 videotestsrc is-live=true ! video/x-raw,width=1280,height=720,framerate=30/1 ! x264enc tune=zerolatency byte-stream=true ! h264parse ! mpegtsmux ! rtpmp2tpay ! udpsink host=<CİHAZ_IP> port=1028`
4. Görüntü geliyorsa decode/render hattı sağlamdır; sorun keşif/RTSP katmanındadır.

## B. RTSP'yi test (kaynak IP biliniyorsa)
`adb shell am start-foreground-service -n app.dexcaster/.ReceiverService --es source_ip <KAYNAK_IP>`
(Yalnızca kaynak TCP 7236'da dinliyorsa; ör. Linux üzerinde bir Miracast kaynak simülatörü.)

## C. Samsung DeX ile gerçek test
1. Hedef cihaz ve telefon aynı odada; cihazda Wi-Fi açık. Uygulama açık, durum "Bağlantı bekleniyor" olmalı (UNSUPPORTED ise bkz. D-1).
2. Telefon: hızlı ayarlar → DeX (veya Smart View) → listede cihaz adını seçin.
3. Hedefte davet/onay çıkarsa kabul edin. Durum sırası: Bağlantı bekleniyor → Bağlandı → Oturum müzakere → Akış sürüyor.
4. Sağ üstte çözünürlük/FPS görünmeli.

## D. Sorun giderme
| Belirti | Olası neden | Bakılacak |
|---|---|---|
| D-1: Cihaz listede **yok** | WFD IE yayınlanamıyor (en yaygın) | Log: `WFD IE ayarlanamadı` / `NoSuchMethodException` / `SecurityException`. Ayrıcalıklı kurulum gerekir. `adb shell dumpsys wifip2p` |
| Cihaz görünür ama bağlanmıyor | P2P onayı bekliyor, GO/IP sorunu | `adb logcat -s DexCaster WifiP2pService`; "Kaynak IP bulunamadı" ise ARP erişimi yok |
| Bağlanır, hemen kopar | RTSP M3/M4 uyuşmazlığı, keep-alive cevapsız | Log `<<`/`>>` satırlarını kaynağın beklediğiyle karşılaştırın; `capability()` değerlerini ayarlayın |
| SETUP reddedildi | Sunum URL'si / port uyuşmazlığı | `wfd_presentation_URL` ve client_port (1028) |
| **Siyah ekran**, durum "Akış sürüyor" | UDP paketleri gelmiyor, HDCP'li içerik, yanlış codec profili | `tcpdump`/Wireshark: UDP 1028 var mı; içerik DRM'li mi; ilk IDR kaçtı mı (kaynakta ekranı değiştirin) |
| Görüntü var, ses yok | Kaynak LPCM seçti | `wfd_audio_codecs` yalnızca AAC bildirir; Media3 TS+LPCM'i çözmez |
| Takılma/gecikme | Wi-Fi 2.4 GHz, tampon | 5 GHz P2P; `DefaultLoadControl` değerlerini düşürün; RTP yeniden sıralama eklenmemiştir |
| Çözünürlük beklenenden düşük | `wfd_video_formats` bitmask'ı | Kaynağın SET_PARAMETER'deki seçilen formatına bakın, maskeyi genişletin |

Faydalı komutlar:
- `adb logcat -s DexCaster:V WifiP2pService:V WifiDisplayController:V MediaCodec:V`
- Kök gerektirir: `tcpdump -i p2p-wlan0-0 -w /sdcard/wfd.pcap` → Wireshark'ta RTSP/RTP/mp2t
