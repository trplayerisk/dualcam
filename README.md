# DualCam

İki Android cihaz arasında, aynı yerel Wi-Fi ağında, düşük gecikmeli WebRTC üzerinden
kamera akışı kuran bağımsız bir uygulama. **Xiaomi'nin MiuiCamera "Çoklu Kamera"**
menüsüne entegre olmaz veya onu taklit etmez — kendi arayüzü ve kendi protokolüyle çalışır.

- **Uzak Kamera** rolü → Honor Pad X9'a kurulur, kendi kamerasını yayınlar.
- **Ana Kamera / Monitör** rolü → Redmi Note 13 Pro 5G'ye kurulur, ağdaki Uzak Kamerayı
  bulur ve görüntüsünü büyük ekranda gösterir (kendi kamerası küçük pencerede).

Aynı APK her iki cihaza da kurulur; açılışta rolü seçersiniz.

## Nasıl Çalışır (özet)

1. Monitör, cihazda rastgele boş bir TCP portu açar ve bunu yerel ağda
   **NSD / mDNS** (`_dualcam._tcp.`) ile `DualCam-<cihaz adı>` ismiyle duyurur.
2. Uzak Kamera aynı servis tipini arar, bulduğu ilk Monitörü çözümler (host:port)
   ve düz bir TCP soketiyle bağlanır.
3. Bu soket üzerinden, satır satır JSON mesajlarla (offer/answer/ICE) **elle
   signaling** yapılır — harici bir sinyal sunucusuna veya internete ihtiyaç yoktur.
4. STUN/TURN sunucusu tanımlı değildir: iki cihaz aynı Wi-Fi'de olduğu için WebRTC'nin
   topladığı yerel (host) ICE adayları bağlantı kurmaya yeter, bu da gecikmeyi azaltır.
5. Bağlantı kurulunca video (ve ses) doğrudan P2P olarak akar.

## Android Studio'da Açma

1. Bu klasörü (`DualCam/`) Android Studio ile **"Open"** ile açın.
2. İlk açılışta Gradle senkronizasyonu "wrapper jar" isteyebilir; Android Studio
   bunu otomatik indirir. Olmazsa: `File ▸ Sync Project with Gradle Files`.
3. Gerekliyse `Tools ▸ SDK Manager` üzerinden **Android 14 (API 34)** SDK'sını kurun.
4. Her iki cihazı da **aynı Wi-Fi ağına** bağlayın (misafir ağı/AP izolasyonu kapalı olmalı).
5. Uygulamayı önce Honor Pad X9'a, sonra Redmi'ye kurun (veya tam tersi, sıra önemli değil).
6. Redmi'de **"Ana Kamera / Monitör"**, Honor Pad'de **"Uzak Kamera"** rolünü seçin.
   Birkaç saniye içinde Redmi ekranında Honor Pad'in görüntüsü belirmeli.

## GitHub Üzerinden Derleme (Android Studio Gerekmeden)

Projede `.github/workflows/android-build.yml` adında hazır bir **GitHub Actions**
iş akışı var. Bu, her `push`'ta (veya elle tetiklediğinizde) temiz bir Ubuntu
makinede JDK 17 + Android SDK + Gradle 8.7 kurup `assembleDebug` çalıştırır ve
sonucu indirilebilir bir **APK artifact**'ı olarak yayınlar — yerel makinenizde
Android Studio'ya hiç gerek kalmaz.

**Adımlar:**

1. GitHub'da boş bir repo oluşturun (ör. `dualcam`).
2. Bu klasörün içeriğini o repoya gönderin:
   ```bash
   cd DualCam
   git init
   git add .
   git commit -m "DualCam: WebRTC yerel ağ çoklu kamera"
   git branch -M main
   git remote add origin https://github.com/<kullanici-adiniz>/dualcam.git
   git push -u origin main
   ```
3. GitHub'da repo sayfasında **Actions** sekmesine gidin; `Android Build` iş
   akışının otomatik başladığını göreceksiniz (birkaç dakika sürer).
4. İş tamamlanınca o çalıştırmanın sayfasının altında **Artifacts** bölümünde
   `DualCam-debug-apk` adlı dosyayı indirin, içinden çıkan `app-debug.apk`'yi
   her iki cihaza (Honor Pad X9 ve Redmi Note 13 Pro 5G) `adb install` ile veya
   dosyayı telefona/tablete kopyalayıp doğrudan kurarak yükleyin.
   (Kurulumdan önce cihazlarda "Bilinmeyen kaynaklardan kurulum" iznini açmanız
   gerekebilir.)
5. Kod üzerinde değişiklik yapıp tekrar `git push` yaptığınızda iş akışı yeniden
   çalışır ve güncel APK'yı üretir.

> Not: `gradlew` / `gradlew.bat` betikleri ve `gradle-wrapper.jar` ikili dosyası bu
> pakette yok, çünkü bu ortamda Gradle dağıtımını indirecek ağ erişimi
> bulunmuyordu. GitHub Actions iş akışı buna ihtiyaç duymadan doğrudan
> `gradle` komutunu kullanıyor. Yerel makinenizde Android Studio ile açarsanız,
> Android Studio wrapper'ı sizin için otomatik tamamlar; Android Studio
> kullanmadan yerelde terminalden derlemek isterseniz önce bir kez
> `gradle wrapper --gradle-version 8.7` çalıştırarak eksik dosyaları
> oluşturmanız yeterli (sisteminizde Gradle kurulu olmalı).

## Bilinen Pratik Notlar

- **Pil optimizasyonu:** MIUI ve Magic UI, arka planda/ekran kilitliyken kamera ve ağ
  kullanan uygulamaları agresifçe kısıtlayabilir. Her iki cihazda da bu uygulama için
  "Otomatik başlatma"ya izin verin ve pil optimizasyonundan muaf tutun; aksi halde
  akış sık sık kopabilir.
- **Güvenlik duvarı/AP izolasyonu:** Bazı ev yönlendiricilerinde "AP isolation" veya
  "misafir ağı" özelliği aynı ağdaki cihazların birbirini görmesini engeller; bu
  özelliği kapatmanız gerekebilir.
- **Ses:** Varsayılan olarak her iki taraf da mikrofon akışı ekler; sadece görüntü
  istiyorsanız `WebRtcClient.startLocalCapture` içindeki ses parçası oluşturma
  kısmını kaldırabilirsiniz.
- **Kamera yönü:** Uzak Kamera varsayılan olarak arka kamerayı kullanır (ekrandaki
  ⟲ düğmesiyle öne/arkaya geçebilirsiniz); Monitör önizlemesi için ön kamera kullanılır.
- Bu proje, bir önceki istekte belirtilen **MiuiCamera.apk'nin kendi arayüzüne/protokolüne
  sızma veya onun kimlik doğrulamasını atlatma** girişimi içermez; tamamen bağımsız,
  kendi arayüzüyle çalışan bir uygulamadır.
