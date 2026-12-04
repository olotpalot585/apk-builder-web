# APK Builder Web — সম্পূর্ণ বাংলা সেটআপ গাইড

ওয়েবসাইটে user তার **ওয়েবসাইটের লিংক** বা **নিজের Java কোডের ZIP** দিলে সিস্টেমটা
**native Android APK** বানিয়ে দেয় — বিনামূল্যে, GitHub Actions দিয়ে build হয়।
বিজ্ঞাপন (AdMob), Push Notification (Firebase), নিজের icon, splash screen ও
release signing-এর ব্যবস্থাও আছে।

---

## এটা কীভাবে কাজ করে

```
User (browser)
   │  1. ওয়েবসাইট লিংক + অ্যাপের নাম দেয়
   ▼
Java Server (এই ফোল্ডারের কোড)
   │  2. WebView app-এর সম্পূর্ণ Android project তৈরি করে
   │  3. GitHub API দিয়ে আপনার repo-তে push করে (projects/{id}/)
   │  4. GitHub Actions workflow ট্রিগার করে
   ▼
GitHub Actions (ফ্রি build machine)
   │  5. Gradle দিয়ে APK build করে
   │  6. APK artifact হিসেবে রাখে
   ▼
Java Server
   │  7. Artifact download করে
   ▼
User  → "⬇️ APK ডাউনলোড করো" বোতাম → অ্যাপ install!
```

Build শেষ হলে server স্বয়ংক্রিয়ভাবে repo থেকে প্রজেক্ট ফাইলগুলো **মুছে দেয়** — repo পরিষ্কার থাকে।

---

## যা যা লাগবে

| জিনিস | কোথা থেকে |
|---|---|
| JDK 17+ | https://adoptium.net |
| GitHub অ্যাকাউন্ট | https://github.com/signup |
| Personal Access Token | https://github.com/settings/tokens |

---

## সেটআপ (মাত্র ৫ ধাপ)

### ধাপ ১ — GitHub repo বানান
https://github.com/new → নাম দিন `apk-builds` → **Private** রাখুন → Create。
(README ছাড়া খালি repo হলেও চলবে।)

### ধাপ ২ — Personal Access Token বানান
https://github.com/settings/tokens → **Generate new token (classic)**:
- Note: `apk-builder-web`
- Expiration: আপনার পছন্দমতো
- Scopes: ✅ **repo** + ✅ **workflow**

টোকেনটা কপি করে রাখুন (`ghp_...`)।

### ধাপ ৩ — সেটিং ফাইল
`config.properties.example` কপি করে **`config.properties`** নাম দিন, ভেতরে:
```properties
server.port=4567
github.token=ghp_আপনারটোকেন
github.repo=আপনার-ইউজারনেম/apk-builds
github.branch=main
```

### ধাপ ৪ — চালু করুন
`run.bat` ডাবল-ক্লিক করুন (বা টার্মিনালে):
```
run.bat
```
প্রথমবার চালু হলে server নিজেই আপনার repo-তে build workflow ফাইল বসিয়ে দেবে।

### ধাপ ৫ — ব্যবহার
Browser-এ খুলুন: **http://localhost:4567**
- ওয়েবসাইট লিংক, অ্যাপের নাম, প্যাকেজ নেম দিন
- চাইলে AdMob ID / google-services.json দিন
- 🔨 APK বানাও → ৩–৬ মিনিট অপেক্ষা → ⬇️ ডাউনলোড → ফোনে install

---

## বিজ্ঞাপন (AdMob) — বিস্তারিত

- চেকবক্স দিলে অ্যাপে **ব্যানার বিজ্ঞাপন** যোগ হয় (নিচে)।
- ID খালি দিলে Google-এর **test ID** বসে (শুধু টেস্টের জন্য — আসল আয় নয়)।
- আসল আয়ের জন্য https://apps.admob.com থেকে:
  - **App ID** (`ca-app-pub-xxx~yyy`) — form-এর AdMob App ID-তে
  - **Banner Unit ID** (`ca-app-pub-xxx/yyy`) — form-এর Banner Unit ID-তে

## Push Notification (Firebase) — বিস্তারিত

1. https://console.firebase.google.com → প্রজেক্ট বানান
2. Project settings → Your apps → **Android app** যোগ করুন
3. **Package name হিসেবে সেই নামটাই দিন যেটা user form-এ দিয়েছে**
4. `google-services.json` ডাউনলোড করে form-এ আপলোড করুন
5. Notification পাঠাতে: Firebase Console → Messaging → New campaign

---

## ফোল্ডার স্ট্রাকচার

