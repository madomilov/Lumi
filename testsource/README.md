# Test sources

Two small sources for trying Lumi without any real site. They're built with the official plugin kits,
so they load exactly like real plugins do.

- `lib14`: plugin version 1.4, the older style that reads web pages.
- `lib16`: plugin version 1.6, the newer style.
- `shared`: the pretend site they both use. It answers inside the app, never goes online, and draws
  every cover and page itself.

`lib14` also has one of each kind of source setting. The server address `https://broken.invalid` stops it from
starting, and one with `nowhere` in it is refused.

One chapter is there to break things: chapter 3 of "Rust" has a page 14,000 pixels tall.

## Novels

`novels/site.mjs` is a made-up site with made-up novels, and `novels/lumi-test.js` is a source for it in LNReader's
format. The site has to run on the PC, and the phone has to reach it:

```
node testsource/novels/site.mjs
adb reverse tcp:8766 tcp:8766
```

Then paste `http://localhost:8766/plugins.json` in Lumi. That only works in debug builds, because others refuse
addresses without encryption. The first lines of `site.mjs` say how to play a new day, a site that's down or a slow one.
The tests in `NovelTest` need the site too, and are skipped without it.
