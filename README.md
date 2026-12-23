# Aura Experience

Aplikasi Android (Kotlin, Jetpack Compose) dengan tampilan bergaya iPhone: galeri dengan Live Photo, launcher, lock screen, Control Center, Dynamic Island, dan setelan. Aset, ikon, dan wallpaper dibuat sendiri. Tidak berafiliasi dengan Apple.

Perlu Android 10 atau lebih baru.

## Membuat APK dari HP (GitHub Actions)

Gunakan github.com di browser (aktifkan "Situs desktop" jika tombol tidak muncul).

1. Buat repository baru, pilih **Add a README file**.
2. Ketuk **Add file > Upload files**, unggah `aura-experience.zip` (tidak perlu diekstrak), lalu **Commit changes**.
3. Ketuk **Add file > Create new file**. Beri nama `.github/workflows/build.yml`, tempel isi file `build.yml`, lalu **Commit changes**.
4. Buka tab **Actions**, tunggu "Build APK" selesai (biasanya beberapa menit).
5. Buka hasil build, unduh **aura-apk** di bagian Artifacts, ekstrak, lalu pasang `app-debug.apk`.

Jika build gagal (tanda merah), buka hasil build itu dan salin bagian **Error build** untuk diperbaiki.

Jika mengunggah versi baru, hapus zip lama atau pakai nama file yang sama. Jika zip diperbarui, `build.yml` tidak perlu dibuat ulang.

### Dengan Android Studio

Ekstrak zip, buka foldernya, tunggu sinkronisasi Gradle, lalu **Run**. Atau lewat terminal: `./gradlew assembleDebug`.

### APK release (opsional)

Tambahkan secrets di **Settings > Secrets and variables > Actions**: `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`. Buat keystore sendiri dengan `keytool -genkeypair -v -keystore release.jks -keyalg RSA -keysize 2048 -validity 10000 -alias aura`.

`app/debug.keystore` adalah kunci uji (sandi `android`) agar APK baru bisa menimpa yang lama. Jangan dipakai untuk rilis publik.

## Setelah dipasang

Ada dua ikon: **Aura Foto** dan **Aura Setelan**. Buka Aura Setelan > **Izin dan Penyiapan**, lalu aktifkan yang diperlukan:

| Izin | Untuk |
|---|---|
| Foto dan video | Galeri |
| Home App | Launcher |
| Layanan overlay (Aksesibilitas) | Dynamic Island, Control Center, lock screen |
| Akses notifikasi | Notifikasi, musik, panggilan |
| Ubah setelan sistem | Kecerahan dan kunci rotasi |
| Jangan Ganggu | Fokus dan Jangan Ganggu |
| Kalender | Widget acara |

**Android 13+:** jika Aksesibilitas atau Akses notifikasi abu-abu, buka Info aplikasi > menu ⋮ > **Izinkan setelan terbatas**, lalu coba lagi.

**Xiaomi, Oppo, Vivo, Realme:** izinkan juga "tampil di lock screen", "pop-up saat di latar belakang", dan autostart. Matikan pembatasan baterai untuk Aura.

## Cara pakai singkat

- **Layar utama:** tekan lama ikon untuk menu, pilih "Edit Layar Utama" untuk memindahkan. Jatuhkan ikon di atas ikon lain untuk membuat folder, atau ke tepi layar untuk pindah halaman.
- **Spotlight:** geser ke bawah di layar utama.
- **Control Center:** geser ke bawah dari kanan atas.
- **Dynamic Island:** ketuk untuk membuka notifikasi atau aplikasi musiknya, tekan lama untuk memperluas.
- **Live Photo:** tekan dan tahan fotonya.
- **Timer di Dynamic Island:** dimulai dari Control Center.

## Batasan Android (jujur)

- Lock screen Aura adalah lapisan tambahan. PIN, pola, dan sidik jari Android tetap berlaku.
- Wi-Fi, Bluetooth, data seluler, mode pesawat, dan hemat baterai tidak bisa diubah aplikasi biasa; Aura membuka panel sistemnya.
- Status bar dan panel notifikasi asli tidak diganti.
- Tombol Gelap hanya mengubah tema Aura; tekan lama untuk setelan layar sistem.
- Rekam layar hanya video, tanpa suara.
- Dynamic Island hanya menampilkan timer dan rekaman yang dimulai dari Aura. Koneksi Bluetooth yang tampil hanya perangkat audio.
- Tombol panggilan mengikuti tombol pada notifikasi aplikasi telepon.
- Efek depth: wallpaper bergerak mengikuti kemiringan, dan objek depan berasal dari PNG transparan pilihanmu (tidak dipotong otomatis).
- Blur butuh Android 12+.
- Live Photo hanya bergerak jika filenya punya data gerak (Motion Photo, atau pasangan foto dan video bernama sama). Foto biasa tidak dianimasikan.
- "Selfie" bergantung pada metadata atau nama folder.
- Di Android 10, hapus foto masuk ke "Baru Dihapus" milik Aura; di Android 11+ memakai tempat sampah sistem.

## Privasi

Foto tidak pernah dikirim ke mana pun. Satu-satunya akses internet adalah cuaca (Open-Meteo), yang hanya mengirim nama kota yang kamu isi (lalu koordinat kota itu). Layanan aksesibilitas tidak membaca isi layar.

## Struktur

```
app/src/main/java/id/aura/experience/
  data/      DataStore, Room, baterai, kalender, cuaca
  gallery/   MediaStore, Live Photo, penampil, editor
  launcher/  layar utama, App Library, Spotlight, widget
  system/    overlay, Dynamic Island, Control Center, notifikasi, rekam layar
  lock/      lock screen
  settings/  halaman setelan
  ui/        tema dan komponen bersama
```
