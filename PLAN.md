# Lumi v1 plan

A personal Android reader for manhwa and manhua, for you and maybe a few friends. Novels and recaps come right after v1. The look is in [DESIGN.md](DESIGN.md). This page covers everything else, and it answers that file's "Still open" section.

**v1 is done when you've used only Lumi for two weeks.**

## What v1 does

1. **Sources:** paste a link, see its list, pick which to add. Lumi comes with none.
2. **Search:** all sources at once, with matches from your own library first.
3. **Library:** the comic page from the design.
4. **Reader:** one long strip with the chapter map, zoom, auto-scroll and exact resume.
5. **Downloads:** the next 5 chapters over Wi-Fi, deleted once read, kept if the series is pinned.
6. **Alerts:** new chapters, checked in the background.
7. **Backup:** a file every night in a folder you choose, and restore from it.

## How it's built

- Kotlin and Jetpack Compose, for phones with Android 10 or newer. App text in English.
- Everything is stored on the phone. No server and no accounts.
- A new app, not a Mihon fork. It borrows Mihon's plugin interface and networking from stable release v0.21.3, with credit (Apache-2.0). That release accepts plugin versions 1.4 and 1.6.
- Long images are drawn in tiles, so long chapters don't fill the phone's memory.

## Design points now settled

| Point | Decision |
|---|---|
| Cover crops | Favour the upper part. Hold a panel to adjust by dragging. No heads sticking out |
| Wide panels | AniList banner if there is one, otherwise the cropped cover. Sends series titles to AniList |
| Titles | Heavy, wide Anek Latin with an ink outline, three lines at most |
| Large libraries | No filter in v1 |
| Adding a series | "Where are you?" sheet. Earlier chapters are marked read, and downloads start from there |
| Source safety text | Says sources run inside Lumi, so add only ones you trust |
| Release days | Estimated from past dates, like "about every 7 days" |
| Backup time | "Overnight", because Android doesn't guarantee exact times |

## Build order

Riskiest first. Each step ends with something you can try.

| Step | You can try | It works when |
|---|---|---|
| 1. Plugin engine | A bare app that opens a chapter | A Mihon-format plugin loads and its pages show |
| 2. Reader | Reading for real | A very long chapter scrolls smoothly and reopens at the same spot |
| 3. Library and series pages | Your own series on the comic page | About 20 real covers look right. If not, add face detection |
| 4. Sources and search | Adding everything yourself | One broken source doesn't stop the others |
| 5. Downloads, alerts, backup | Reading offline | Chapters open in airplane mode, and a restore brings everything back |
| 6. Finish | The two weeks | Night mode, empty screens and errors match the design |

I test with a small source I write myself, with drawn pages. You add and try the real ones.

## Risks

- **Plugin format changes.** Mihon's next version already drops 1.4. Lumi will need updates to keep up.
- **Sources break or vanish.** Lumi shows which one failed and keeps downloaded chapters readable.
- **Some phones stop background work.** Alerts can arrive late. "Check now" always works.

## Not in v1

Novels, recaps, AniList tracking, Suwayomi, in-app updates, tablets, and importing an old library. Recaps get their own round of questions first: which AI writes them, what it costs, and whether novel text leaves your phone.

I don't write or choose plugins for scan sites, and Lumi doesn't get around paywalls.

## Needed to start

- A private GitHub repo named Lumi. The `design-benchmark` folder stays out of it.
- Downloads to this PC: the app's libraries, and an Android emulator image for my tests.
- Your phone on a USB cable from step 1, because reader feel can't be judged on an emulator.
