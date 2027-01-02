<div align="center">

<p>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/repo-hero-en-dark.svg" />
    <img src="assets/repo-hero-en-light.svg" width="100%" alt="Tempo DTBO · Ace 5 Pro DTBO Tweaker" />
  </picture>
</p>

<p><b>English · <a href="README_CN.md">简体中文</a></b></p>

<p>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/wing-inline-dark.svg" />
    <img src="assets/wing-inline-light.svg" width="18" height="14" alt="" />
  </picture>
  <b>Menghua Tempo Ecosystem · Offline Hardware Unlocker for OnePlus Ace 5 Pro (PKR110)</b>
</p>

<p>Menghua Tempo manages closed-loop runtime tuning; Tempo DTBO unlocks underlying hardware ceilings. Patch and flash DTBO offline on-device to unlock 5A PPS (~55W), third-party 7A UFCS, boosted SuperVOOC steps, and dual-mode refresh-rate overclocking (Standard ≤144 Hz daemon-free / Extended AD296 true physical 218 Hz). AVB-safe on unlocked bootloaders, built-in OTA payload extractor, bidirectional integration with Menghua Tempo, and 100% offline with zero network permissions.</p>

<p>
  <a href="https://github.com/Menghua-ovo/ace5pro-dtbo-tweaker/releases/latest"><img src="https://img.shields.io/github/v/release/Menghua-ovo/ace5pro-dtbo-tweaker?style=flat-square&logo=github&label=Release&color=0969da" alt="Latest Release" /></a>
  <a href="https://github.com/Menghua-ovo/ace5pro-dtbo-tweaker/releases"><img src="https://img.shields.io/github/downloads/Menghua-ovo/ace5pro-dtbo-tweaker/total?style=flat-square&logo=github&label=Downloads&color=2ea44f" alt="Total Downloads" /></a>
  <a href="https://github.com/Menghua-ovo/ace5pro-dtbo-tweaker/stargazers"><img src="https://img.shields.io/github/stars/Menghua-ovo/ace5pro-dtbo-tweaker?style=flat-square&logo=github&label=Stars&color=e3b341" alt="GitHub Stars" /></a>
  <a href="https://github.com/Menghua-ovo/ace5pro-dtbo-tweaker/blob/main/LICENSE"><img src="https://img.shields.io/github/license/Menghua-ovo/ace5pro-dtbo-tweaker?style=flat-square&label=License&color=6e7681" alt="License" /></a>
</p>

<p>
  <img src="https://img.shields.io/badge/Device-OnePlus%20Ace%205%20Pro-eb0028?style=flat-square&logo=oneplus&logoColor=white" alt="Device" />
  <img src="https://img.shields.io/badge/Platform-Android%20Root-3ddc84?style=flat-square&logo=android&logoColor=white" alt="Platform" />
  <img src="https://img.shields.io/badge/ColorOS-15%E2%80%9317-0969da?style=flat-square" alt="ColorOS 15-17" />
  <img src="https://img.shields.io/badge/Network-Offline%20Only-6e7681?style=flat-square" alt="Offline Only" />
</p>

<p>
  <a href="https://qm.qq.com/q/8QIkbbEARG"><img src="https://img.shields.io/badge/Project%20MHT%20QQ%20Group-1139289736-12B7F5?style=flat-square&logo=qq&logoColor=white" alt="QQ Group: Project MHT (1139289736)" /></a>
</p>

<p>
  <a href="#key-features">Features</a> ·
  <a href="#pairing-with-menghua-tempo">Pairing</a> ·
  <a href="#compatibility--requirements">Compatibility</a> ·
  <a href="#installation--usage">Usage</a> ·
  <a href="#technical-details--building">Technical &amp; Build</a> ·
  <a href="#related-projects--credits">Related &amp; Credits</a> ·
  <a href="https://github.com/Menghua-ovo/ace5pro-dtbo-tweaker/releases/latest">Download Latest</a>
</p>

<p>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/wing-divider-dark.svg" />
    <img src="assets/wing-divider-light.svg" width="100%" alt="" />
  </picture>
