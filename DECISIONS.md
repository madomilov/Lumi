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

## Step 4: sources and search

- **Three list formats** work: the old one (`index.min.json`), and the new one as JSON or as zipped Protobuf. They're Mihon's, so any list made for Mihon should open. A direct link to a single source file works too.
- **Only https links** can add sources, because a source runs inside Lumi. Once added, a source may still read a site that only has http, because some sites do.
- **What a list promises has to match what arrives:** the file's name and signature are checked before anything in it runs.
- **Lumi remembers a list** after you add something from it, and looks there for updates when you open Sources, once an hour at most. Updates wait for your tap.
- **When a site wants to check that you're a person,** Lumi opens the site inside the app and you pass the check yourself. Lumi never solves these on its own.
- **The same series on several sources** is one search result, matched by exact title.
- **Two or more failing sources** share one line above the results, with a "Show" link.
