# Memecoin Bot (Android)

Gate.io'daki memecoinleri telefonda takip edip otomatik alıp satan Android uygulaması. Python sürümündeki mantığın aynısı Kotlin ile yazıldı: 1 dakikalık mum analizi, 0–100 puan, en fazla 5 pozisyon, Binance/OKX/Bybit/MEXC/KuCoin karşılaştırması, telefon içinde SQLite veritabanı.

> ⚠️ Yatırım tavsiyesi değildir, kâr garantisi yoktur. Önce **sanal modda** deneyin.

## APK nasıl alınır (bilgisayar gerekmez)

1. GitHub'da yeni bir **private** repo açın ve bu klasördeki tüm dosyaları yükleyin (`.github` klasörü dahil).
2. Yükleme bitince GitHub **Actions** sekmesinde "APK Derle" otomatik başlar (~5 dk).
3. Bitince repo sayfasında **Releases → MemecoinBot.apk** dosyasını telefondan indirin.
4. Kurarken "bilinmeyen kaynaklardan yükleme" izni isteyecek; izin verin.

Android Studio ile de açıp ▶ ile derleyebilirsiniz.

## Kullanım

- **Sanal mod:** API anahtarı gerekmez, "GERÇEK işlem" kutusu kapalıyken BAŞLAT'a basın.
- **Gerçek mod:** Gate.io → API Management → yalnızca **Spot Trade** izni, **Withdraw kapalı**, mümkünse IP kısıtlaması. Key/Secret'ı uygulamaya girin (telefonda Android Keystore ile şifreli saklanır).
- **"Pil optimizasyonunu kapat"** butonuna basın; yoksa Android arka planda botu durdurabilir. Xiaomi/Huawei/Samsung'da ayrıca uygulama ayarlarından "arka planda çalışmaya izin ver / otomatik başlat" açın.
- Bot ön plan servisi olarak çalışır; bildirimden durdurabilirsiniz. Telefon internetsiz kalırsa döngü hata yazar ve yeniden dener.

## Kod yapısı

- `core/` — Android'den bağımsız: `Exchanges.kt` (Gate.io v4 imzalı API + diğer borsalar), `Analysis.kt` (EMA, RSI, hacim, mum formasyonları), `Engine.kt` (tarama, risk, alım-satım)
- `BotService.kt` — arka plan servisi, `MainActivity.kt` — ekran, `SqliteStore.kt` — veritabanı

Varsayılanlar: kâr al %3, zarar kes %1.8, iz süren stop %1.2 (%1.5 kârdan sonra), en uzun 45 dk, günlük zarar limiti bütçenin %10'u. Detaylı ayarlar `core/Models.kt` → `Config`.
