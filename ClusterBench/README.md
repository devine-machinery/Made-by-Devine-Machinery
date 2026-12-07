# Devine ClusterBench 0.2.0
Native ARM64 CPU benchmark with Kotlin Compose and Miuix 0.9.5-rc04. Build with JDK 17, Gradle 9.6.0, Android SDK 37.1, NDK 27.0.12077973, CMake 3.22.1. Run gradle :app:assembleDebug.

## Protocol
- CPU frequency policies (not guaranteed physical clusters), fallback capacity/max frequency, one pinned worker per selected CPU. Run clusters/all or individual cores or both.
- INT64 and FP32 NEON workload definitions unchanged, except live counters add some overhead; compare 0.2 scores only. Memory read bandwidth uses 32 KiB, 512 KiB, 8 MiB, 32 MiB per worker, sequential NEON reads. These are footprint probes, not guaranteed isolated cache levels; reported bytes read are logical throughput, not memory controller traffic.
- 3 repeats per group and workload; idle 5-second windows until three consecutive windows agree within max(0.10 W, 8% of median), up to 45 seconds. Unstable baselines do not produce incremental efficiency. Median and range; at least two valid repeats for aggregate metrics.
- Current source selected once per suite from BatteryManager, battery/bms sysfs, or averaged current; charging aborts. Battery gauge power is device power, not a CPU rail. No fabricated data.
- Live trace approximately 1 Hz with per-CPU scaling_cur_freq, throughput, watts and estimated incremental efficiency. Observational frequency/efficiency scatter, not controlled frequency sweep; DVFS remains enabled. Gauge latency, thermal state, CPU frequency sampling and UI overhead affect results. No root or writes to sysfs.
- Stop on thermal severe, battery >=45 C, charging, background or user stop. Export all completed runs and trace as JSON.
- Hardware validation required. For true CPU rail power use external instrumentation or supported privileged telemetry.
