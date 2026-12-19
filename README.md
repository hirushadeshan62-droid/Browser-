# Sandy

A small Android web browser (Kotlin, no external libraries). Dark gold theme, 3D buttons.
All text inside the app is English. Sinhala appears only in news headlines.

## What it does
- Tabs (normal and private), tab sleep after 5 min, unload after 30 min, session restore
- Home page: search box, speed dials, Sinhala News / Hip-Hop / New Releases cards with pictures
- Shield: simple tracker blocking and link cleaning (utm_*, fbclid ...)
- Bookmarks, history, find in page, desktop site, dark mode for sites
- Profile (name + photo) stored on the phone only
- In-app updater: checks version.json in the public Sandy-updates repo

## Files (app/src/main/java/com/lightbrowser/app)
- MainActivity.kt: main screen, tabs, WebView setup, dialogs (menu, tabs, account, settings)
- HomeView.kt: new-tab page and news cards
- Feeds.kt: RSS/Atom/YouTube feed download and parsing, image loader (Images)
- Store.kt: everything saved on the phone (settings, bookmarks, history, tabs, sources, news cache)
- Shield.kt: tracker list, link cleaning, address-to-URL logic
- Ui.kt: colours and the 3D button look, round avatar
- Tab.kt: one tab
- Updater.kt: update check, download and install prompt

## Build
GitHub Actions (.github/workflows/build.yml) builds debug and release APKs
with Gradle 8.9 and JDK 17 and pushes them to the "apk" branch.
The app is signed with a key kept in this private repo (not documented here).

## Notes
- minSdk 26 (Android 8), targetSdk 34
- Version is bumped automatically by the release script on the developer's phone
