# Lego Star Wars III (Android Port: ARM64 + ARMv7)

Port khusus **LEGO Star Wars III: The Clone Wars (PSP)** berbasis **Jetpack Compose + Material 3 + Libretro (`PPSSPP`)** dengan antarmuka Holonet Clone Wars yang otomatis menyesuaikan performa untuk **semua kelas perangkat**:
- **Di bawah Advan X1 (LOW — Entry-level / 32-bit / RAM ≤ 4 GB):** 1x PSP, Auto Frameskip, Skip Effects, Lazy Textures, Software Skinning, dan fallback OpenGL ES 2.0.
- **Setara Advan X1 (MID — Helio G100 / Mali-G57):** 1x PSP Buffered lancar (opsi 2x HD tersedia), Auto Frameskip, Lazy Textures, Matikan Efek Berat, dan pembacaan ISO cepat bebas FUSE.
- **Di atas Advan X1 (HIGH — Flagship Snapdragon / Dimensity):** 2x–3x HD, Cache ISO di RAM, tekstur halus, dan dukungan 16 KB page-size (Android 15/16).

## Fitur Utama
- **Kunci Khusus LEGO Star Wars III** — Memvalidasi header asli `UMD_DATA.BIN` / `PARAM.SFO` di file `.iso`, `.cso`, maupun `.pbp` (`ULUS-10531` / `ULES-01446`) dan otomatis memblokir game lain.
- **FPS Sistem 30 FPS Asli & Audio Anti-Gremesek Low-Delay** — Framerate asli **LEGO Star Wars III PSP (29.970 FPS)** terkunci 1.00× berbasis sampel audio PCM, dengan AAudio `LOW_LATENCY` (fallback aman), **Dynamic Rate Control (DRC)**, resampler **4-point Hermite**, ambang ring adaptif 30/60 Hz, auto-tuning XRun, dan `inflight_frames` rendah agar input & suara lebih responsif.
- **Kontrol Sentuh Clone Wars & Gamepad Lengkap** — Overlay *frosted-glass* cyan transparan, D-Pad 8 arah, trigger `L`/`R`, deteksi Bluetooth/USB Gamepad real-time, Live Gamepad Tester (termasuk bar L2/R2 & radar analog), slider transparansi/ukuran, dan fitur reset.
- **Custom Driver & Save Data Manager** — Info kompatibilitas GPU, pengelolaan save data `ULUS-10531` / `ULES-01446`, dan profil otomatis per perangkat.

## Hasil Build GitHub Actions (Pilih Sesuai HP)
Workflow **Build Lego Star Wars III APK** berjalan otomatis saat push ke `main`/`master` dan menghasilkan 3 artifact:
1. **`Lego Star Wars III (arm64-v8a)`** — Paling ringan untuk Advan X1 dan HP modern 64-bit.
2. **`Lego Star Wars III (armeabi-v7a)`** — Paling ringan untuk HP lama / 32-bit.
3. **`Lego Star Wars III (Universal)`** — Fallback untuk semua perangkat jika ragu memilih ABI.
