# Lumi

A personal Android reader for manhwa, manhua and novels. It comes without any sources: you add your own. Novels can also come from EPUB files.

- [PLAN.md](PLAN.md): what version 1 does and the order it's built in.
- [DESIGN.md](DESIGN.md): how it looks and behaves.
- [DECISIONS.md](DECISIONS.md): what was decided while building it, and why.
- [NOTICE](NOTICE): the parts that come from other projects, with credit.

## Build

Needs JDK 21 (the one inside Android Studio works) and the Android SDK.

```
tools/gradle.sh :app:assembleDebug          # the app
tools/gradle.sh :app:testDebugUnitTest      # tests on the PC, and screenshots in build/screenshots
tools/gradle.sh :app:connectedDebugAndroidTest   # tests on a phone. Removes Lumi from it afterwards!
```

`tools/release.sh` builds the version that goes to phones. It needs Lumi's signing key, which isn't in this repo. Lumi finds new versions in the releases here, so each one is tagged like `v0.2.0` and has the app file attached.

To test on a phone without losing its library, install both APKs and run the tests by hand:

```
adb shell am instrument -w app.lumi.test/androidx.test.runner.AndroidJUnitRunner
```

## Folders

| Folder | What's in it |
|---|---|
| `app` | The app |
| `source-api` | The interface that source plugins are written against, from Mihon |
| `testsource` | Two pretend sources with drawn pages and a made-up site with novels, for testing |
| `tools/novel-runtime` | The libraries that novel sources expect, packed into the app with `npm ci --ignore-scripts && npm run build` |
| `design` | The clickable prototype and its screenshots |
