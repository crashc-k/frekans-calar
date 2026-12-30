# Frekans Çalar

Telefondaki müziği 432 Hz akorduyla çalan Android uygulaması (Android 8.0+).

## Kurulum

[Releases](../../releases/latest) sayfasından APK'yı indirip telefonda açın
(bilinmeyen kaynaktan kurulum izni istenir).

## Şu an neler var

- **Çevir:** ses ya da video dosyalarını seçip 432 / 174 ... 963 / özel Hz'e
  çevirir, yeni dosya olarak kaydeder (AAC M4A, MP3 320, FLAC, WAV).
  "En temiz" (hız+perde) ya da "Süre aynı" (yalnız perde). Kırpılmasız.
- **Çevrilenler:** çevirdiğiniz dosyaları dinleyin.
- **Müzik:** telefondaki şarkıları, dosyayı değiştirmeden seçtiğiniz frekansta
  çalar. Arka plan, bildirim, kilit ekranı ve kulaklık tuşları.

Sonraki adımlar: [PLAN.md](PLAN.md).

Bu uygulama sağlık iddiasında bulunmaz.

## Derleme

    ./gradlew testDebugUnitTest assembleDebug

JDK 21, Android SDK (platform 37), NDK 28.2.13676358 ve CMake 3.31.6 gerekir.

## Üçüncü taraf

- LAME 3.100 (LGPL): `app/src/main/cpp/third_party/lame`, dinamik bağlanır.
- Signalsmith Stretch 1.3.2 ve Linear 0.6.6 (MIT).
