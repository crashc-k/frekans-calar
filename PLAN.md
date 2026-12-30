# Frekans Çalar - plan

Masaüstü Frekans Dönüştürücü'nün mobil kardeşi. Asıl iş **frekans çevirme**;
müzik çalar bunun etrafındadır. Arayüz Türkçe. Sağlık iddiası yok.

## Özellikler

- Çevirme (çalarken): 432 (A4) ve 174/285/396/417/528/639/741/852/963
  (en yakın notaya oturtulur; nota ve karşılık gelen A4 gösterilir), özel Hz,
  kaynak A4, akort algılama, kanıt bilgi kutusu.
- Modlar: "En temiz" (hız+perde birlikte, süre değişir), "Süre aynı", kapalı.
- Dosyaya çevirip kaydetme (tek ve toplu, kırpılmasız).
- Fade, ses eşitleme, A/B önizleme, binaural/izokronik üretici, arka plan sesi.
- Çalar: yerel dosyalar, Google Drive klasörü/listesi, otomatik çalma listesi,
  kuyruk, karıştır/tekrarla, arama, albüm/sanatçı/klasör, favoriler, listeler,
  uyku zamanlayıcı, ekolayzer, arka plan/bildirim/kilit ekranı/kulaklık tuşu.

## Checkpoint'ler (her biri telefonda denenen APK + kullanıcı onayı)

| CP | İçerik |
|----|--------|
| 1 | Yerel çalma, arka plan/bildirim, gerçek zamanlı 432 "En temiz" (v0.1.0) |
| 2 | **Çevir sekmesi**: dosya seç (ses/video, çoklu), hazır ayarlar + özel Hz + kaynak A4, En temiz / Süre aynı, AAC/MP3/FLAC/WAV, kırpılmasız, Çevrilenler, anlık frekans seçici (v0.2.0) |
| 3 | Arama, albüm/sanatçı/klasör, kuyruk, karıştır/tekrarla, favoriler, listeler, otomatik liste |
| 4 | Google Drive'dan doğrudan çalma |
| 5 | Akort algılama, fade, ses eşitleme, ekolayzer, uyku zamanlayıcı |
| 6 | Binaural/izokronik üretici, arka plan sesi, A/B önizleme, anlık özel Hz |

## Ses kalitesi

- **En temiz (CP1, yapıldı):** Media3'ün Sonic işlemcisi kullanılmaz. Kendi
  `AudioProcessor`'ümüz: Kaiser pencereli sinc, çok fazlı, saf Kotlin, 256
  katsayı. 432/440 = 54/55 tam kesir olduğundan fazlar arası ara değerleme yok.
  Çıkış 32 bit float.
- JVM testi ölçümü (440 Hz, 44,1 kHz): 432,0000 Hz; float girişte kalan
  -144 dB; 16 bit girişte -92 dB (kaynağın kendisi de -92 dB: sınır 16 bit
  nicemleme). 20 kHz'e kadar seviye sapması < 0,01 dB.
- Sınırlar: anlık çalmada 24 bit kaynak 16 bite iner (dosyaya çevirmede
  inmez); Android karıştırıcısı/donanım örnekleme hızını ayrıca dönüştürebilir.
- Kesir olmayan oranlar (528, 963...) için 2048 fazlı ara değerlemeli tablo.
- **Süre aynı:** Signalsmith Stretch (MIT), NDK ile; yalnız dosyaya çevirmede.
  Rubber Band kullanılmadı: GPL, tüm deponun lisansını GPL yapardı.

## Dosyaya çevirme (CP2)

- Varsayılan: **AAC-LC M4A 256 kbps** (Android MediaCodec). Seçenekler: AAC
  192/320, **MP3 320 kbps** CBR (LAME, LGPL; ayrı `libmp3lame.so` olarak
  dinamik bağlanır; kaynak ve lisans depoda ve uygulamada), FLAC 24 bit.
  WAV gelişmiş ayarda. FLAC ve WAV yazıcıları uygulamanın kendi kodudur.
- 44,1/48 kHz korunur; kayıplı biçimlerde diğer hızlar 44,1/48'e dönüştürülür.
- Kırpılma: kayıpsızda tepe -0,1 dBFS, kayıplıda -1 dBFS (kodlayıcı taşma
  payı); kayıplı çıktı geri çözülüp ölçülür, tepe tam ölçeğe değerse kısılıp
  yeniden kodlanır. Kare sayısı ve kanal/hız doğrulanmadan başarı yazılmaz.
- AAC 16 bite TPDF dither ile verilir. M4A'da kodlayıcı gecikmesi bilgisi
  (kesintisiz çalma) yazılmaz. Kapak resmi taşınmaz.
- Çıktı: seçilen klasör, yoksa `Music/Frekans`; `_432Hz` eki; üstüne yazmaz.
- minSdk değişmedi (26). NDK 28.2, CMake 3.31.6.

## Teknoloji ve karar

Kotlin, Jetpack Compose, Media3 (ExoPlayer + MediaSessionService), Room
(CP3'ten itibaren), ekolayzer için `android.media.audiofx`. minSdk 26,
compileSdk 37. Yerelde geliştirilir; GitHub Actions derler ve `v*`
etiketinde imzalı APK'yı Releases'e koyar.

Depo lisansı: öneri MIT (bağımlılıklar uygun); LICENSE dosyası onaydan sonra.

## Kullanıcının yapacakları (CP4 öncesi, Google Drive)

1. https://console.cloud.google.com/auth/clients adresini aç (proje yoksa
   oluştur, Drive API'yi etkinleştir, onay ekranında kendini "test
   kullanıcısı" ekle).
2. Son adım: **Create client** > tür **Android** > paket adı
   `io.github.frekanscalar` > SHA-1
   `49:C1:E1:E6:08:55:A5:98:3E:F9:14:8B:14:00:60:7A:9D:47:26:96`
   (Releases'teki APK'nın imzası).

Kapsam, dürüstçe:

- `drive.file` (en dar): uygulama yalnız kendi oluşturduğu ya da kullanıcının
  tek tek açtığı/seçtiği dosyaları görür. Bir klasörün bütün içeriğini okumaya
  yetmez.
- `drive.readonly`: klasörü/listeyi okumak için gereken. **Kısıtlı** kapsamdır:
  doğrulanmamış uygulamada uyarı ekranı çıkar, yalnız eklenen test
  kullanıcıları (en çok 100) kullanabilir, izin belli aralıklarla yeniden
  istenebilir. Herkese açık dağıtım Google doğrulaması (ve güvenlik
  değerlendirmesi) ister.
- Öneri: kişisel kullanım için `drive.readonly` + test kullanıcısı.
