# Lumi design

This is the chosen look and behaviour for Lumi, a personal Android reader for manhwa and manhua. Novels come after v1. It was picked on 2026-12-25 from five prototypes.

**Start here**

- [design/lumi-prototype.html](design/lumi-prototype.html): the chosen design, clickable. Where this page and the prototype disagree, the prototype is right.
- [design/screenshots/](design/screenshots/): every main screen at 412 × 915.
- [design/novel-shelf-idea.html](design/novel-shelf-idea.html): a different prototype, kept only for its bookshelf. See "Later: novels".

Add `#new` to the prototype's address to see it as a new user, or `#sample` to reset it.

## What is decided

- This look, for the whole app.
- The bookshelf from the other prototype is an idea for novels, after v1.

Everything under "Still open" needs an answer from the user before or while building.

## The idea

Lumi follows how a comic page gets made. The state of a series shows in how it is drawn:

| State | Looks like |
|---|---|
| Something to read | Full colour |
| Caught up | Black and white ink |
| Not here yet (loading, not downloaded, empty) | Blue pencil sketch |

Use this rule everywhere: library, series page, downloads, reader loading and empty screens. When a new chapter arrives, the panel turns from ink to colour over about 1.1 seconds.

The rest of the interface stays white, black and one light blue, so the covers bring the colour.

## Colours

| Name | Day | Night | Used for |
|---|---|---|---|
| paper | `#FFFFFF` | `#0E1929` | Backgrounds, and the gaps between panels |
| ink | `#15131C` | `#EFF7FB` | Text, borders, main buttons |
| ink2 | `#5B5767` | `#A6B8C8` | Secondary text |
| line | `#15131C` | `#0E1929` | Outlines around art |
| wash | `#E6F3F9` | `#1B2C42` | Soft buttons, chips |
| blue | `#9FD8EE` | `#9FD8EE` | Anything selected or switched on |
| blueink | `#17607F` | `#9FD8EE` | Links, focus, progress |
| hair | `#D3DEE5` | `#2C4058` | Thin dividers |
| sheet | `#FFFFFF` | `#16243A` | Bottom sheets |
| danger | `#B01E24` | `#FF8F8A` | Errors, removing things |
| pencil | `#3F9FC4` | `#6FC0DE` | Blue pencil lines |

Text on blue is always `#15131C`. Settings offer Day, Night and Match phone.

## Type

- **Anek Latin** (Google Fonts, variable weight and width) for the whole interface.
  - Headings: weight 800, width 118%, line height 1.08. Page titles 32, section titles 20 to 22.
  - Body: 16, weight 450. Row titles 17, weight 650. Small text 14.5.
  - Chapter numbers: 25, weight 800, width 85%, so long numbers fit.
  - The Lumi name: 23, weight 800, width 125%, in a white box with an ink border.
- **Shantell Sans**, weight 750, only inside speech bubbles such as "3 new".
- Sentence case everywhere. No all-caps labels.

## Shapes

- Square corners everywhere. The only round shapes are speech bubbles.
- Borders are 2.5 thick in ink. Outlines around library panels are 3.
- Slants come from comic panels. Buttons have a slanted right edge (11 in), the selected tab is a skewed blue block (14°), slider handles are skewed (10°), and bottom sheets have a slanted top edge (24).
- No shadows as decoration.
- Touch targets are at least 44, main buttons at least 50 high.
- Icons are 24, square-ended lines, 2.1 thick.

## Motion

- Movement answers something the user did. Nothing moves by itself for decoration.
- Easing `cubic-bezier(.2,.8,.2,1)`: 0.18 to 0.24 s for controls, 0.28 s for sheets, 0.3 s for a cover growing into its series page.
- Respect Android's setting for removing animations.

## Screens

Four tabs at the bottom: Library, Search, Downloads, Sources. The tab bar is hidden on the series page, in settings and in the reader.

### Library

![Library](design/screenshots/01-library.png)

One long comic page with slanted panels and gaps of 7.

1. **Top panel**, about 58% of the space above the tab bar (430 to 500): the series read most recently that still has something to read. It shows the chapter and a white Continue button. Lumi's name and the settings button sit on top of it.
2. **Series with something to read**, new chapters first, then most recently read. Rows alternate between two panels (262 high) and one wide panel (206 high). A speech bubble says how many chapters are new. Without new ones, small text says how many are left.
3. **"Caught up"** heading with a Check now button, then the finished series in black and white, up to three in a row.

