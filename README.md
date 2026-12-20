# ShiftGenie — Android App

Native Kotlin WebView wrapper for **https://shiftgenie.sunglobe.co.uk/**
(ShiftGenie — Work Hours Tracker).

**Completely separate from GlobeRing.** Separate repo, separate package
(`com.shiftgenie.app`), separate APK. Nothing is shared with or merged
into the GlobeRing app.

## What the app is

- A WebView that loads the live ShiftGenie site. All features — shift timer,
  history & calendar, monthly invoices, multiple workplaces, reports /
  downloads, paste & photo import, login and email verification — run on
  the site inside the app. Nothing is re-implemented natively.
- Cookies persist (session + 30-day "Remember me"), so login survives restarts.
- File upload works (camera + gallery/file picker) for timetable photo import.
- Downloads (PDF / Excel / CSV / images) go through Android DownloadManager.
- Back button goes back in WebView history; exits only at the home page.
- Pull-to-refresh reloads the site.
- `mailto:` / `tel:` links open the external email / phone app.

## Ads (TEST IDs only — real ads are NOT live)

One banner slot fixed at the **bottom**, below the WebView — it never covers
site content or login buttons. AdMob loads first; if it fails, Meta Audience
Network loads into the **same** slot. Never two banners at once; the slot is
hidden if neither network loads.

To go live, the owner sends three real IDs — replace them in exactly these places:

| Real ID needed | Where to put it |
|---|---|
| AdMob App ID | `app/src/main/AndroidManifest.xml` — meta-data `com.google.android.gms.ads.APPLICATION_ID` |
| AdMob banner unit ID | `app/src/main/java/com/shiftgenie/app/MainActivity.kt` — `ADMOB_BANNER_UNIT_ID` |
| Meta Audience Network banner placement ID | `app/src/main/java/com/shiftgenie/app/MainActivity.kt` — `META_PLACEMENT_ID` |

Current test IDs in the code: AdMob App ID `ca-app-pub-3940256099942544~3347511713`,
AdMob banner `ca-app-pub-3940256099942544/6300978111`, Meta placement
`123456789012345_123456789012345`.

## Build

GitHub Actions (`.github/workflows/build-apk.yml`): JDK 17, AGP 8.7.3,
Kotlin 2.1.0, Gradle 8.9, compileSdk/targetSdk 34, minSdk 24.
`./gradlew assembleRelease` produces the APK, uploaded as artifact
`shiftgenie-apk`.

The release APK is signed with the **debug keystore** so it installs without
a Play Store keystore. It is **NOT Play-Store signed** — a release keystore
+ `.aab` are needed for Play Store publishing.

**Signing (v1.0.3):** one fixed debug keystore is committed as
`app/debug.keystore` (standard Android debug/test key, storepass/keypass
`android`, alias `androiddebugkey`). It is NOT a production secret and must
never be used for Play Store signing. It exists so every build shares the
same signature: earlier builds generated a fresh keystore on every CI run,
so v1.0.0 / v1.0.1 / v1.0.2 all had different signatures and Android
refused to install an update over the previous version ("App not
installed"). v1.0.3 has a new signature, so it must be installed fresh
after uninstalling the old app — this is the last time that is needed;
all builds from v1.0.3 on share this keystore and update in place.

- Package: `com.shiftgenie.app`
- Version: 1.0.3 (versionCode 4)
- Permissions: INTERNET, ACCESS_NETWORK_STATE, CAMERA, READ_MEDIA_IMAGES only.
