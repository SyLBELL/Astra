# Panduan pengguna ASTRA

Panduan ini mengikuti label berbahasa Inggris di aplikasi Android. Mulai dari [panduan fitur](features.md) untuk langkah penggunaan. [Rencana screenshot](screenshot-plan.md) mencatat layar yang perlu diambil di Infinix.

## Mulai menggunakan

1. Buka ASTRA. Di layar Set up ASTRA, izinkan kamera untuk melanjutkan. Notifikasi, lokasi, dan akses baterai tanpa pembatasan bersifat opsional. Pengaturan baterai dibuka melalui dialog sistem. Akses dapat diperiksa lagi dari About → Permissions and battery.
2. Pada layar Camera, pilih parameter seperti Shutter atau ISO. Geser pengatur atau gunakan tombol minus dan plus.
3. Pilih RAW atau JPEG jika tersedia. Tekan shutter untuk memulai hitung mundur 10 detik. Tekan shutter lagi untuk membatalkan.
4. Buka Gallery untuk melihat hasil. Pilih Camera untuk kembali.

Pilihan kamera bergantung pada kemampuan perangkat. Untuk sesi panjang, periksa ruang penyimpanan, baterai dan suhu terlebih dahulu.

## Peta fitur

| Layar atau fitur | Panduan | Sumber kode |
|---|---|---|
| Camera dan kontrol | [Camera](features.md#camera) | CameraScreen.kt, CameraControlsDialog.kt |
| Grid, Peak, Stars, Level, Lock | [Overlay](features.md#overlay-dan-lock) | CameraScreen.kt |
| Focus dan Check | [Focus dan Check](features.md#focus-dan-check) | CameraScreen.kt, CameraViewModel.kt |
| Gallery | [Gallery](features.md#gallery) | GalleryScreen.kt |
| Long Expos | [Long Expos](features.md#long-expos) | AstroCaptureScreen.kt |
| Observatory | [Observatory](features.md#observatory) | ObservatoryScreen.kt |
| Startrail | [Startrail](features.md#startrail) | StartrailScreen.kt |
| Timelapse | [Timelapse](features.md#timelapse) | TimelapseScreen.kt |
| Stacking | [Stacking](features.md#stacking) | StackingScreen.kt |
| Sessions | [Sessions](features.md#sessions) | SessionScreen.kt |
| Hardware profile | [Hardware profile](features.md#hardware-profile) | ProbeScreen.kt |
| About | [About](features.md#about) | AboutScreen.kt |

Nama file sumber berada di app/src/main/java/com/astra/app/ui/ kecuali CameraViewModel.kt di direktori induknya. Panduan disusun dari kode saat ini. Screenshot dan verifikasi visual perangkat masih menunggu pengambilan gambar.
