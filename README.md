# PulseBridge — Galaxy Watch 8 ↔ OnePlus 13S ECG & BP Tracker

PulseBridge is a dual-device Android / Wear OS project that bypasses Samsung Health Monitor's phone-brand lock-in using Samsung's **official Health Sensor SDK** (in Developer Mode) on the **Galaxy Watch 8**, paired with a dedicated companion app for your **OnePlus 13S**.

> **Medical Disclaimer**: PulseBridge is a personal wellness & research project — **not** a cleared medical device. Rhythm classifications and cuffless Pulse Arrival Time (PAT) blood pressure estimates are informational only and must not replace a validated upper-arm cuff monitor or physician evaluation.

---

## Project Structure

- **`:core`** — Pure Kotlin DSP engine (with JUnit tests)
  - [`EcgAnalyzer.kt`](core/src/main/kotlin/com/pulsebridge/core/EcgAnalyzer.kt): baseline wander removal, 50 Hz mains notch filter (India/EU), Pan-Tompkins-inspired R-peak detection, HRV (`SDNN`, `RMSSD`, `pNN50`), and rhythm screening (`Sinus Rhythm`, `High Heart Rate`, `Low Heart Rate`, `Irregular Rhythm`, `Inconclusive`, `Poor Recording`).
  - [`PatBpEstimator.kt`](core/src/main/kotlin/com/pulsebridge/core/PatBpEstimator.kt): Pulse Arrival Time (ECG R-peak → PPG systolic upstroke foot) cuff-calibrated linear inverse-PAT BP model with 3-point calibration and 28-day recalibration cycle.
  - [`SignalJsonCodec.kt`](core/src/main/kotlin/com/pulsebridge/core/SignalJsonCodec.kt): Dependency-free JSON & CSV codec for watch-to-phone sync and raw export.
  - [`WaveformGenerator.kt`](core/src/main/kotlin/com/pulsebridge/core/WaveformGenerator.kt): Synthetic 500 Hz ECG + 100 Hz PPG generator for Demo mode & tests.
- **`:wear`** — Wear OS Jetpack Compose app for **Galaxy Watch 8** (`com.pulsebridge.health`)
  - [`SamsungSensorSdkBridge.kt`](wear/src/main/java/com/pulsebridge/wear/SamsungSensorSdkBridge.kt): Runtime-safe reflection bridge to Samsung Health Sensor SDK v1.4.x (`ECG_ON_DEMAND` at 500 Hz + `PPG_GREEN` at 100 Hz). Compiles cleanly without redistributing Samsung's proprietary `.aar`, and automatically activates live hardware tracking once you add the `.aar` to `wear/libs/`.
  - Live OLED sweep canvas, electrode contact warning (`LEAD_OFF`), haptic feedback, offline sync queue, and Wear OS Data Layer transfer to OnePlus 13S.
- **`:mobile`** — Android Jetpack Compose companion app for **OnePlus 13S** (`com.pulsebridge.health`)
  - 4 tabs: **Overview**, **ECG** (scrollable millimeter-grid strip + R-peak dots + PDF/CSV export), **BP** (trend chart, manual cuff logger, 3-point calibration wizard pushed straight to watch), and **Setup**.
  - Receives watch recordings in the background via `WearableListenerService`.

---

## Unlocking Live Hardware ECG + PPG on Galaxy Watch 8

1. **Download the official Samsung Health Sensor SDK `.aar`**
   - Sign in at [developer.samsung.com/health/sensor](https://developer.samsung.com/health/sensor/overview.html), accept the SDK license, and download the package.
   - Copy `samsung-health-sensor-api-*.aar` into:
     ```
     PulseBridge/wear/libs/
     ```
   - Rebuild the APKs:
     ```bash
     gradle :core:test :wear:assembleDebug :mobile:assembleDebug
     ```
   - No code changes are required — `SamsungSensorSdkBridge` detects and binds it automatically.

2. **Enable Developer Mode on Galaxy Watch 8**
   - `Settings → About watch → Software information` → tap **Software version** 7× to unlock Developer options.
   - In `Settings → Developer options`, enable **ADB debugging** and **Wireless debugging**.
   - Also enable **Health Platform Developer Mode** (in the watch's Health Platform / Health Sensor Service app info, tap the version line 10×) so your personal app receives raw 500 Hz ECG + 100 Hz PPG without waiting for Samsung partner approval.

3. **Install Both APKs via ADB**
   ```bash
   # OnePlus 13S (USB or Wireless ADB)
   adb install -r mobile/build/outputs/apk/debug/mobile-debug.apk

   # Galaxy Watch 8 (Wireless ADB over same Wi-Fi)
   adb pair <watch-ip>:<pairing-port>
   adb connect <watch-ip>:<debug-port>
   adb -s <watch-ip>:<debug-port> install -r wear/build/outputs/apk/debug/wear-debug.apk
   ```

4. **Grant Android 16 / One UI 8 Watch Sensor Permissions**
   - Open **PulseBridge** on the watch → **Watch Setup → Grant Sensors**.
   - Both `BODY_SENSORS` and `com.samsung.android.hardware.sensormanager.permission.READ_ADDITIONAL_HEALTH_DATA` (plus `READ_HEART_RATE` on API 36) are requested.

5. **Calibrate Blood Pressure (Experimental PAT Model)**
   - Why? Samsung's proprietary cuffless BP algorithm only runs inside Samsung Health Monitor on Galaxy phones and is not exposed in the Sensor SDK.
   - On your **OnePlus 13S**, open **PulseBridge → BP → 3-Pt Calibrate**.
   - Take 3 resting upper-arm cuff readings within 30 minutes alongside 3 watch ECG/PAT captures, enter the SBP/DBP/PAT values, and tap **Calibrate & Sync** — the personalized model pushes straight to your watch and expires after **28 days**.

---

## Building Without the `.aar` (Demo & Cuff-Logging Mode)

PulseBridge builds immediately even before you drop Samsung's `.aar` into `wear/libs/`:
- **Watch app**: runs in clearly labeled `DEMO` mode (plus real standard `Sensor.TYPE_HEART_RATE` live BPM) and syncs demo waveforms straight to your OnePlus 13S.
- **Phone app**: works fully for logging validated upper-arm cuff BP readings, viewing ECG/HRV reports, exporting PDF/CSV strips, and testing watch connectivity.
