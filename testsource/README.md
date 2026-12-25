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
