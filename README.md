# MyAPK Studio — HTML to APK Builder (100% Phone-Only)

Build real, signed, ad-free, watermark-free **Android `.apk` files** from any HTML file, raw code snippet, multi-file `.zip` web project, or live website URL — directly from your **Android smartphone**, with **zero PC required**.

---

## Project Structure

```text
.
├── builder/
│   └── index.html                     # Standalone zero-CDN mobile builder app UI
├── android-template/
│   ├── app/
│   │   ├── build.gradle.kts           # Android Gradle config (compileSdk 35, minSdk 24, targetSdk 35)
│   │   ├── proguard-rules.pro         # Keeps JavascriptInterface bridge methods intact
│   │   └── src/main/
│   │       ├── AndroidManifest.xml    # Dynamic permissions & orientation patched at build time
│   │       ├── java/com/studio/myapp/MainActivity.kt
│   │       └── res/                   # Adaptive icons, Android 15 edge-to-edge layout, themes
│   ├── scripts/
│   │   └── apply_config.py            # Applies app-config.json, icons, splash & assets
│   ├── build.gradle.kts
│   ├── settings.gradle.kts
│   ├── gradle.properties
│   ├── gradlew / gradlew.bat
│   └── gradle/wrapper/gradle-wrapper.properties
├── .github/workflows/
│   └── build-apk.yml                  # Automated JDK 17 + Android SDK 35 compiler & Release publisher
├── app-config.json                    # Active build config written by builder/index.html
├── icon.png                           # 512×512 PNG launcher icon written by builder/index.html
└── assets/
    └── index.html                     # Starter offline demo web app (tests bridge & downloads)
```

---

## What Makes Generated APKs Production-Ready?

- **Real native Android WebView (`Kotlin`, API 24–35)** — never a renamed `.html` file.
- **Android 15 Edge-to-Edge Safe System Bars** — configured Status Bar & Navigation Bar colors stay crisp on Android 7 through Android 15+.
- **`WebViewAssetLoader` Offline Origin** — serves local HTML/CSS/JS/ZIP assets at `https://appassets.androidplatform.net/assets/www/` for secure context, ES modules, `localStorage`, `IndexedDB`, and zero CORS errors.
- **Blob / Data URL / HTTP(S) Download Bridge** — offline tools (QR generators, photo compressors, PDF builders) save `.png`, `.jpg`, `.pdf`, `.txt`, and `.zip` files directly to your phone's **Downloads** folder using `MediaStore.Downloads` (API 29+) and `Environment.DIRECTORY_DOWNLOADS` (API 24–28).
- **100% Offline Privacy Mode** — toggle removes the `INTERNET` permission completely from `AndroidManifest.xml` and blocks external requests.
- **File Upload + Camera + Permissions** — handles `<input type="file">`, multiple selection, WebRTC Camera/Mic, and GPS geolocation strictly when enabled.
- **Zero Ads, Zero Trackers, Zero Login Walls.**

---

## Step-by-Step Phone-Only Setup (No PC Required)

### Step 1: Put This Repo on GitHub
1. Open **github.com** in Chrome on your Android phone and sign in.
2. Tap **+** → **New repository**.
3. Name it `myapk-studio`, choose **Public** (recommended for free unlimited GitHub Actions minutes & easiest 1-tap APK downloads), and tap **Create repository**.
4. Upload all project files (keeping the exact folder structure, including `.github/workflows/build-apk.yml`) using either:
   - **GitHub Mobile / Web** (`Add file` → `Upload files`), or
   - **Termux** on Android (`git init && git add . && git commit -m "init" && git push`).

### Step 2: Enable GitHub Actions & GitHub Pages
1. Open your repo on GitHub → **Settings** → **Actions** → **General**.
   - Ensure **Allow all actions and reusable workflows** is enabled.
   - Under **Workflow permissions**, select **Read and write permissions** → **Save**.
2. Go to **Settings** → **Pages**.
   - Under **Source**, choose **Deploy from a branch**.
   - Select branch `main` and folder `/ (root)` → **Save**.
