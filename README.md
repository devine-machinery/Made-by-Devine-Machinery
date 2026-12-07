# Devine Reverse
Offline Android APK static analysis workbench by Devine Machinery.
Miuix 0.9.5-beta04, Kotlin, Compose, minSdk 24.
Open an APK with the system document picker. Browse package metadata, archive entries, DEX classes and method instructions, ELF headers, sections, symbols and printable strings. Export a selected archive entry using the system file picker.
Rust detection is heuristic; native and Flutter AOT source recovery is not implemented. DEX instructions are an opcode/reference listing, not a Java decompiler or complete Smali. ELF parsing supports little-endian ELF32/64 with ordinary section tables. No code from input APKs is executed.
Build: gradle :app:assembleDebug (JDK 21, SDK 37, Gradle 9.9.1). CI uploads the debug APK.
