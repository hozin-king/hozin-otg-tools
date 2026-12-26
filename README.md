# Hozin OTG Tools

Alat servis dua HP lewat OTG, open source, kode sendiri dari nol.
HP ini jadi host, HP target disambung kabel USB OTG.

## Fitur

UI terpisah per bagian dalam tab yang bisa digeser: Info/Reboot,
Akun Xiaomi, UBL, Flash, Recovery, Terminal, Debloat, Sideload, Log.
Tiap bagian punya panel log sendiri yang bisa disalin; tab Log
menampung semua log. Tema glassmorphism ringan: kartu kaca tembus
cahaya di atas latar gelap, tanpa blur berat.

- Deteksi USB OTG mode ADB dan fastboot, izin USB
- Info perangkat, reboot sistem / recovery / bootloader
- Terminal ADB shell dan perintah fastboot manual
- Flash partisi fastboot, pasang recovery, boot image sekali, erase partisi
- Sideload recovery (PERCOBAAN)
- Debloat lewat ADB: daftar aplikasi sistem, nonaktifkan / copot / aktifkan paket pengguna 0
- Unlock Xiaomi memakai akun Xiaomi milik pengguna sendiri (PERCOBAAN):
  login di halaman resmi Xiaomi lewat WebView (sid=unlockApi), cookie sesi
  passToken/userId/deviceId diambil dari perangkat pengguna sendiri lalu
  disimpan terenkripsi AES-256-GCM di SQLite lokal, kunci di Android
  Keystore. Kata sandi tidak pernah dibaca/disimpan aplikasi. Token sesi
  bisa disalin sebagai HEX atau diimpor dari HP lain oleh pemilik akun
  sendiri — HEX itu setara kata sandi sesi, jangan dibagikan.
- Log tiap bagian bisa disalin dan dibersihkan

## Yang sengaja tidak ada

- Lisensi server / aktivasi berbayar
- Kendali remot dari server
- Kredensial pengguna ke server kami
- Kode, aset, atau nama aplikasi lain

## Bangun

Butuh Android SDK build-tools 34 dan JDK 17.

```sh
./build.sh
```

Hasil `HozinOTGTools-v1.2.0.apk` (sekitar 69 KB). Keystore dibuat lokal
saat build pertama dan tidak masuk repo.

## Status

v1.2.0 lulus build lokal, tanda tangan v2/v3, zipalign, audit dex.
Belum uji perangkat: sambungan OTG, ADB, fastboot, flash, sideload, dan
unlock Xiaomi vonisnya sesudah uji di HP nyata. Flash/erase bisa
menghapus data target — pakai dengan sadar.

Lisensi MIT.
