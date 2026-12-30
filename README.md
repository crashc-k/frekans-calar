# Frekans Çalar

Telefondaki müziği 432 Hz akorduyla çalan Android uygulaması (Android 8.0+).

## Kurulum

[Releases](../../releases/latest) sayfasından APK'yı indirip telefonda açın
(bilinmeyen kaynaktan kurulum izni istenir).

## Şu an neler var

- Telefondaki ses dosyalarını listeler ve çalar.
- Arka planda çalma, bildirim, kilit ekranı ve kulaklık tuşları.
- 432 Hz "En temiz": hız ve perde birlikte 432/440 oranında, yüksek kaliteli
  sinc yeniden örnekleme ile. Süre yaklaşık %1,9 uzar.

Sonraki adımlar: [PLAN.md](PLAN.md).

Bu uygulama sağlık iddiasında bulunmaz.

## Derleme

    ./gradlew testDebugUnitTest assembleDebug

JDK 21 ve Android SDK (platform 37) gerekir.
