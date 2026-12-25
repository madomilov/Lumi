# Decisions made while building

Choices Claude made where PLAN.md and DESIGN.md left room. Say so if you want any of them changed.

## Step 1: plugin engine

- **Sources that need a "are you human" check:** Mihon solves these automatically. Lumi doesn't, and lets you open the site and pass the check yourself.
- **Chapters a source drops:** they disappear from the list, unless they're downloaded. If a source suddenly answers with no chapters at all, nothing is deleted.
- **Plugin updates:** an update has to be signed by the same maker as the one it replaces, and can't be older.

## Step 2: reader

- **Chapter map in long chapters:** a real chapter is often too long to fit on screen at a width you can see. The map then keeps 40 wide and slides along with your place.
- **Pages that haven't loaded** are blue pencil frames in the strip and in the map.
- **Loading ahead:** the page on screen, the next four and the one before.
- **Going to the next chapter with the button** marks the one you left as read, like in the prototype.
- **The same chapter from two translators** counts as one: next skips the copy, and reading one marks both.
- **"48 of 61"** is the place in the list, not the chapter number, because sources skip numbers.
- **Swiping during auto-scroll** moves the page and auto-scroll carries on. A tap stops it.

## Step 3: library and series pages

- **No face detection.** I looked at the covers of 20 popular manhwa and manhua (from AniList) in their panels. Cropping towards the upper part keeps the faces in view on all of them except one, where a head is cut slightly. Hold a panel and choose "Move the picture" to fix one like that.
- **Wide panels** show the AniList banner when the title matches exactly, otherwise the cover. 17 of the 20 had one. Lumi asks once per series, and again after 30 days if there was none.
- **Finished series aren't checked** for new chapters, unless you open their page.
- **Changing the source** searches your other sources for the same title. Chapters are matched by number, so what you read stays read.
- **Removing a series** keeps what you read. Adding it again picks up where you were.