</p>

</div>

> [!CAUTION]
> **CRITICAL WARNING: NEVER relock your Bootloader after flashing a modified DTBO**, or AVB hash verification will brick the device. **This tool strictly targets OnePlus Ace 5 Pro (`PKR110`)** and is an optional advanced hardware unlocker (not required for daily Menghua Tempo usage). Device model and partition size are strictly verified before every flash/restore. Always restore stock DTBO or a full official firmware before considering relocking.

> [!IMPORTANT]
> **DTBO only raises static hardware ceilings—it does not provide dynamic closed-loop thermal or over-voltage protection.** Pair with [**Menghua Tempo (`Menghua-ovo/menghua-tempo`)**](https://github.com/Menghua-ovo/menghua-tempo) for runtime protection; when paired, keep DTBO thermal offset at `0°C` so Menghua Tempo manages closed-loop current and temperature control.

## Key Features

| Category | Feature | Range / Details | Mode |
| :--- | :--- | :--- | :--- |
| ⚡ Charging | PPS Current Limit | 3000 → **5000 mA** (~55W), OCP 4400 → 6400 | Toggleable |
| | UFCS Current Limit | 3000 → **7000 mA** (~7A), OCP 5400 → 7500 (third-party `third` path only) | Toggleable |
| | SuperVOOC Steps | 4.5A → **6.0A** (8 entries, preserves stock 3-zone thermal table) | Aggressive / Custom |
| | Segmented Current & Voltage | **4 SOC current segments** (0–75% / 75–85% / 85–90% / 90%+); CV 4200–4520 mV; cutoff 4400–4550 mV; SVC 3-step start 0.5–9.1A | Custom (clamped front & back) |
| | Thermal Threshold Offset | −4 to +4°C (shifts throttle thresholds without editing currents) | Custom |
| | Protocol Priority | Arbitrary reorder of `SVC / PD / PPS / UFCS` (default `SVC → PD → PPS → UFCS`) | Independent |
| | Strategy Presets | **Conservative / Default / Aggressive / Custom** | Default: Aggressive |
| 🖥️ Display | Dual-Mode Refresh-Rate OC | **Standard Mode (≤144 Hz daemon-free)** + **Extended AD296 Mode (true physical 218/223 Hz, hard-locked `A4≥0x4D` against ghosting)** | Optional |
| | AD296 Timing Engine | Slot 0 locked to `120Hz` (zero boot artifacting), native `60/90Hz` passthrough, auto `165/170Hz` FLL bridge modes, real-time SM8750 D-PHY v4 calculator, dual-slot `A4/A5` + full-brightness `PWM Mode 2` overrides + 18 `min-fps` zeroing | Auto in Extended Mode |
| | ADFR Switch Commands | Up to 8 modes in Standard Mode; auto-fills `high-precision 3..7` / `min-fps 2..7` indices and deduplicates `120Hz` | Auto in Standard Mode |
| | Quick Presets | Standard: 105%–130% scaling & common sets; Extended: 8-mode All-Round / 7-mode Lite / 185 Hz Sweet Spot / 165 Hz Balanced | Built-in |
| 📦 Sources | Device Partition | Direct read from `dtbo_a` / `dtbo_b` | Requires Root |
| | Local Image | Load local `dtbo.img` (64 MB OOM cap) | Rootless offline build |
| | OTA Package | Extracts `dtbo` from full OTA `payload.bin` or Zip64 `.zip` (>2 GB) with mandatory SHA-256 verification | Built-in dumper |
| 🛡️ Safety | AVB-Safe (No Disable-AVB) | Relocates `vbmeta` to `align_up(total, 4096)` and updates AVB footer | Automatic |
| | Pre-Flash Gate & Backup | Verifies `PKR110` + partition size; auto-backups to `Download/dtbo_backups/` | Automatic |
| | Post-Flash Readback | Reads back target partition and verifies full SHA-256 after flashing | Automatic |
| | A/B Slot Management | Target slot A or B for flashing/restoring; auto-cleans temp caches | Built-in |

## Pairing with Menghua Tempo

DTBO unlocks hardware limits while the module handles closed-loop control and protection (see [COMPAT.md](COMPAT.md)). If you only want **55W PPS without modifying system partitions**, use [**Menghua Tempo (`Menghua-ovo/menghua-tempo`)**](https://github.com/Menghua-ovo/menghua-tempo) directly (Hook G 55W PPS enabled by default). For **full 5A PPS tables, 7A public UFCS, or display overclocking**, pair both:

| Capability | DTBO Only | DTBO + Menghua Tempo |
| :--- | :---: | :---: |
| 55W PPS / 7A Public UFCS / Boosted SuperVOOC | ✅ | ✅ |
| Refresh-Rate OC & AVB-Safe Flashing | ✅ | ✅ |
| **Auto-restore OC Hz after screen-off / unlock** | ⚠️ May drop to 120/170 Hz | ✅ Auto-recovers via stepping bridge (`170 Hz`) |
| **Post-OTA DTBO revert alert & deep-link jump** | ❌ Manual check | ✅ Auto-detects on boot & opens Tempo DTBO in one tap |
| **Closed-loop thermal control** | ⚠️ Static stock table | ✅ Dynamic 30.0–49.5°C target (handover ≥49.5°C) |
| **High-temp stock handover & triple OVP** | ⚠️ Static DTBO thresholds | ✅ Hysteresis handover + `VOLT_MAX` → `HARD_RED` → `FAILSAFE` |
| **2.8V cutoff unlock, charge limit, night slow-charge, true health, Votable drawer, touch/volume, built-in `lz4kds`** | ❌ | ✅ |

## Compatibility & Requirements

| Item | Requirement / Verified Baseline |
| :--- | :--- |
| **Device** | OnePlus Ace 5 Pro (`PKR110`), strictly checked before every flash/restore |
| **OS** | Android 10+ (`minSdk 29`); verified on ColorOS 15 (`15.0.0.403`), 16 (`16.0.0.204`), and 17 (`17.0.0.102`) |
| **Root** | Only required to read/write `dtbo_a` / `dtbo_b`; local `dtbo.img` / OTA patching works without Root |
| **Privacy** | Strictly offline: zero `INTERNET` permission, `usesCleartextTraffic="false"` |
| **AVB / BL** | Works on unlocked bootloaders without any "Disable AVB" module; **never relock Bootloader** |

> [!NOTE]
> ColorOS 15 DTBO fragment numbers are shifted by `+6` relative to ColorOS 16/17 (`85 / 81 / 81 / 80` vs. `79 / 75 / 75 / 74`). `DtboTool.nodeAtOrSearch()` resolves nodes by name automatically across ColorOS 15–17.

## Installation & Usage

1. Download `menghua-ovo-ace5pro-dtbo-tweaker-v<version>.apk` from [Releases](https://github.com/Menghua-ovo/ace5pro-dtbo-tweaker/releases/latest) (`v1.x` users can upgrade directly in place).
2. Install the APK and grant Root access when prompted.
3. Choose a base image in **Step 1 (Base Image)**: on-device partition, local `dtbo.img`, or full OTA `payload.bin`/`.zip`.
4. Configure **Step 2 (Target DTB — both recommended)**, **Step 3 (Charging Strategy)**, and optional **Step 4 (Refresh-Rate OC)**.
5. Tap **Generate Image** and verify modification counts plus `AVB valid=true` in the runtime log.
6. Verify target slot (A/B) in **Step 5 (Backup & Restore)**, tap **Flash**, wait for automatic backup and SHA-256 readback verification, then tap the top-right `⏻` button to reboot.

> [!TIP]
> Backups are saved automatically to `/sdcard/Download/dtbo_backups/a5p_dtbo_backup_<timestamp>.img`. If upgrading from a `v1.x` Standard Mode OC DTBO (which removed stock `sdc_fhd_120`), restore your stock backup or extract a clean DTBO from an OTA package before switching to Extended AD296 Mode.

### Extended AD296 Refresh-Rate Switching Tips

1. **Sluggish switching via floating panels**: Most tools toggle Android `Settings` soft keys, which pass through ColorOS `OplusRefreshRateService` debounce (`0.5–2s`). Switch tools like Scene to **`SurfaceFlinger` (`Mode ID`) mode** for instant switching, and disable any competing `.ko` display OC modules.
2. **FLL phase-lock behavior (`AA590` panel)**: Actual scan rate = `Divider (P1F:A4) × Internal FLL (P22:E9)`. All OC dividers are calibrated for saturated FLL (`E9 = 0x7f`, `+17.1%`).
   - If jumping straight from cold low-Hz (`E9 = 0x0a`) lands at `144→130 Hz` or `185→170 Hz`, step through `165 → 170 Hz` first to saturate FLL (or enable Menghua Tempo's display OC restore with `170 Hz` bridge).
   - When hot-switching back to native `60 / 120 Hz` while `E9=0x7f` is still latched (`70.2 / 140.7 Hz`), toggle screen off/on once to reset the panel cleanly to `60.0 / 120.1 Hz`.
3. **Screen-off fingerprint green line & AOD/Lock-Screen green tint (`v2.0.1` fix + static DTBO boundary)**:
   - **Root cause & `v2.0.1` fix**: Ace 5 Pro uses a bottom-edge short-focus optical fingerprint sensor. In `v2.0.0`, entering `LP1` (screen-off fingerprint / AOD) from `144–170 Hz` kept `AD296` horizontal blanking (`A5=0x04, E1=2B8F`), `post-panel-on` re-asserted `AD296` ~1.15 ms after `LP1`, and `aod-off-compensation-onepulse-command` (`1-Pulse DC` wake) lacked timing sync—causing a temporary bottom green line under the screen-off FOD icon and a green tint on the first wake from AOD. **`v2.0.1` fixes all three command paths** (plus Standard Mode `hpwm/bigdc-min-fps` zeroing on `>120 Hz` nodes); `v2.0.0` users should re-patch from a clean stock backup or OTA DTBO.
   - **Static DTBO Lock-Screen FOD (`UIR`) note**: Because static DTBO runs no background daemon, waking directly to the Lock Screen while an OC mode is still active overlaps `AD296` with the optical FOD `UIR` layer (factory-calibrated for `120 Hz`), which can look slightly green until unlocked or toggled off/on once (completely harmless to the panel; disabling the screen-off fingerprint icon or switching back to `120 Hz` avoids it).

### Recovery

- **Bootable**: Open **Step 5 (Backup & Restore)** → load backup list → restore to target slot (with SHA-256 readback verification).
- **Non-bootable**: Flash your saved backup via fastboot:
  ```bash
  fastboot flash dtbo_a a5p_dtbo_backup_<timestamp>.img
  ```
  (Use `dtbo_b` if flashed to slot B.)

## Technical Details & Building

<details>
<summary><b>Expand: Charging Protocols & 4 Built-in Presets</b></summary>

| Protocol | Modifications | Trigger |
| :--- | :--- | :--- |
| **PPS** | Start 3000 → 5000 mA (~55W); `curr_max_ma` 5000; OCP 4400 → 6400 | PPS charger (`chgtype=8`) |
| **UFCS** | Start 3000 → 7000 mA (~7A); OCP 5400 → 7500 (**`ufcs_charge_third_strategy` only**, stock 100W `oplus` path untouched) | Public UFCS charger (`chgtype=15`) |
| **SuperVOOC** | 4.5A → 6.0A (8 steps, stock 3-zone thermal structure preserved) | Official SuperVOOC (`chgtype=14`) |

Presets: **Conservative** (~40W/33W/22W PPS), **Default** (~49.5W/33W/27W PPS, stock SuperVOOC), **Aggressive** (default: 55W/33W/27W PPS + mild SuperVOOC boost), and **Custom** (4 SOC currents, CV 4200–4520 mV, cutoff 4400–4550 mV, −4..+4°C thermal offset, 0.5–9.1A SVC starts).

</details>

<details>
<summary><b>Expand: Dual-Mode OC Architecture (Standard ADFR ≤144 Hz & Extended AD296 218 Hz)</b></summary>

- **Standard ADFR (≤144 Hz, daemon-free)**: Clones `timing@oplus_fhd_120`, auto-fills `adfr / hpwm / bigdc` `high-precision-fps 3..7` and clamps `min-fps` on `>120 Hz` nodes to zero frame-hold (`83/84=00 00`), deduplicating `120 Hz` (hardware TE ceiling ~141 Hz without DDIC divider unlock).
- **Extended AD296 (144–218 / 223 Hz true physical)**: Unlocks `AA590` `Page 0x1F` dual-slot divider (`A4[0..1]` / `A5[0..1]`) + `Page 0x22:E1=2B8F` envelope across `on / nolp / timing-switch / timming-switch-pwm-mode1/2 / aod-off-pwm-mode1/2 / aod-off-compensation[-onepulse] / ultra-low-power-aod-off`, prepends single-burst batched stock `120 Hz` restore (`0x5C/0x3A/1D80`) to `LP1/LP2` (avoiding `post-panel-on` race on OC nodes), computes exact 14-byte SM8750 D-PHY v4 timings in 20-bit fixed point, zeroes `mdp-transfer-time-us` and 18 `min-fps` `P2D:83/84` entries, locks `child[0]` to `sdc_fhd_120`, passes native `60/90 Hz` straight through, injects `165/170 Hz` FLL bridges, supports standard (`16770` → `218 Hz`) and high-bin (`17250` → `223 Hz`) panels, and hard-locks `A4 >= 0x4D` in Java to block ghosting zones.

</details>

<details>
<summary><b>Expand: AVB-Safe Rules & Built-in OTA Payload Extractor</b></summary>

See [AVB.md](AVB.md) for full binary analysis. `DtboTool.fixAvb()` enforces four invariants:
1. `vbmeta` (`AVB0` magic) relocated to `align_up(total, 4096)`;
2. AVB footer `original_image_size` = new `total`;
3. AVB footer `vbmeta_offset` = new `vbmeta` offset;
4. Old `vbmeta` cleared only if `>= total`.

The built-in payload extractor parses full OTA `payload.bin` or Zip64 `.zip` (>2 GB via custom `ZipLocator`), supports `REPLACE`, `REPLACE_BZ`, `REPLACE_XZ`, `ZERO`, and `DISCARD`, enforces manifest SHA-256 checks, and cleanly rejects incremental delta OTAs.

</details>

<details>
<summary><b>Expand: Gradle-Free Local Build Guide</b></summary>

Built directly with Android SDK CLI tools (`aapt2 → javac → d8 → zipalign → apksigner`, no Gradle). Set `$env:KS_PASS` (required):

```powershell
$env:KS_PASS = "your-keystore-password"
powershell -File build.ps1

# First-time keystore creation (explicit opt-in only)
powershell -File build.ps1 -InitKeystore
```

Output: `dist/menghua-ovo-ace5pro-dtbo-tweaker-v<version>.apk` (version sourced solely from `app/AndroidManifest.xml`).

</details>

<div align="center">
<p>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/wing-divider-dark.svg" />
    <img src="assets/wing-divider-light.svg" width="100%" alt="" />
  </picture>
</p>
<p>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/tempo-eco-badge-dark.svg" />
    <img src="assets/tempo-eco-badge-light.svg" height="28" alt="Menghua Tempo Ecosystem" />
  </picture>
</p>
</div>

## Related Projects & Credits

### Related Projects

| Repository | Scope & Role | Notes / Coexistence |
| :--- | :--- | :--- |
| [**`menghua-tempo`**](https://github.com/Menghua-ovo/menghua-tempo) | **Primary Suite** · Menghua Tempo | All-in-one OPLUS/OnePlus charging & system tuning module (**tailored for Ace 5 Pro**): Rust daemon + 5-KMI `cvchg.ko` + 5+20 WebUI & companion App |
| [**`ace5pro-dtbo-tweaker`**](https://github.com/Menghua-ovo/ace5pro-dtbo-tweaker) (this repo) | **Offline DTBO Tool** · Tempo DTBO `v2.0.1` (`PKR110` only) | Hardware-level DTBO unlocker (5A PPS, 7A UFCS, SuperVOOC, ≤144 Hz / 218 Hz OC, AVB-safe); optional companion to Menghua Tempo; **never relock BL** |
| [**`ace5pro-lz4kds-zram`**](https://github.com/Menghua-ovo/ace5pro-lz4kds-zram) | **Standalone ZRAM** · `v1.1.2` (`PKR110` only) | Pure-source GPL-2.0 `LZ4KDS + SDDC` KSU `preinit` module (ColorOS 15–17); choose either this or Menghua Tempo built-in (`rc=7` auto-yield) |
| [**`ace5pro-pps5a-ko`**](https://github.com/Menghua-ovo/ace5pro-pps5a-ko) | **Research Archive** (EOL · `v0.4`) | Early reversible 5A PPS kernel PoC; **never load alongside `cvchg.ko`** |
| [`ace5pro-dtbo-charging-tweaker`](https://github.com/Menghua-ovo/ace5pro-dtbo-charging-tweaker) | **Archived** (EOL · `v1.0.0`) | Early charging-only DTBO tweaker, superseded by this repository |
| [`Ace5Pro-Touch-Module`](https://github.com/Menghua-ovo/Ace5Pro-Touch-Module) | **Archived** (EOL · `V1.1.1`) | Early standalone touch sampling rate module, merged into `menghua-tempo` |

More docs: [AVB.md](AVB.md) · [COMPAT.md](COMPAT.md) · [AGENTS.md](AGENTS.md)

### License & Credits

Licensed under [GNU GPL-2.0](./LICENSE); bundled decompression libraries follow their respective licenses:

- **Coolapk [@方丶黎](https://www.coolapk.com/u/方丶黎)**: Original Ace 5 Pro DTBO tool author who proved 55W PPS & 144 Hz feasibility ([original post](https://www.coolapk.com/feed/75460794)).
- **[@Zeroedx](https://github.com/zeroedx) · [Payload-Dumper-Compose](https://github.com/zeroedx/Payload-Dumper-Compose)**: Reference design for OTA payload extraction (upstreams: [rcmiku/Payload-Dumper-Compose](https://github.com/rcmiku/Payload-Dumper-Compose), [5ec1cff/payload-dumper](https://github.com/5ec1cff/payload-dumper)).
- **Android Open Source Project**: OTA payload format and AVB specs (`update_engine` / `avbtool`).
- **XZ for Java** (`org.tukaani:xz`, Public Domain) & **Apache Commons Compress / IO** (Apache-2.0; see [libs/LICENSE-APACHE-2.0.txt](libs/LICENSE-APACHE-2.0.txt) & [libs/NOTICE-commons.txt](libs/NOTICE-commons.txt)).

### Maintainer & Community

- **Maintainer**: GitHub [**@Menghua-ovo**](https://github.com/Menghua-ovo) / Coolapk [**@使一颗心免于哀伤_**](https://www.coolapk.com/u/2890594)
- **Bug Reports**: Include device/ColorOS version, APK version, applied DTBO options, and the in-app runtime log.
- **Community**: QQ Group [**Project MHT**](https://qm.qq.com/q/8QIkbbEARG) (`1139289736`)

## Disclaimer

- Flashing DTBO carries brick risk. Ensure fastboot recovery access before flashing, and **never relock Bootloader with a modified DTBO**.
- Free and open-source under [GNU GPL-2.0](./LICENSE) **"AS-IS"** without warranty. Do not pay third parties for this tool. All risks from modifying charging or display parameters rest with the user.
- The OTA payload extractor is an independent clean implementation based on public specs; contact us for removal if any author has licensing concerns.