```
webbuilder/
├── run.bat                        ← চালানোর স্ক্রিপ্ট
├── config.properties.example     ← সেটিং টেমপ্লেট
├── src/com/apkbuilder/web/
│   ├── Main.java                 ← HTTP server + API routes (website + source মোড)
│   ├── Config.java               ← config.properties
│   ├── GitHubService.java        ← GitHub API (push/dispatch/poll/download)
│   ├── Workflow.java             ← Actions workflow YAML
│   ├── WebViewTemplate.java      ← ওয়েবসাইট → WebView app প্রজেক্ট জেনারেটর
│   ├── SourceTemplate.java       ← কোড ZIP → native app প্রজেক্ট জেনারেটর
│   ├── IconScaler.java           ← user icon/splash ছবি scale (ImageIO)
│   ├── Signing.java              ← release signing (Gradle block + keystore)
│   ├── BuildRequest.java         ← build request ডেটা
│   ├── BuildJobManager.java      ← job state + polling + persistence + email notify
│   ├── Auth.java                 ← user login (PBKDF2) + session + users.json
│   ├── Mailer.java               ← Gmail SMTP client (কোনো লাইব্রেরি ছাড়াই)
│   ├── JsonUtil.java             ← JSON parse/write
│   └── PngUtil.java              ← PNG এনকোডার (icon জেনারেট)
└── public/
    ├── index.html                ← বাংলা UI
    ├── style.css
    └── app.js
```

---

## বর্তমান সীমাবদ্ধতা (v1)

- ওয়েবসাইট টা WebView-এ দেখায় — ওয়েবসাইটের ডিজাইনটাই অ্যাপে দেখায়
- একসাথে অনেক build করলে GitHub free tier-এর সীমা (২০ concurrent job) মাথায় রাখুন

---

## 🎨 ধাপ ৩: Icon, Splash ও Release Signing

ওয়েবসাইটে এখন **২টা নতুন সেকশন** আছে (দুই মোডেই কাজ করে):

### অ্যাপ সাজান (icon ও splash)

| অপশন | কী হয় |
|---|---|
| **নিজের icon দিন** | যেকোনো সাইজের PNG/JPG → সিস্টেম center-crop + scale করে **সব ডেনসিটির launcher icon** (mdpi→xxxhdpi) বানিয়ে দেয় |
| **Splash screen** | অ্যাপ খুললে ২ সেকেন্ড লোগো/ছবি দেখায়, তারপর মূল activity-তে যায়। ছবি না দিলে app icon দেখায়। Background রঙ দেওয়া যায় (যেমন `#FFFFFF`) |

- কোড মোডে: form-এর icon সবচেয়ে অগ্রাধিকার পায় → user-এর ZIP-এর `mipmap-*/ic_launcher` → অটো জেনারেট
- Splash ছবি সর্বোচ্চ ৪৮০px-এ scale হয়ে `drawable/splash.png` হয়

### Release Signing (Play Store-এর জন্য)

- ✅ চেক করে keystore (`.jks`/`.keystore`) + password + key alias দিন (key password খালি দিলে keystore password ধরা হয়)
- সিস্টেম project-এ `app/release.keystore` ও `app/release-sign.properties` বসায়
- Gradle নিজে থেকেই শনাক্ত করে — থাকলে **`assembleRelease`** (signed APK), না থাকলে **`assembleDebug`** হয়
- Build শেষে cleanup করে আপনার repo থেকে keystore ও password **স্বয়ংক্রিয়ভাবে মুছে যায়**

> ⚠️ **নিরাপত্তা নোট:** তথ্যগুলো build-এর সময়েই ব্যবহার হয় ও পরে মুছে ফেলা হয়, তবুও ব্যক্তিগত main keystore না দিয়ে আলাদা release keystore ব্যবহার করাই ভালো। Public repo ব্যবহার করলে signing চালু করবেন না।

### Play Store-এ দেওয়ার সময়

✅ **ধাপ ৪ থেকে App Bundle (.aab) সমর্থিত** — Release signing চালু করলে build শেষে **APK ও AAB দুটোই** ডাউনলোড পাওয়া যায় (ওয়েবসাইট ও ইমেইল — দুই জায়গাতেই)। AAB সরাসরি Play Console-এ আপলোড করা যায়।

---

## বর্তমান সীমাবদ্ধতা (v1)

- ওয়েবসাইট টা WebView-এ দেখায় — ওয়েবসাইটের ডিজাইনটাই অ্যাপে দেখায়
- একসাথে অনেক build করলে GitHub free tier-এর সীমা (২০ concurrent job) মাথায় রাখুন
- Release signing-এ keystore ও password সাময়িকভাবে আপনার (private) repo-তে যায় — build শেষে মুছে যায়

---

## 📂 ধাপ ২: নিজের কোড → APK (কোড মোড)

