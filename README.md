# APK Builder — Real Native Android APK Builder

A complete, production-oriented on-device Android APK builder written entirely in Java.

## What's included

- **Real Java compilation** — ECJ (Eclipse Compiler for Java)
- **Real resource compilation** — AAPT2
- **Real DEX generation** — D8 (bundled r8.jar, desugars lambdas for any minSdk) + DX legacy fallback
- **Real APK packaging** — proper ZIP packaging
- **Real APK signing** — apksig, version-aware (v1 for old phones, v1+v2 for 24+, v1+v2+v3 for 28+)
- **Real zipalign** — native binary on arm64, pure-Java 4-byte fallback on other ABIs
- **Real build logging** — every tool's actual output
- **String obfuscation** — optional StringFog base64 encoding
- **Optional R8/ProGuard** — R8 bundled (shrinking & optimization); ProGuard needs proguard-base.jar in app/libs

## Project structure

```
ApkBuilder/
├── app/
│   ├── libs/
│   │   ├── ecj-3.16.0.jar          ← Java compiler
│   │   ├── apksig.jar               ← APK signer
│   │   ├── dx-10.0.0.jar            ← DX dexer
│   │   ├── r8.jar (optional)        ← D8/R8 for newer features
│   │   └── proguard-base.jar (optional)
│   ├── src/main/
│   │   ├── java/com/apkbuilder/     ← Complete build pipeline
│   │   ├── res/
│   │   │   ├── layout/              ← UI screens
│   │   │   ├── drawable/            ← Launcher icon
│   │   │   ├── values/              ← Strings, colors, themes
│   │   │   └── xml/
│   │   ├── assets/
│   │   │   └── toolchain/
│   │   │       └── android.jar      ← Platform stub (SDK 34)
│   │   └── jniLibs/arm64-v8a/
│   │       ├── libaapt2.so          ← Resource compiler (aarch64)
│   │       └── libzipalign.so       ← ZIP aligner (aarch64)
│   └── build.gradle
├── build.gradle
├── settings.gradle
└── gradle.properties
```

## Building from source

```bash
./gradlew build
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Using APK Builder to create projects

1. Launch APK Builder on your Android device
2. Tap **+ New Project**
3. Enter app name, package name, version, SDK levels (minSdk 16+ allowed, default 21)
4. Choose Java version (1.6, 1.7, 1.8, 9, 10, 11 - 9+ auto-uses D8)
5. Dexer defaults to D8 (desugars lambdas for old phones); DX stays as legacy fallback
6. Enable optional tools (String Fog, R8 - already bundled, ProGuard if jar present)
7. Tap **CREATE PROJECT**

## The real build pipeline

Every step produces real output from real tools:

1. **Validate** project config & files
2. **Compile resources** with AAPT2 → resources.apk, R.java
3. **Compile Java** with ECJ → .class files
4. **[Optional] String Fog** — encode string literals
5. **[Optional] R8/ProGuard** — shrink & optimize
6. **Dex** with DX/D8 → classes.dex
7. **Package APK** — combine resources + dex + assets
8. **Sign APK** — v1/v2/v3 with debug keystore (or custom)
9. **ZipAlign** — 4-byte boundary alignment
10. **Verify** — final signature & alignment check

If any step fails, you see the real error from that tool—never a fake success message.

## Requirements

- APK Builder itself needs Android 8.0+ (API 26+) to RUN (D8/R8 need java.nio.file APIs).
  Any phone with Android 8+ can install and run it (arm64 = full speed; other CPUs use
  the Java zipalign fallback + an imported aapt2 from Build Environment).
- Apps BUILT by it can target minSdk 16+ (default 21): D8 desugars lambdas/method-refs,
  signing is version-aware (v1-only below 24, v1+v2 below 28, v1+v2+v3 on 28+),
  so one APK installs on old and new phones.
- 200+ MB free storage for build artifacts
- For ProGuard: add proguard-base.jar to app/libs and rebuild (R8 already bundled)

## Key design

- **No external downloads** — all tools bundled or self-contained
- **No fake UI** — every button performs a real build stage
- **No WebView IDE** — native Android Activities + real widgets
- **Real error reporting** — compiler/tool errors with file:line:column
- **Offline first** — works without internet after initial setup

## Architecture

`BuildManager` orchestrates the pipeline:

- `Aapt2Runner` — runs AAPT2 compile+link
- `JavaCompiler` — ECJ in-process compilation
- `DxRunner` / `D8Runner` — DEX generation
- `ApkPackager` — builds unsigned APK ZIP
- `ApkSignerRunner` — real v1/v2/v3 signing
- `ZipAlignRunner` — binary alignment
- `StringFog` — optional source-level obfuscation
- `ToolchainChecker` — validates toolchain status

All error output is parsed into structured `BuildError` objects (file, line, column, message).

## What's NOT faked

- The final APK is always a real, installable Android APK
- Every build stage logs actual tool output
- Missing tools report real errors, not false success
- File access uses real Storage Access Framework / File API
- APK signing uses real cryptographic libraries

---

Built for on-device development on Android's own hardware.
