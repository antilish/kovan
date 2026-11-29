# KOVAN Android worker

Android 7.0 (API 24) ve üstü telefon/tabletleri KOVAN kümesine ekleyen uygulama.
Tarayıcı sayfasından farkı: ön plan servisi olarak çalışır, ekran kapalıyken de
görev alabilir ve gerçek pil, şarj ve sıcaklık bilgisini scheduler'a bildirir.

## APK'yı edinme (Android Studio gerekmez)

1. Bu projeyi GitHub'a gönder (`android/` klasörüyle birlikte).
2. GitHub'da **Actions** sekmesini aç, **Android APK** iş akışını seç ve
   **Run workflow** de. Kendiliğinden de her `android/` değişikliğinde çalışır.
3. İş bitince sayfanın altındaki **Artifacts** bölümünden
   `kovan-worker-debug-apk`'yı indir, zip'ten `app-debug.apk` çıkar.
4. APK'yı telefona gönder, aç ve “bilinmeyen kaynaklardan yüklemeye” izin ver.

Android Studio ile derlemek istersen `android/` klasörünü Studio'da aç ve
**Run** de. Komut satırından: `cd android && gradle assembleDebug`
(Gradle 8.7 ve JDK 17 gerekir; `gradlew` dosyası bu depoda yok).

## Alternatif: APK'sız, Termux ile

APK kurmak veya derlemek istemezsen `termux/kovan_worker.py` dosyasını Termux
(F-Droid sürümü) içinde çalıştırabilirsin. Yalnızca Python standart
kütüphanesini kullanır:

```bash
pkg install python termux-api   # termux-api uygulamasını da kur (pil/sıcaklık için)
python kovan_worker.py --url http://192.168.1.20:8000 --code ABCD-EFGH
```

İlk eşleşmeden sonra token `~/.kovan_worker.json` dosyasına (yalnızca kullanıcıya
okunur) yazılır; sonraki çalıştırmalarda `python kovan_worker.py` yeter. Uyku
kilidi için `termux-wake-lock` çağrılır. Bu betik masaüstü Linux'ta gerçek bir
controller'a karşı denendi; Termux'ta ve gerçek telefonda denenmedi. Termux
sürümü pil/şarj kurallarını uygulamaz; yalnızca bilgi olarak bildirir.

## Kullanım

1. Bilgisayarda KOVAN arayüzünü aç: **Cihaz bağla > Ağ erişimini aç**.
2. Telefon aynı Wi-Fi'de olsun. QR kodu **telefonun kamerasıyla** okut ve
   **KOVAN ile aç** seçeneğini seç. Adres ve kod otomatik dolar ve uygulama
   bağlanır. (Seçenek çıkmazsa uygulamayı aç, adresi ve kodu elle yaz.)
3. Telefon bilgisayardaki **Panel**'de görünür.

Güvenlik: Kayıt token'ı telefona gönderilmez; yalnızca 5 dakika geçerli, tek
kullanımlık eşleştirme kodu kullanılır. Telefon cihaz token'ını uygulamaya özel
depoda tutar (yedeklemeye dahil değil).

## Davranış

- **Yalnızca şarjdayken çalış** (varsayılan açık): şarjda değilken görev almaz
  ve uyku kilidini bırakır.
- Pil sıcaklığı 45 °C ve üstündeyse veya pil %15'in altındaysa (şarjda değilse)
  duraklar. Sıcaklık değeri scheduler'a da bildirilir; sıcak cihaza ağır iş verilmez.
- Görevler: `pi_monte_carlo`, `prime_count`. Dosya görevleri telefona gitmez.
- Android 8+ uygulamaların toplam CPU kullanımını okumasına izin vermediği için
  CPU değeri boş bildirilir; bu yüzden telefon **ağır** (heavy) görev almaz.
- Üretici kısıtları (Xiaomi, Huawei, Samsung gibi) arka plan uygulamalarını
  öldürebilir. Uygulamadaki **Pil optimizasyonunu kapat** düğmesiyle KOVAN'ı
  listeden “kısıtlama yok” yap. Bildirim izni vermezsen servis çalışır ama
  bildirim görünmez.
- Controller ile iletişim ev ağında şifresiz HTTP'dir (`usesCleartextTraffic`).
  Yalnızca güvenilir ağda kullan.

## Doğrulama durumu (dürüst not)

- Tüm Kotlin kodu, Android 34 API taslaklarına (android.jar) karşı **derlendi**.
- Ağdan bağımsız çekirdek (JSON, bağlantı ayrıştırma, hesaplama, HTTP istemcisi,
  iş motoru) JVM'de **gerçek bir KOVAN controller'ına karşı çalıştırıldı**:
  eşleşme, tek kullanımlık kod, görev alma/gönderme, duraklatma. π hesabı
  tarayıcı sürümüyle bit düzeyinde aynı sonucu verir; asal sayma doğru çıkar.
- **APK derlenmedi ve gerçek bir Android cihazda çalıştırılmadı.** Gradle
  yapılandırması (AGP 8.5.2, Gradle 8.7, Kotlin 1.9.24) ve GitHub Actions iş
  akışı denenmedi; ilk derlemede küçük düzeltmeler gerekebilir. Hata çıkarsa
  Actions günlüğünü paylaş.
- Ekran kapalıyken uzun süreli çalışma, üretici pil kısıtları, Wi-Fi uyku
  davranışı ve bildirim akışı gerçek cihazda doğrulanmalıdır.