The layout is built from the list, so it works for any number of series. Hold a panel for quick options.

Empty library: a blue pencil sketch of the page, one line of explanation, and the button for the next step: add a source, then find a series. "Restore from a backup" is there too.

### Series page

![Series page](design/screenshots/04-series.png)

- Cover across the top (480 high) with a slanted bottom edge. It is black and white when caught up.
- Main button: Start, Read or Continue with the chapter number. If the series isn't in the library, it is "Add to library", with "Read chapter 1 first" below.
- Three toggles: In library, Pin, Alerts.
- Description, the source it loads from (can be changed), then chapters. Newest first by default.
- Read chapters are grey and thin. Unread ones are bold. Rows also show New, the date, "On phone", and progress if started.

### Reader

![Reader with controls](design/screenshots/07-reader-controls.png)

- One continuous vertical strip. The next chapter follows on after a short "End of chapter" break, which also says whether the chapter was deleted from the phone or kept because it's pinned.
- Controls show when a chapter opens and hide when scrolling starts. A tap shows or hides them. Double-tap zooms to 2×, and again to go back.
- **Chapter map**: a miniature of the whole chapter on the right, at most 52 wide, with a frame around the part on screen. Drag it to move.
- With the controls hidden, a 4-wide line on the right edge shows progress.
- Bottom bar: previous chapter, chapter list, auto-scroll, next chapter.
- Settings: white, grey or black background, brightness, warm light, strip width, auto-scroll speed, flow into the next chapter, tap top or bottom to move (off by default), keep screen on.
- Pages that are still loading show as blue pencil frames.
- The position is saved all the time, so Continue returns to the same spot.

### Search

![Search](design/screenshots/09-search.png)

Searches all active sources at once, and results arrive source by source. If one source fails, a line says so and offers "Try again" while the other results stay. Chips limit the search to one source. Before typing, it shows recent searches and what's new on the sources.

### Downloads

![Downloads](design/screenshots/10-downloads.png)

Each series has five boxes, one for each of the next chapters, filled with art from that chapter. A dashed blue pencil box fills from the top as it downloads. The page also has the total size, "Only over Wi-Fi" and Pause.

### Sources

![Sources](design/screenshots/11-sources.png)

A list with a switch for each source, its languages and how many library series use it. When a source is off, its series stay in the library and only downloaded chapters open. New users see a blue pencil plug, "Lumi can't read anything yet" and "Add a source".

### Settings

Appearance, new-chapter alerts (one main switch, plus one on each series page), how often to check, daily backup with folder, back up now, restore, and reader settings. The "This prototype" section doesn't belong in the real app.

## Words

Short, plain and specific: "The last 3 are ready", "Read and deleted from this phone". Buttons say what they do. Errors say what happened and how to fix it.

## Still open

These come from differences between the prototype and a real app. The suggestions are Claude's, not decisions.

1. **Real covers are flat images.** The prototype draws its covers in code, in separate layers, so faces are always well placed, titles never get cut off, and heads can stick out of a panel. Real covers from sources are usually tall images with the title already printed on them. Slanted and wide panels will crop them, sometimes through a face or the title. *Suggestion: detect faces on the phone to choose the crop, let the user adjust it by hand, and leave out the heads that stick out in v1.*
2. **Series titles.** The prototype gives every series its own lettering. Real series only come with a plain text title. *Suggestion: use heavy, wide Anek Latin with an ink outline on every panel.*
3. **Large libraries.** The prototype was only shown with nine series. One long page may get slow to look through with 50 or more. *Suggestion: add a filter or a compact view once that's a real problem.*

## Later: novels

![Bookshelf idea](design/screenshots/novel-shelf-idea.png)

After v1, novels could use the bookshelf from the other prototype, so comics are pages and novels are books. The user liked it and called it a "maybe".

- Series stand as book spines. The front one opens to its full cover, and the number of new chapters sits on top.
- *Claude's suggestions for fitting it to this design:* use the colour, ink and pencil rule for the spines, keep this page's type and borders, don't tint the whole screen in the series' colour, and keep a grid of all covers below, since only about four books fit on screen.
