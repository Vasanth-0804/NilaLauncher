# Nila Launcher — iPhone-style launcher for Samsung

An Android launcher that gives a Samsung (One UI) phone the iPhone look and controls:

- **Home Screen** – 4×6 grid of squircle (iOS-shaped) icons, frosted dock with 4 apps, page dots
- **Jiggle mode** – touch & hold → icons wobble, drag to move (across pages and into the dock), “−” to remove, **Done** to finish
- **App Library** – last page; smart folders (Suggestions, Recently Added, Social, Entertainment…), tap the small icons to open a folder, tap the search bar for an A–Z list
- **Search** – swipe down in the middle of the Home Screen
- **Control Center** – swipe down from the top-right corner (on Home, and in every app once the Island service is on). Wi-Fi, mobile data, Bluetooth, airplane, music, rotation lock, screen cast, brightness, volume, Do Not Disturb, flashlight, timer, calculator, camera
- **Dynamic Island** – a black pill around the punch-hole camera, over every app: music (album art + moving bars; touch & hold to expand with play/pause/skip), calls (incoming answer/decline, ongoing timer), charging, silent/ring switch, optional notifications

No external libraries — only the Android framework (minSdk 28 / Android 9, targetSdk 35).

---

## 1A. Build the APK on GitHub (nothing to install)

1. Go to https://github.com and sign up / log in (free).
2. Top-right **+** → **New repository** → name it `NilaLauncher` → **Create repository**.
3. On the new repo page click **uploading an existing file**.
4. Unzip `NilaLauncher-v2.zip`, open the `NilaLauncher` folder, select **everything inside it**
   (`.github`, `app`, `gradle`, `gradlew`, `build.gradle.kts`, … ) and drag it onto the GitHub page.
   Drag the *contents*, not the outer folder. (Mac: press Cmd+Shift+. in Finder to see `.github`.)
5. Click **Commit changes**.
6. Open the **Actions** tab. “Build APK” starts by itself (if asked, click *I understand… enable workflows*,
   then *Build APK → Run workflow*). Wait 5–10 minutes for the green tick.
7. Click the finished run → scroll to **Artifacts** → **NilaLauncher-APK** → it downloads a zip with `app-debug.apk` inside.
8. Send `app-debug.apk` to the phone and install it (step 2 below).

If the run shows a red ✗, open it and screenshot the red step.

## 1B. Or build the APK in Android Studio (on a computer)

1. Install **Android Studio** (free): https://developer.android.com/studio
2. Unzip `NilaLauncher-v2.zip`.
3. Android Studio → **Open** → choose the `NilaLauncher` folder (the one with `settings.gradle.kts`).
4. Wait for “Gradle sync” to finish (first time downloads ~1 GB; needs internet).
   - If it offers to **upgrade the Android Gradle Plugin**, click *Upgrade* / accept — that is fine.
   - If it says the Gradle JDK is incompatible: *Settings → Build, Execution, Deployment → Build Tools → Gradle → Gradle JDK* → pick **jbr-21** (or any JDK 17/21).
5. Menu **Build → Build App Bundle(s) / APK(s) → Build APK(s)**.
6. When it finishes, click **locate** — the file is `app/build/outputs/apk/debug/app-debug.apk`.

## 2. Install on the Samsung phone

**Option A – USB (easiest):** Phone → Settings → About phone → Software information → tap *Build number* 7 times → back → Developer options → turn on **USB debugging**. Connect the cable, allow the prompt on the phone, then press the green **▶ Run** button in Android Studio.

**Option B – copy the APK:** send `app-debug.apk` to the phone (Drive, WhatsApp to yourself, cable), open it in *My Files*, allow “Install unknown apps” for that app when asked, tap **Install**.

## 3. Turn everything on (on the phone)

Open the **Nila Settings** app and go down the *SETUP* list:

| Row | What it does |
|---|---|
| Set as Home app | Makes Nila your launcher (Home button opens it) |
| Dynamic Island & Control Center | Accessibility → *Installed apps* → **Nila Dynamic Island** → On |
| Music & calls in the Island | Notification access → Nila → Allow |
| Brightness & rotation lock | “Modify system settings” → Allow |
| Do Not Disturb toggle | Do Not Disturb access → Nila → Allow |

> **“Restricted setting” message?** Android blocks Accessibility/Notification access for apps installed from an APK.
> Fix: Settings → Apps → Nila Launcher → **⋮** (top right) → **Allow restricted settings** → then turn it on again.

Recommended Samsung settings for the full iPhone feel:
- Settings → Display → **Navigation bar → Swipe gestures** (swipe up to go Home, like iPhone)
- Pick a wallpaper you like (Nila uses your current wallpaper)

## 4. Using it

- Swipe left/right: pages. Last page: App Library (the dock slides away, like iOS)
- Swipe down (middle): Search. Swipe down (top-right): Control Center. Swipe up or tap empty space to close it
- Touch & hold an app or empty space: jiggle mode → drag apps, drop into dock, “−” to remove from Home (app stays in the App Library) or delete
- Hold an app at the screen edge while dragging to move it to the next page (a new page is created after the last one)
- App Library: touch & hold an app → *Add to Home Screen*
- Island: tap the music pill to open the player; touch & hold to expand controls; swipe up to dismiss

## What a launcher can’t change (Samsung system UI)

Lock screen, notification shade, Recents screen and the Settings app belong to One UI and can’t be replaced without root.
Samsung’s free **Good Lock** app (Galaxy Store) can restyle them: **LockStar** (lock screen), **QuickStar** (status bar & quick panel).

## Project layout

```
app/src/main/java/com/nila/launcher/
  core/      AppRepo (apps, icons, categories), IconFactory (squircle icons), Prefs, UI helpers
  home/      HomeActivity, pager, grid/dock, jiggle + drag & drop, App Library
  search/    SearchActivity (Spotlight + App Library A–Z)
  control/   ControlCenterActivity + tiles
  island/    IslandService (overlay), IslandView (the pill), NotifService (music/calls)
  settings/  SettingsActivity (setup + options)
```
