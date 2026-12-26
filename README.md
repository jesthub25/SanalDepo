# SanalDepo

PlayerVaults mantığında, sanal sandık / depo eklentisi. Geliştirici: **Jestron**

- **Sürüm uyumu:** Spigot / Paper / Purpur **1.16.5 – 1.21.x** (Java 8+)
- **Veritabanı:** SQLite (varsayılan) veya MySQL / MariaDB
- **İndir:** [Releases](https://github.com/jesthub25/SanalDepo/releases) → `SanalDepo-x.y.z.jar` → `plugins/` klasörüne at

## Komutlar

| Komut | Açıklama | Yetki |
|---|---|---|
| `/depo` | Depo menüsünü açar | `sanaldepo.kullan` |
| `/depo <numara>` | Depoyu direkt açar | `sanaldepo.kullan` |
| `/depo <oyuncu>` | Oyuncunun depo menüsü (çevrimdışı da olur) | `sanaldepo.admin.gor` |
| `/depo <oyuncu> <numara>` | Oyuncunun deposunu açar | `sanaldepo.admin.gor` |
| `/depo yenile` | config.yml ve mesajlar.yml yeniden yüklenir | `sanaldepo.admin.yenile` |
| `/depo yardim` | Yardım | – |

Takma ad: `/sanaldepo`

## Yetkiler

| Yetki | Varsayılan | Açıklama |
|---|---|---|
| `sanaldepo.kullan` | herkes | Kendi depolarını kullanma |
| `sanaldepo.depo.<sayı>` | – | O sayı kadar depo hakkı (en yükseği geçerli), ör. `sanaldepo.depo.5` |
| `sanaldepo.admin.gor` | op | Başkasının depolarını görme (salt okunur) |
| `sanaldepo.admin.duzenle` | op | Başkasının deposuna eşya koyma / alma |
| `sanaldepo.admin.yenile` | op | `/depo yenile` |
| `sanaldepo.bypass.creative` | op | Yaratıcı modda kullanabilme |
| `sanaldepo.bypass.dunya` | op | Engelli dünyalarda kullanabilme |
| `sanaldepo.bypass.bekleme` | op | Açma bekleme süresine takılmama |
| `sanaldepo.bypass.yasakli` | op | Yasaklı eşyaları koyabilme |
| `sanaldepo.admin` | op | Yukarıdaki tüm yönetici yetkileri |

### Depo hakkı nasıl hesaplanır?
1. `sanaldepo.depo.28` … `sanaldepo.depo.1` arasında oyuncunun sahip olduğu **en yüksek** sayı alınır.
2. Hiçbiri yoksa `depo.varsayilan-hak` kullanılır.
3. Sonuç **asla** `depo.maksimum-hak` değerini geçemez — **OP olsa bile**. Bu değer en fazla 28'dir (54'lük menünün kenarlar hariç iç slot sayısı).
4. `op-maksimum-alir: false` yapılırsa OP'ler de sadece kendilerine açıkça verilen `sanaldepo.depo.<sayı>` kadar depo kullanır.

LuckPerms örneği:
```
/lp group vip permission set sanaldepo.depo.3
/lp group mvp permission set sanaldepo.depo.6
```

## Menü

- 54 slot: dama desenli cam kenarlar, farklı renkli köşeler
- Ortada (7x4 = 28 slot) `1, 2, 3 …` diye sıralı sandık simgeleri; simgenin adedi depo numarasını gösterir
- Hakkın olan depolar sandık, olmayanlar kilitli simge (veya `goster: false` ile hiç görünmez)
- Her sandıkta doluluk: `12/54 (22%)` ve renkli doluluk çubuğu
- Alt ortada oyuncu kafası ile bilgi (hak, toplam dolu slot); yönetici görünümünde UUID, çevrimiçi durumu, kayıtlı depo sayısı
- Menüden açılan depo kapatılınca menüye geri dönülür (`kapaninca-menuye-don`)

Tüm başlıklar, malzemeler, isimler, lore satırları ve sesler `config.yml`'den değiştirilebilir. HEX renk desteklenir: `&#FFAA00`.

**Yer tutucular** — menü depo simgesi: `%no% %dolu% %bos% %boyut% %yuzde% %bar% %oyuncu%` · bilgi simgesi: `%oyuncu% %uuid% %durum% %hak% %maks% %kayitli% %toplam%`

