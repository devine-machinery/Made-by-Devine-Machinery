# Devine ClusterBench 0.4.0
Miuix 0.9.5-rc05, ARM64 NDK, Android API 37.2. The GitHub workflow compiles the Vulkan shader and builds the APK.

## Suite v1
18 seconds timed work per stage, 8 seconds preceding idle. Two full CPU repeats of each INT64, FP32, 4 bandwidth footprints, INT8 dot product and hydrogen quadrature (16 stages); one latency probe at each of 4 footprints on the CPU with highest advertised max frequency; one INT64 per detected CPU policy; optional Vulkan ray query (not scored). Typical 2-policy phone: 22–23 stages, 572–598 nominal seconds before setup overhead. Failed stage retried once, then skipped, successful stages checkpointed. Safety stops on charging, background, severe thermal state or battery >=45 C.

Score = 1000 * exp(mean(log(ratio))) for 12 mandatory CPU metrics, ratios to a fixed synthetic reference vector documented in Score.java (latency reference / observed, all other observed / reference). Two valid repeats required for throughput, one for latency. Missing metrics yield N/A, not zero; GPU and energy excluded. Not a calibrated industry benchmark. Only complete current non-imported suite results eligible for publishing.
Battery current average is excluded from per-stage power/efficiency; instantaneous telemetry still subject to gauge lag and background load. Whole-suite energy from energy counter (nWh) or charge counter (uAh) times voltage (mV); estimate includes idle and display. No CPU/GPU rail claims. Baseline stability checked over 2 x 4 s; invalid estimates suppressed.

## Files and ranking
Storage Access Framework saves a real JSON file to user-selected location. Import and private atomic checkpoints; old sessions remain available. Public ranking uses GitHub issue search, up to 100 newest matching issues, deduplicated by account + model + SoC. Publish opens browser with prefilled issue and requires user confirmation/login. Only model, SoC, protocol, numerical metrics, score published; no raw trace or fingerprint. No embedded credential. Public submissions are unverified, editable, and may be fraudulent; client recomputes score but no remote attestation. GitHub API rate limits apply.