ওয়েবসাইটে **📂 কোড → APK** ট্যাবে user নিজের Java কোডের ZIP আপলোড করে
সত্যিকারের native app build করতে পারে।

### ZIP-এ কী কী দিতে পারেন

```
আমার-কোড.zip
├── com/example/myapp/MainActivity.java    ← package ফোল্ডারসহ (বা
├── MainActivity.java                        package ঘোষণা থাকলে সাজানো হবে)
├── res/                                   ← ঐচ্ছিক: layout, drawable, strings…
│   ├── layout/activity_main.xml
│   └── drawable/icon.png
├── assets/                                ← ঐচ্ছিক
├── libs/                                  ← ঐচ্ছিক: jar/aar লাইব্রেরি
└── যেকোনো জায়গায় AndroidManifest.xml     ← বাদ যাবে, সিস্টেম বানাবে
```

### সিস্টেম যা যা করে

- `.java` ফাইলের **package declaration** পড়ে সঠিক ফোল্ডারে বসায়
- কোন class **Activity/AppCompatActivity extends** করে সেটা খুঁজে ম্যানিফেস্টে রাখে
  (নামে "Main" আছে এমনটা launcher হয়)
- পুরনো **`android.support.*`** import গুলো স্বয়ংক্রিয়ভাবে **androidx**-এ convert করে
- Material design ব্যবহার শনাক্ত করলে দরকারি dependency যোগ করে
- `libs/`-এর jar/aar গুলো dependency হিসেবে যোগ করে
- user-এর `res/`-এর `strings.xml`/`colors.xml`-এ যা দরকারি সেটা (app_name, AdMob ID) যোগ করে — বাকিটা না ভেঙে
- user নিজের launcher icon দিলে (`mipmap-*/ic_launcher.png`) সেটাই ব্যবহার হয়
- **Ads (AdMob)** ও **Push (Firebase)** অপশন ওয়েবসাইট মোডের মতোই কাজ করে

### নিয়ম ও সীমা

- অন্তত **একটা Activity** class থাকতে হবে, নাহলে বাংলা error দেখাবে
- **Kotlin (.kt) এখনো সমর্থিত নয়** — থাকলে জানিয়ে দেয়
- ZIP সর্বোচ্চ **৪০ MB**
- user-এর নিজের AndroidManifest.xml / Gradle ফাইল **উপেক্ষা করা হয়** — সিস্টেম নিজের বানানোটা ব্যবহার করে (extra permission/receiver লাগলে পরের ধাপে সমর্থন আসবে)
- APK debug-signed

### কোডে ভুল থাকলে

Build ব্যর্থ হলে GitHub Actions-এর log-এ সত্যিকারের compiler error (ফাইল:লাইন সহ) দেখা যাবে।

---

## 🔐📧 ধাপ ৪: Login, Email Notification, AAB, Statistics ও Public Hosting

### ১. User Login

- ওয়েবসাইট খুললে প্রথমে **অ্যাকাউন্ট কার্ড** — নতুন হলে "নতুন অ্যাকাউন্ট", আগে থেকে থাকলে **Login**
- Password **PBKDF2WithHmacSHA256** দিয়ে hash হয়ে `data/users.json`-এ সেভ হয় — password কখনো সরাসরি সেভ হয় না
- Session `APKSESS` cookie-তে ৭ দিন থাকে
- Build করতে হলে **login বাধ্যতামূলক** — প্রত্যেক user শুধু নিজের build দেখে/নামায়

### ২. Email Notification (Gmail) 📧

Build শেষ হলে (সফল বা ব্যর্থ) user-এর ইমেইলে **ডাউনলোড লিংক** যায় — browser বন্ধ করলেও ঠিকই যাবে, কারণ server নিজে background-এ build-এর অবস্থা দেখে।

**Gmail সেটআপ (একবারই করতে হয়):**

1. আপনার Google অ্যাকাউন্টে **2-Step Verification** চালু করুন: https://myaccount.google.com/security
2. https://myaccount.google.com/apppasswords থেকে **App Password** বানান (Mail + Other) → ১৬ অক্ষরের password পাবেন
3. `config.properties`-এ:
   ```properties
   mail.user=আপনারgmail@gmail.com
   mail.password=১৬অক্ষরের-app-password
   public.base.url=https://apk.yourdomain.com
   ```
4. Server restart দিন

> ⚠️ সাধারণ Gmail password দিয়ে SMTP login হবে **না** — অবশ্যই App Password লাগবে।
> ইমেইলের লিংকে `?token=...` থাকে — user **login ছাড়াই যেকোনো ডিভাইস থেকে** ডাউনলোড করতে পারবে। লিংকটা রিস্টার্টের পরেও কাজ করে (token সেভ থাকে)।