3. After ~1 minute, your mobile builder UI will be live at:
   ```text
   https://<your-username>.github.io/myapk-studio/builder/
   ```
   *(Tip: Open it in Chrome → menu `⋮` → **Add to Home screen** so it behaves like a native app!)*

### Step 3: Create a Fine-Grained Personal Access Token
1. Go to **github.com/settings/personal-access-tokens/new**.
2. Set a name like `MyAPK Studio Phone` and pick an expiration date.
3. Under **Repository access**, select **Only select repositories** → choose `myapk-studio`.
4. Under **Permissions → Repository permissions**, set:
   - **Contents:** `Read and write`
   - **Actions:** `Read and write`
   - **Metadata:** `Read-only` (auto-selected)
5. Tap **Generate token** and copy it immediately.

*(Alternative: a classic token with the `repo` scope also works.)*

### Step 4: Connect Once Inside `builder/index.html`
1. Open your `builder/index.html` URL on your phone.
2. Go to tab **4. Build** → tap **Setup**.
3. Enter:
   - **GitHub Username**
   - **Repository Name** (`myapk-studio`)
   - **Personal Access Token**
4. Tap **Test Connection** → verify it says `Connected!` → tap **Save Setup**.

> Your token is stored **strictly inside your phone browser's `localStorage`** and is only sent directly to `https://api.github.com`.

### Step 5: Build & Install Your First APK!
1. **Source:** Paste HTML code, upload `index.html`, upload a `.zip` project, or enter a Website URL.
2. **Design:** Pick your App Icon (auto-resized to crisp `512×512` PNG), shape, theme colors, status bar icon style, and splash screen.
3. **Settings:** Choose orientation, WebView controls, and permissions (keep **100% Offline Mode** ON for pure privacy tools!).
4. **Build:** Tap **Build Real APK**.
5. Watch the live timeline (`Committing` → `Queued` → `Compiling Kotlin & Gradle APK` → `Signing & publishing Release` → `Ready`).
6. Tap the green **Download .APK** button and install directly on Android!

*(You can also trigger builds manually anytime on GitHub mobile web: **Actions** → **Build Android APK** → **Run workflow**.)*

---

## Optional: Persistent Signing Keystore (For Seamless App Updates)

By default, every build generates a clean ephemeral release keystore via `keytool` so your very first build works immediately with **zero setup**.

If you want future builds of the same `packageId` to **update over an already-installed APK** without uninstalling first, add these 4 repository secrets under **Settings → Secrets and variables → Actions**:

| Secret Name | Value |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | Base64-encoded contents of your `.jks` keystore file |
| `ANDROID_KEYSTORE_PASSWORD` | Keystore password |
| `ANDROID_KEY_ALIAS` | Key alias inside the keystore |
| `ANDROID_KEY_PASSWORD` | Key password |

The workflow automatically detects these secrets and signs every release with your persistent key!

---

## Instant Local Testing (Without Waiting for GitHub)

- **Live Mobile Preview:** Tap the phone icon in the top bar to preview **Splash Screen → Status Bar Color → Live HTML/ZIP App → Navigation Bar**.
- **Export Offline PWA (.zip):** In tab **4. Build**, export a standalone PWA bundle containing `index.html`, `manifest.json`, `sw.js`, `icon-512.png`, and `app-config.json`.
- **Saved History:** Tap the clock icon in the top bar to save, reload, export, or import unlimited app configs in `localStorage`.

---

## JavaScript Bridge API (Available Inside Generated APKs)

Your HTML apps can call native Android features safely (always guard with `if (window.MyAPKBridge)`):

```js
// Save any base64 or data URL directly to Downloads
MyAPKBridge.saveBase64File(dataUrl, 'report.pdf', 'application/pdf');

// Save plain text / CSV / JSON directly to Downloads
MyAPKBridge.saveTextFile('Hello Android', 'note.txt', 'text/plain');

// Native Android toast message
MyAPKBridge.showToast('Saved successfully!');

// Haptic vibration (requires Vibration toggle ON)
MyAPKBridge.vibrate(40);

// Read active app-config.json string
const config = JSON.parse(MyAPKBridge.getAppConfig());
```

Standard `<a download="file.png" href="blob:...">` and `data:` links are also intercepted automatically and saved cleanly to `Downloads/`.
