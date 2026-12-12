# WebView App (Kotlin, native shell)

One codebase → an Android app for any website. Change **`app.properties`**, build, upload.

## 1. Point it at your site

Edit `app.properties`:

```properties
APP_NAME=Moxera Agencies
APPLICATION_ID=com.moxeraagencies.app
START_URL=https://moxeraagencies.com/register
ALLOWED_HOSTS=moxeraagencies.com
PRIMARY_COLOR=#0F766E
```

For another client, change those 5 lines (new `APPLICATION_ID` each time) and rebuild.
Bad values (http://, wrong colour, bad domain) stop the build with a clear message.

## 2. Build

**Android Studio:** File › Open › this folder › Run ▶ (debug) or Build › Generate Signed App Bundle.

**Command line:**
```bash
./gradlew assembleDebug          # app/build/outputs/apk/debug/app-debug.apk
./gradlew bundleRelease          # app/build/outputs/bundle/release/app-release.aab  (needs keystore.properties)
```

**GitHub Actions (no Android Studio needed):** push to `main` → Actions tab → download `debug-apk`.
For a signed Play Store `.aab`, add repo secrets:

| Secret | Value |
|---|---|
| `KEYSTORE_BASE64` | `base64 -w0 release.jks` |
| `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` | your keystore details |
| `GOOGLE_SERVICES_JSON` | `base64 -w0 google-services.json` (optional, push) |

Keep `release.jks` and its passwords safe — losing them means you can't update the app (unless Play App Signing is on, which it is by default for new apps).

## 3. Push notifications (optional)

1. Firebase console → add Android app with your `APPLICATION_ID` → download `google-services.json` into `app/`.
2. Rebuild. Push switches on automatically; the app subscribes to topic **`all`**.
3. Send from Firebase › Messaging. Add custom data `url=https://moxeraagencies.com/...` to open a page on tap (only your own domains are accepted).

No `google-services.json` = app builds and runs with push off.

## 4. Ads (Google AdMob, optional)

1. Create the app at https://apps.admob.com (after it's live on Play, link the store listing).
2. Create a **Banner** unit (and optionally an **Interstitial**).
3. Fill `app.properties`:
   ```properties
   ADMOB_APP_ID=ca-app-pub-XXXXXXXXXXXXXXXX~XXXXXXXXXX
   ADMOB_BANNER_ID=ca-app-pub-XXXXXXXXXXXXXXXX/XXXXXXXXXX
   ADMOB_INTERSTITIAL_ID=
   INTERSTITIAL_EVERY=0
   ```
4. Host `https://yourdomain.com/app-ads.txt` with the line AdMob gives you.

- Empty `ADMOB_APP_ID` = the ads SDK isn't even compiled in (no AD_ID permission, simpler Data safety form).
- Debug builds always show Google **test** ads. Never tap your own live ads — AdMob bans accounts for it.
- Consent popup for EU/UK users is built in (Google UMP); "Privacy settings" appears in the menu when required.
- Banner hides while the keyboard is open (prevents accidental taps).
- Interstitial: only between page loads, never in the first 2 minutes, at least 2 minutes apart.
- With ads on, declare **"Contains ads"** and **Advertising ID** in Play Console.

## What's native (helps pass Play's Minimum Functionality review)

- Splash screen (Android 12+ API), brand colour
- Native top bar with refresh + share, optional bottom navigation (`NAV_ITEMS`)
- Pull-to-refresh, top progress bar
- Native offline screen with auto-reload when the connection returns
- File upload incl. camera, downloads to the Downloads folder with notification
- Phone, email, WhatsApp, Maps and payment-app links open the right app
- Push notifications + permission sheet (Android 13+)
- Back button moves through page history; links to your site open the app (App Links)
- Edge-to-edge layout, keyboard-aware forms, dark mode

## Security built in

- HTTPS only (cleartext blocked, system CAs only), bad certificates are refused, never bypassed
- Only `ALLOWED_HOSTS` load inside the app; everything else goes to the browser
- `javascript:`, `file:`, `content:`, `data:` navigation blocked; `intent://` links stripped of component/selector
- No `@JavascriptInterface` — web pages can't call native code
- File/content access off, mixed content off, Safe Browsing on, third-party cookies off
- Web pages can't use camera/mic/location; camera upload uses a private FileProvider folder
- Session cookies only sent with downloads from your own domains
- Push/deep-link URLs re-validated before loading
- No backup of cookies or web storage; WebView debugging only in debug builds
- Release build minified (R8)

## App Links (optional)

To open `https://moxeraagencies.com/...` links straight in the app, host
`https://moxeraagencies.com/.well-known/assetlinks.json` with your package name and the
SHA-256 from Play Console › Setup › App signing.

## Play Store checklist

- `targetSdk 36` (required for new apps since 31 Aug 2026) — already set
- Upload the `.aab`, not the APK
- Privacy policy URL, Data safety form, content rating
- New personal developer accounts: closed test with 12+ testers for 14 days before production
- Bump `VERSION_CODE` for every upload
- Only wrap a site you own or have written permission for

## Change the icon

Replace `app/src/main/res/drawable/ic_launcher_foreground.xml` (white logo, 108dp, keep it inside the middle 66dp), or in Android Studio: right-click `res` › New › Image Asset.
