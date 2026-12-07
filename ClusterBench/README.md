# Devine ClusterBench 0.1.0

Android ARM64 benchmark for Qualcomm Snapdragon and compatible ARM64 devices. No root required. Java UI, C++17 NDK.

## Protocol
- Discover allowed CPUs using sched_getaffinity. Group by cpufreq related_cpus (frequency policy, not necessarily a physical cluster). If unavailable, group by capacity + maximum frequency, explicitly marked estimated; otherwise test cores individually. Always offer all allowed CPUs.
- Each worker is pinned to one logical CPU and its mask checked. A failed affinity invalidates the run.
- INT64: four independent unsigned xor/shift/multiply chains per work unit. FP32: four independent 128-bit NEON FMA vectors per work unit (16 scalar FMAs, 32 FLOPs). Units are workload-specific; do not compare INT and FP scores directly.
- Five-second idle baseline preceding each 10/20/30 second load, 250 ms nominal battery sampling. Trapezoidal time-weighted average of valid readings; insufficient coverage gives N/A. No made-up scores.
- Discharge current in µA and battery voltage in mV: W = -I*V/1e9. Device efficiency = million units/sec divided by device W. Incremental efficiency = million units/sec divided by (load W - idle W); if delta <= 0.15 W, suppress estimate. Munit/J is equivalent to Munit/s/W.
- Battery power includes screen, RAM, regulators, other CPU activity, etc. Subtraction is only an approximation; direct per-cluster CPU rail power needs supported hardware telemetry or external instrumentation. Android battery readings can be stale or filtered. No frequency locks or thermal bypasses.
- Stops on charging, battery temperature >=45 C, severe Android thermal status, or when the app leaves foreground. A cancelled or failed run is discarded.
- Export JSON using Android share sheet.

## Build
Install JDK 17, Android SDK 35, NDK 27.0.12077973, CMake 3.22.1 and Gradle 8.9. From this directory run gradle :app:assembleDebug. APK: app/build/outputs/apk/debug/app-debug.apk. GitHub Actions also builds and uploads the debug APK.

## Repeatability
Unplug charger, keep brightness constant, close background apps, and let phone cool before each suite. Repeat each workload at least three times and report median and spread. This initial version tests each detected policy once per suite in discovery order; no automatic cooldown or randomized ordering yet. DVFS remains enabled. Do not compare scores across different workload versions. Run on a real device; emulator power is not meaningful.
