# APK Builder — সম্পূর্ণ বাংলা ব্যবহার গাইড

> ফোনে APK Builder app কীভাবে ব্যবহার করবেন, আর আপনার কাছে coding থাকলে
> সেটাকে কীভাবে app-এ convert করে APK বানাবেন — সব ধাপে ধাপে বাংলায়।

## ১. APK Builder app টা কী?

APK Builder = **ফোনের ভেতরেই APK বানানোর কারখানা**। PC/Android Studio লাগে না।

| Tool | কাজ |
|------|-----|
| ECJ | Java compile (.java → .class) |
| AAPT2 | Layout/strings/manifest compile (R.java বানায়) |
| D8 (ডিফল্ট) | .class → classes.dex, lambda পুরনো ফোনেও চালায় |
| DX | পুরনো dexer (ব্যাকআপ) |
| R8 | Code ছোট করে (ভেতরেই আছে) |
| apksig | Sign করে (v1 পুরনো + v1+v2+v3 নতুন ফোনের জন্য) |
| zipalign | Align করে (arm64-তে binary, অন্য CPU-তে Java fallback) |

মনে রাখুন: Builder app নিজে চলতে Android 8.0+ লাগে। কিন্তু বানানো APK
minSdk 16+ যেকোনো ফোনে চলবে (ডিফল্ট minSdk 21)।

## ২. Install ও open

PC থেকে:
```powershell
adb install -r "c:\Users\User\Desktop\ApkBuilder\app\build\outputs\apk\debug\app-debug.apk"
```

ফোনে: apk copy → tap → Install → **APK Builder** (লাল icon) খুলুন।

Home-এ দেখবেন লাল hero header: `APK BUILDER` + project count,
`+ NEW PROJECT` (সাদা) ও `HOW TO USE` (কালো) বোতাম,
মাঝে `TOOLS | IMPORT | MORE`, নিচে `Home | Projects | Tools | Help`।

## ৩. Home-এর বোতাম

- + NEW PROJECT → নতুন project form
- HOW TO USE → ফোনের ভেতরের ৫ মিনিটের গাইড
- TOOLS → ECJ/AAPT2/D8/R8/signer/zipalign-এর ✓/✗ status
- IMPORT → export করা .zip ফিরিয়ে আনে
- MORE → Import, Build Environment, About
- Card OPEN → Editor; Card ⋮ → Open/Rename/Duplicate/Export/Delete

## ৪. নতুন project (ধাপে ধাপে)

Home → + NEW PROJECT:
- App Name: `My First App`; Package: `com.example.myapp` (ছোট হাত, ২+ অংশ)
- Version Name `1.0`, Version Code `1`
- Min `21` (16+ allowed), Target `34`, Max `34`
- Java `1.8`, Dexer **D8**
- AppCompat/Material/StringFog/R8 টিক (যা লাগে; ProGuard-এ jar লাগে)
- CREATE PROJECT চাপুন

## ৫. Editor-এ code লেখা

Card-এ OPEN: উপরে লাল bar — ☰ (file list), project নাম, Save, ⚙, ▶ Build।

Project গঠন:
```
MyApp/src/main/AndroidManifest.xml      ← app পরিচয়পত্র
MyApp/src/main/java/com/example/myapp/MainActivity.java ← Java code
MyApp/src/main/res/layout/activity_main.xml ← screen design
MyApp/src/main/res/values/strings.xml   ← লেখা
MyApp/libs/ (jar/aar), assets/, nativeLibs/, settings/project.json
```

☰ → file tap → সাদা প্যানেলে লিখুন (লাল keyword, সবুজ string auto) → Save।
Back = panel বন্ধ, আবার Back = Home (বদল auto save)।

## ৬. Settings (⚙) — কোনো option বাদ যায়নি

APP ICON, LIBRARIES (AppCompat/Material), LIBRARY PATHS,
BUILD (Min/Max/Version), JAVA/DEXER, OPTIMIZATION (Fog/R8/ProGuard),
SIGNING (নিজের .jks/.p12 বা auto debug key) → SAVE SETTINGS।

## ৭. Build করে APK

▶ Build → Validate → AAPT2 → ECJ → D8 → Package → ZipAlign → Sign → Verify।
Log আসল দেখায়। Success = INSTALL APK। Failed = file:line:column কারণ।
DX lambda error হলে SWITCH TO D8 & REBUILD চাপুন (minSdk বাড়াতে হবে না)।
APK: project-এর output/bin/generated-aligned.apk (এটাই install করুন)।