## Veritabanı ve performans

- Oyuncunun depoları girişte **tek sorguda** arka planda yüklenir ve çözülür; `/depo` anında açılır.
- Veritabanı, sıkıştırma ve eşya kodlama/çözme **tek IO iş parçacığında sırayla** yapılır: ana iş parçacığı beklemez ve "çıkışta kaydet → hızlı tekrar girişte yükle" sırası her zaman doğrudur.
- Depo sadece **içeriği değiştiyse** kopyalanır ve yazılır; bakıp kapatmak hiçbir iş üretmez. Boş depolar için satır tutulmaz.
- Paper'da Paper'ın kendi eşya formatı (sürüm yükseltmelerinde en güvenlisi), Spigot'ta Bukkit formatı kullanılır. v1.0.0 kayıtları olduğu gibi okunur.
- SQLite: WAL modu. MySQL: HikariCP.
- Çıkan oyuncu, kaydı biter bitmez bellekten atılır.

Tablolar (`tablo-oneki` = `sanaldepo_`):
```
sanaldepo_vaults  (uuid, vault, data, updated)   PRIMARY KEY (uuid, vault)
sanaldepo_players (uuid, name, name_lower, last_seen)  -- çevrimdışı oyuncu adı araması
```

### BungeeCord / Velocity (aynı MySQL, birden fazla sunucu)
`veritabani.tur: MYSQL` ve `yukleme-gecikmesi-tick: 40` yapın. Oyuncu sunucu değiştirdiğinde yeni sunucu, öncekinin kaydı bitsin diye bu süre kadar bekler. Bu modda, o an bu sunucuda olmayan oyuncuların depoları yöneticilere **salt okunur** açılır (oyuncu diğer sunucuda depoyu kullanıyor olabilir). Tek sunucuda `0` bırakın.

## Güvenlik / dupe koruması

- Aynı depo için **tek bir canlı envanter** vardır. Sahibi ve yöneticiler aynı anda açsa bile aynı envanteri görür; kopya oluşamaz.
- Envanter, son izleyici kapatana kadar asıl kaynaktır; kapanınca içerik kopyalanıp kaydedilir.
- Bellekten kopmuş (sahipsiz) bir envanterde tüm tıklamalar iptal edilir ve ekran kapatılır.
- Menüden hiçbir eşya alınamaz.
- Depo değişince oyuncunun envanteri de diske kaydedilir (`oyuncu-verisini-kaydet`). Sunucu çökerse depo ile envanter aynı ana döner; eşya ne kopyalanır ne kaybolur.
- Depo açıkken çıkış, ölüm, `/stop` ve `/reload`: içerik kaydedilir, imleçteki eşya envantere döner.
- Veritabanı kesilirse depolar çalışmaya devam eder; yazılamayan depo `plugins/SanalDepo/kurtarma/` klasörüne konur, tekrar denenir, sunucu bu arada kapanırsa açılışta geri işlenir.
- Okunamayan depo **kilitlenir ve üzerine yazılmaz**; ayrıntı konsolda.
- Hatalı `config.yml` ile eklenti açılmaz (sessizce boş veritabanına geçmez); `/depo yenile` hatalı dosyada eski ayarları korur.
- Yasaklı eşyalar shulker kutusu ve kese içindeyken de konulamaz.
- Yaratıcı mod engeli; izleyici/yaratıcı moddaki yönetici başkasının deposunu sadece görür. Yönetici erişimi konsola yazılır.

## Testler

Her push'ta GitHub Actions gerçek Purpur sunucuları açar ve botlarla oynar (`test/sunucu-testi.js`): 1.16.5, 1.18.2 (SQLite ve MySQL), 1.20.1, 1.21.4 ve 1.21.11. Aynı depoya iki kişinin girmesi, `kill -9` ile çökme, MySQL kesintisi, bozuk veri ve v1.0.0'dan yükseltme dahildir. Testler geçmeden Release yayınlanmaz.

## Derleme

```
mvn package
```
Çıktı: `target/SanalDepo-<sürüm>.jar`. main dalına her push GitHub Actions ile derlenir ve pom.xml sürümüyle (`v<sürüm>`) Release olarak yayınlanır / güncellenir.
