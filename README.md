# Lumi

A personal Android reader for manhwa and manhua. It comes without any sources: you add your own.

- [PLAN.md](PLAN.md): what version 1 does and the order it's built in.
- [DESIGN.md](DESIGN.md): how it looks and behaves.
- [NOTICE](NOTICE): the parts that come from Mihon, with credit.

## Build

Needs JDK 21 (the one inside Android Studio works) and the Android SDK.

```
tools/gradle.sh :app:assembleDebug          # the app
tools/gradle.sh :app:testDebugUnitTest      # tests on the PC, and screenshots in build/screenshots
tools/gradle.sh :app:connectedDebugAndroidTest   # tests on a phone. Removes Lumi from it afterwards!
```

To test on a phone without losing its library, install both APKs and run the tests by hand:

```
adb shell am instrument -w app.lumi.test/androidx.test.runner.AndroidJUnitRunner
```

## Folders

| Folder | What's in it |
|---|---|
| `app` | The app |
| `source-api` | The interface that source plugins are written against, from Mihon |
| `testsource` | Two pretend sources with drawn pages, for testing |
| `design` | The clickable prototype and its screenshots |
