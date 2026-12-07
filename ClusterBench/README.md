# Devine ClusterBench 0.3.0
Android ARM64 CPU/GPU engineering benchmark. Miuix RC04, Kotlin/Compose, C++17 NDK, Vulkan.
Build: JDK 17, Gradle 9.6.0, Android SDK 37.2, NDK 27.0.12077973, CMake 3.22.1. GitHub Actions compiles the ray query shader with the NDK glslc before assembleDebug. For local builds run the same shader command from .github/workflows/clusterbench.yml first.

## Workloads
- INT64 and FP32 NEON, sequential read bandwidth (32 KiB / 512 KiB / 8 MiB / 32 MiB per worker).
- Random single dependent pointer chain, 64-byte stride, fixed seed, warmed up before timing. Latency runs one CPU at a time, nanoseconds/load; footprints are not verified cache-level boundaries.
- INT8 256-element dot products; SDOT selected via HWCAP_ASIMDDP, otherwise portable. Each signed multiply-accumulate is one work unit. Not a full matrix multiplication or NPU test.
- Atomic physics: numeric quadrature of hydrogen 1s radial expectation of r, in atomic units (not nuclear simulation or quantum hardware). Units are integrand samples.
- Vulkan ray query: GPU capability probe for Vulkan 1.2, acceleration structures, deferred host operations, buffer device address, ray query feature. 4096 triangles, BLAS/TLAS; 65536 paths per dispatch, up to 4 bounces. End-to-end dispatch throughput; driver support does not prove dedicated RT hardware use. No CPU fallback presented as hardware RT. Runtime may reject on unsupported drivers.

## Measurement
Three repeats, 15–45 seconds idle baseline per repeat, pinned CPU workers, 10/20/30-second user-selected duration. Power samples limited to native timed window, not setup or warmup. Battery gauge is whole-device power, not a CPU/GPU rail. Unstable baselines do not yield incremental efficiency; median requires two valid repeats. DVFS plots sampled frequency policies including idle CPUs; no forced frequency control.
Live log, repeat progress, per-policy frequency graphs. Thermal, charging, background and user cancellation checks.
Sessions saved to app-private storage; open history and individual traces, export/share JSON, import old exports. Old app results were not persistently saved before 0.3; only exported files can be recovered. Units and versions must match for comparisons.
