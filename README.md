# DexCaster

> **Unofficial wireless display / Miracast sink receiver compatible with Samsung DeX.**
> Samsung ile resmi bir bağı yoktur; resmi uygulama değildir. "Samsung" ve "DeX" ilgili sahiplerinin markalarıdır.

Sunucusuz çalışır: keşif ve görüntü/ses akışı yalnızca yerel Wi-Fi Direct / Wi-Fi üzerinden cihazlar arasında gider.
GitHub Actions yalnızca APK derleme/paketleme içindir; canlı akış asla oradan geçmez.

**Önemli sınırlama:** Standart (sistem imzasız) bir kurulumda Android, uygulamaların Wi-Fi Display *sink*
olarak görünmesine izin vermez. Ayrıntılar: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).
Test ve hata ayıklama: [docs/TESTING.md](docs/TESTING.md).

HDCP/DRM korumalı içerik desteklenmez ve aşılmaya çalışılmaz.

## Derleme
- GitHub: `main`'e push → Actions → artifact `DexCaster-debug-apk`; `vX.Y.Z` etiketi → Release'e APK eklenir.
- Yerel: JDK 17 + Android SDK, ardından `gradle assembleDebug` (Gradle 8.9+; wrapper eklemek isterseniz `gradle wrapper`).

## Lisans
Kod bu projeye özgüdür; bağımlılıklar: AndroidX (Apache-2.0), Media3 (Apache-2.0), kotlinx.coroutines (Apache-2.0).
Kendi lisansınızı (ör. MIT/Apache-2.0) ekleyin.

