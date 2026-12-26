## SanalDepo v1.1.0

`SanalDepo-1.1.0.jar` dosyasını eskisinin yerine koyup sunucuyu yeniden başlatın. Depolar ve `config.yml` aynen çalışır; yeni ayarlar dosyada yoksa varsayılanlarıyla kullanılır.

**Uyumluluk:** 1.16.5 – 1.21.x · Java 8+ (önceden 16+)

### Düzeltilen hatalar
- Sunucu çökerse depo yeni, envanter eski kalıyordu (dupe veya eşya kaybı). Artık ikisi birlikte kaydedilir
- Hatalı `config.yml` veya yanlış yazılmış veritabanı türü sessizce boş bir SQLite açıyordu; depolar silinmiş görünüyordu
- Veritabanı kapalıyken sunucu durursa son değişiklikler kayboluyordu; artık kurtarma dosyasına yazılıp açılışta geri işlenir
- Depoda imleçte eşya varken çıkınca (1.16'da her kapanışta) eşya yere düşüyordu; artık envantere döner
- Konsola her açılışta basılan SLF4J hataları
- `mesajlar.yml` / `config.yml` içinde eksik anahtar varsayılan yerine anahtar adını veya boş değer gösteriyordu
- Sahibi yeni çıkmış oyuncunun bir deposundan diğerine geçen yöneticinin deposu işlevsiz kalabiliyordu
- 64'ten büyük yığınlar 1.20.5+ sürümlerde kaydedilemiyordu
- Çoklu sunucuda giriş gecikmesi `/depo` yazarak atlanabiliyordu
- Yasaklı eşya shulker veya kese içinde depoya girebiliyordu
- Başka bir eklenti depoyu kapatınca menü yeniden açılıyordu (Paper)
- MySQL 8'de "Public Key Retrieval is not allowed" bağlantı hatası

### Optimizasyon
- Eşya kodlama, çözme ve sıkıştırma ana iş parçacığından alındı (girişte takılma yok)
- Değişmeyen depo hiç kopyalanmaz, kodlanmaz, yazılmaz
- Sunucudaki her sandık tıklamasında yapılan gereksiz blok kopyası kaldırıldı
- Menü arka planı ve doluluk sayıları her açılışta yeniden hesaplanmaz

### Temizlik
- İşe yaramayan `mysql.havuz-boyutu` ayarı ve kullanılmayan kodlar silindi