## ৮. TOOLS screen

Home → TOOLS: সব tool-এর ✓/✗। arm64-তে সব ✓।
অন্য CPU হলে IMPORT TOOLCHAIN FILE থেকে aapt2 import করুন (১ বার)।
zipalign import না করলেও Java fallback auto align করে।

## ৯. coding থাকলে app-এ convert করা (সবচেয়ে গুরুত্বপূর্ণ)

Android app = শুধু Java না, ৩টা জিনিস লাগে:
1. AndroidManifest.xml (পরিচয়পত্র), 2. Java file(s), 3. res/ (design)।
নতুন project-এ ৩টাই auto থাকে — আপনার কাজ সঠিক জায়গায় code বসানো।

### CASE A — SINGLE Java file (যেমন MyCode.java)

১. + NEW PROJECT বানান (package যেমন com.example.myapp মনে রাখুন)।
২. OPEN → ☰ → MainActivity.java খুলুন।
৩. ২টা নিয়ম মেনে আপনার code paste করুন:
   - নিয়ম ১: প্রথম লাইন project-এর package হতে হবে (package com.example.myapp;)
   - নিয়ম ২: file নাম = class নাম (MainActivity class → MainActivity.java file)

আপনার file-এ package/com.test.hello বা class MyCode থাকলে ওই ২টা বদলে
project-এর package + MainActivity করুন, বাকি code একই → Save → Build → Install।

মিলিয়ে নিন: setContentView(R.layout.x) থাকলে res/layout/x.xml আছে কিনা;
R.string.y থাকলে strings.xml-এ y আছে কিনা; import androidx থাকলে
Settings-এ AppCompat টিক দিন।

### CASE B — অনেক Java file

প্রতিটা .java একই folder-এ (src/main/java/...) রাখুন, প্রথম লাইন package ঠিক করুন।
নতুন Activity থাকলে Manifest-এ যোগ করুন: activity android:name=".SecondActivity"।
নিয়ম: Java-তে যত Activity, Manifest-এ তত activity। layout xml → res/layout/-এ,
string → strings.xml-এ (এক নাম দুবার না), ছবি → drawable/assets-এ → Save → Build।

### CASE C — .zip project থাকলে

Home → IMPORT → .zip বেছে দিন → OPEN → Build।
নিজের project দিতে: card ⋮ → Export → Share।

### CASE D — শুধু layout XML থাকলে

res/layout/activity_main.xml-এ paste করুন। Material view হলে Settings-এ
AppCompat+Material টিক দিন, না হলে সাধারণ view দিয়ে test করুন।

### jar/aar থাকলে

libs/ folder-এ রাখুন, Java-তে import করলেই compile+dex দুটোতে যাবে।
Kotlin lib হলে প্রথম build-এ ১ বার internet লাগবে, তারপর offline।

### প্রথমবার ৩ মিনিটের test

1. Hello + com.test.hello project → কিছু না বদলে Build → Install (toolchain OK কিনা)।
2. Hello লেখা বদলে নিজের লেখা → Save → Build → Install।
3. নতুন লেখা দেখা গেলে CASE A অনুযায়ী নিজের code বসান।

## ১০. Error হলে

- Invalid package name → com.example.myapp দিন (ছোট হাত, ২+ অংশ)
- Manifest missing → project নতুন বানান
- No Java source → MainActivity.java আছে কিনা দেখুন
- needs D8 dexer / DX minSdk 26+ → Settings-এ D8 বা SWITCH TO D8 বোতাম
- attribute X not found → AppCompat টিক বা সাধারণ view
- declared more than once → এক নাম দুই file-এ, একটা মুছুন
- AAPT2 cannot run → TOOLS থেকে aapt2 import
- Alias not found → keystore alias/password ঠিক করুন বা custom বন্ধ করুন

## ১১. প্রতিদিনের shortcut

TOOLS-এ ✓ দেখুন → Save → Build (Save না চাপলে পুরনো code build হবে!) →
card ⋮ → Export (backup/Share) → Version Code বাড়ান (1→2→3)।

## ১২. এক নজরে flow

HOME (+ NEW PROJECT) → EDITOR (code + Save) → SETTINGS (D8 + SAVE) → BUILD → INSTALL!
নিজের code হলে: package ঠিক → সঠিক folder-এ paste → Manifest-এ Activity → Build।

*File: HOW_TO_USE_BN.md — শুধু গাইড যোগ হলো, logic-এ বদল হয়নি।*

