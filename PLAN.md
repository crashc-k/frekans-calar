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
| 1 | Yerel çalma, arka plan/bildirim, gerçek zamanlı 432 "En temiz" (ölçümlü) |
| 2 | Tüm hazır ayarlar, özel Hz, kaynak A4, nota gösterimi, kanıt kutusu, "Süre aynı", 24 bit giriş yolu |
| 3 | Dosyaya çevirip kaydetme (aşağıdaki biçimler), toplu |
| 4 | Arama, albüm/sanatçı/klasör, kuyruk, karıştır/tekrarla, favoriler, listeler, otomatik liste |
| 5 | Google Drive'dan doğrudan çalma |
| 6 | Akort algılama, fade, ses eşitleme, ekolayzer, uyku zamanlayıcı |
| 7 | Binaural/izokronik üretici, arka plan sesi, A/B önizleme |

## Ses kalitesi

- **En temiz (CP1, yapıldı):** Media3'ün Sonic işlemcisi kullanılmaz. Kendi
  `AudioProcessor`'ümüz: Kaiser pencereli sinc, çok fazlı, saf Kotlin, 256
  katsayı. 432/440 = 54/55 tam kesir olduğundan fazlar arası ara değerleme yok.
  Çıkış 32 bit float.
- JVM testi ölçümü (440 Hz, 44,1 kHz): 432,0000 Hz; float girişte kalan
  -144 dB; 16 bit girişte -92 dB (kaynağın kendisi de -92 dB: sınır 16 bit
  nicemleme). 20 kHz'e kadar seviye sapması < 0,01 dB.
- Sınırlar: 24 bit kaynaklar şimdilik çalmadan önce 16 bite iner (CP2);
  Android karıştırıcısı/donanım örnekleme hızını ayrıca dönüştürebilir
  (uygulamanın denetimi dışında); ölçüm telefonda değil, JVM'dedir.
- **Süre aynı (CP2):** Signalsmith Stretch (MIT), NDK ile. Rubber Band
  kullanılmayacak: GPL, tüm deponun lisansını GPL yapardı.

## Dosyaya çevirme (CP3)

- Varsayılan: **AAC-LC M4A 256 kbps** (Android MediaCodec, tüm cihazlarda).
  Kaynak 44,1/48 kHz ise aynen korunur.
- Seçenekler: AAC 192/256/320, **MP3 320 kbps** (CBR, 44,1/48 kHz, ID3v2.3
  etiket), FLAC (kayıpsız). WAV yalnız gelişmiş ayarlarda.
- 320 kbps AAC'yi her cihazın kodlayıcısı vermeyebilir: cihazda sorulur,
  desteklenmiyorsa seçenek kapatılır.
- MP3 için Android'de yerleşik kodlayıcı yok: LAME (LGPL) NDK ile, ayrı
  `libmp3lame.so` olarak **dinamik** bağlanır; lisans metni ve kaynak
  bağlantısı uygulamaya ve README'ye eklenir.
- Kırpılma önleme kayıplı kodlamadan **sonra** da doğrulanır: çıktı çözülür,
  tepe ölçülür, gerekirse kısılıp yeniden kodlanır (tepe hedefi -0,1 dBFS).
- minSdk değişmez (26).

## Teknoloji ve karar

Kotlin, Jetpack Compose, Media3 (ExoPlayer + MediaSessionService), Room
(CP4'ten itibaren), ekolayzer için `android.media.audiofx`. minSdk 26,
compileSdk 37. Yerelde geliştirilir; GitHub Actions derler ve `v*`
etiketinde imzalı APK'yı Releases'e koyar.

Depo lisansı: öneri MIT (bağımlılıklar uygun); LICENSE dosyası onaydan sonra.

## Kullanıcının yapacakları (CP5 öncesi, Google Drive)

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