### ৩. App Bundle (.aab)

- Release signing ✅ করলে workflow `assembleRelease bundleRelease` চালায়
- Build শেষে: **⬇️ APK** এবং **📦 AAB** — দুটো বোতামই আসবে (ওয়েবসাইট + ইমেইল)
- Signing ছাড়া build-এ শুধু debug APK হয় (AAB নেই)

### ৪. Statistics 📊

- প্রত্যেক user **"আমার Builds"** কার্ডে নিজের হিসাব দেখে: মোট / সফল / ব্যর্থ / আজকের / চলছে — সাথে পুরনো সব build-এর তালিকা ও ডাউনলোড বোতাম
- Admin হিসাব: `config.properties`-এ `admin.password=কিছুএকটা` দিলে:
  ```
  GET /api/admin/stats?key=কিছুএকটা
  → {"total":..,"success":..,"failed":..,"active":..,"signed":..,"users":..}
  ```
- সব তথ্য `data/jobs.json`-এ সেভ থাকে — server restart হলেও ইতিহাস ও ডাউনলোড লিংক কাজ করে

### ৫. Public Hosting (HTTPS + ডোমেইন) 🌐

`config.properties`-এ `public.base.url` ইমেইলের লিংকের জন্য ব্যবহার হয়। Hosting-এর ৩টা পথ:

**পথ A — VPS-এ সরাসরি HTTPS (built-in):**
```bash
# Ubuntu VPS-এ (ডোমেইনের DNS A record → server-এর IP)
sudo apt install openjdk-17-jdk certbot
sudo certbot certonly --standalone -d apk.yourdomain.com

# Let's Encrypt cert → PKCS12 keystore
openssl pkcs12 -export \
  -in /etc/letsencrypt/live/apk.yourdomain.com/fullchain.pem \
  -inkey /etc/letsencrypt/live/apk.yourdomain.com/privkey.pem \
  -out /opt/apkbuilder/cert.p12 -name apkbuilder

# config.properties:
#   server.port=8443
#   ssl.keystore=/opt/apkbuilder/cert.p12
#   ssl.password=openssl-এ দেওয়া password
#   public.base.url=https://apk.yourdomain.com:8443
```
চালু রাখতে systemd service বানান (নিচে)।

**পথ B — nginx reverse proxy (সবচেয়ে সহজ):**
```nginx
server {
    listen 443 ssl;
    server_name apk.yourdomain.com;
    ssl_certificate     /etc/letsencrypt/live/apk.yourdomain.com/fullchain.pem;
    ssl_certificate_key /etc/letsencrypt/live/apk.yourdomain.com/privkey.pem;

    client_max_body_size 64m;   # ZIP upload (৪০ MB সীমার জন্য)
    location / {
        proxy_pass http://127.0.0.1:4567;
        proxy_set_header Host $host;
    }
}
```
এ ক্ষেত্রে `ssl.keystore` খালি রাখুন (server HTTP-তেই চলবে, HTTPS nginx দেবে), শুধু `public.base.url=https://apk.yourdomain.com` দিন।

**পথ C — Cloudflare Tunnel (IP/VPS ছাড়াই ফ্রি):**
```bash
cloudflared tunnel --url http://localhost:4567
```
দেওয়া `trycloudflare.com` লিংকটাই `public.base.url`-এ বসান।

**systemd service (`/etc/systemd/system/apkbuilder.service`):**
```ini
[Unit]
Description=APK Builder Web
After=network.target

[Service]
WorkingDirectory=/opt/apkbuilder
ExecStart=/usr/bin/java -cp classes com.apkbuilder.web.Main
Restart=always
User=apkbuilder

[Install]
WantedBy=multi-user.target
```
`sudo systemctl enable --now apkbuilder`

> ⚠️ `config.properties` ও `data/` ফোল্ডারে token, mail password ও password-hash থাকে — ফাইল permission শুধু নিজের জন্য রাখুন (`chmod 600`)।

### ৬. নতুন config keys (সারসংক্ষেপ)

| Key | কাজ |
|---|---|
| `mail.user`, `mail.password` | Gmail + App Password — খালি হলে email বন্ধ |
| `public.base.url` | ইমেইলের ডাউনলোড লিংকের base URL |
| `ssl.keystore`, `ssl.password` | built-in HTTPS (PKCS12) — খালি হলে HTTP |
| `admin.password` | `/api/admin/stats?key=` — খালি হলে admin API বন্ধ |

---

## পরের ধাপ (প্ল্যান)

- Build-এর হিসাবে চার্ট/গ্রাফ
- একাধিক admin / user management panel
- Build history-তে artifact retention-এর চেয়ে বেশি সময় রাখা (GitHub free artifact ৩০ দিন থাকে)

