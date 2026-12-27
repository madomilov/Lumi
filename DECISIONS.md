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
- **No source or link is built in.** You paste a link once. Lumi keeps it as soon as the list opens, and it's in your backup.
- **Only https links** can add sources, because a source runs inside Lumi. Once added, a source may still read a site that only has http, because some sites do.
- **What a list promises has to match what arrives:** the file's name and signature are checked before anything in it runs.
- **Lumi remembers a list** as soon as it opens, even if you add nothing (since 0.3.1; before, only after adding something). Lists stand under "Your lists" on the Sources page, also when there are no sources yet, and in the Add window. They show the name the list gives itself. Lumi looks there for updates when you open Sources, once an hour at most. Updates wait for your tap.
- **When a site wants to check that you're a person,** Lumi opens the site inside the app and you pass the check yourself. Lumi never solves these on its own.
- **The same series on several sources** is one search result, matched by exact title.
- **Two or more failing sources** share one line above the results, with a "Show" link.

## Step 5: downloads, alerts and backup

**Downloads**
- "Wi-Fi" means any connection Android doesn't count as limited. A phone hotspot counts as mobile data.
- Android decides the exact moment, so a download can start a little later when Lumi is closed. There's no permanent notification while it loads. After ten minutes Android may stop it, and it carries on later.
- The five boxes on the Downloads page show the series' cover, like in the design. Pages from the chapters could spoil them.
- A chapter you delete by hand doesn't come back by itself. You can download it again from its menu.
- You can also download any single chapter from its menu, further ahead than the next five.
- If you skip ahead, downloads from before that point stay until you read or delete them.
- Lumi stops downloading when the phone has less than 500 MB free.
- Changing a series to another source moves its downloads along.
- If a source fails twice, Lumi leaves it alone and tries again later. Opening Lumi or tapping "Try again now" tries right away.

**Alerts**
- Lumi looks every 6 hours. You can change that to 1, 12 or 24.
- It keeps looking with alerts turned off, because the "new" marks and the downloads need it.
- Tapping an alert opens the new chapter if you had read everything before it. Otherwise it opens the series page, so it can't spoil anything.
- Android's question about alerts comes once, after you add your first series.

**Backup**
- A backup is one zip file with your library, progress, settings and sources. Downloaded chapters aren't in it.
- Without a choice from you, it goes to Documents/Lumi on the phone. That doesn't help if you lose the phone, so pick a folder that syncs.
- Lumi keeps one backup a day for the last 7 days, and never backs up an empty library.
- After you install Lumi again, Android hides the old backups from it. "Pick a backup file" opens the right folder.
- Restoring replaces everything, and can be undone until you restore again or close the message.
- If the nightly backup fails, only the Settings page says so.

## Step 6: finish

- Every screen was compared with the design's screenshots, by day and by night, on a Galaxy S24.
- When all sources fail for the same reason, Search shows the reason once, with "Try again".
- A search result says when you already have that series from another source.
- With 1,000 chapters or more, the reader's bottom bar shows only the place, because "1104 of 2103" doesn't fit.
- Lumi stays upright when you turn the phone. The design is for a phone held upright.
- Turning alerts on for one series also turns on the main switch in Settings. If Android blocks Lumi's alerts, Lumi says so instead of promising one.
- When you add a source from a file, the file picker opens in Downloads.
- The app is signed with a key of its own, kept outside this repo. The first versions were signed with the key of the PC they were built on. That key vouches for the new one, so phones take the change as a normal update and the library stays.

## After your first day with it

- **What you tap goes first.** Most sources allow two or three requests a second and count covers and pages too. Chapters and searches no longer wait behind covers and downloads: at most three covers or two downloads from the same source are ahead of you. The limits themselves stay, because sites block apps that ignore them.
- **"Where are you?"** has the number field and the keyboard before the chapters are there. If you tap Add early, Lumi adds it once they arrive.
- **Chapters come before the details** the first time a series loads. On many sites those are two requests.
- **Searches are remembered for ten minutes**, and series you looked at stay loaded for a day. While you type on, results that still fit stay on the screen.
- **No loading ahead** of series you haven't tapped. It would be faster still, but it sends sites many requests for nothing.

## When you're caught up with everything

- **Suggestions come from AniList's readers**, who say what goes with a series. Lumi sends AniList the titles in your library and nothing else, and never how far you are. You can switch suggestions off in Settings. The wide pictures still come from AniList then.
- **Every series you read has one voice.** Otherwise Solo Leveling would decide everything. What several of your series agree on comes first, and one you barely started counts less.
- **Only what one of your sources has.** Lumi searches up to four sources, the ones you use most first, and only in languages you already read. The title has to match exactly, so now and then it misses one that goes by another name.
- **It looks when three or fewer chapters are left** in your whole library, so the suggestions are there when you finish. What it finds is kept for a week and also shows without internet.
- **Novels and adult series** are never suggested.
- **"Not for me"** is for good, but you can undo it right away. It's part of your backup.
- **The library stays at the top** when the panels change places. Before, it could jump down along with the series you had just finished.
- **Long titles** now stay inside narrow panels.

## A source's own settings

- **Where:** tap a source, then Settings. After you add a source that has some, the message at the bottom leads there too. Sources without settings don't show it.
- **They work as soon as you leave the page.** Many sources read their settings only when they start, so Lumi starts the source afresh. No need to close the app, even if a source says so.
- **Settings a source can't start with** are undone, and Lumi says so. Otherwise the source would be gone, and its settings page with it.
- **Backups** include what you set, but no passwords, tokens or cookies, because a backup is a plain file that may sync somewhere. After a restore you type those again.
- **The text and the checks** come from the source, so some of it may read differently from the rest of Lumi.

## New versions of Lumi

- **They come from this repo's releases on GitHub.** Lumi asks GitHub when it starts, and once a day at most while it stays open. It sends nothing about you. You can also look yourself, at the bottom of Settings.
- **You hear about a new version once.** After that it waits at the top of Settings, so it never gets in the way of reading.
- **Android asks before it installs.** The first time, you also have to allow Lumi to install apps. Your library, progress and downloads stay.
- **A file that isn't a newer Lumi is thrown away,** and Android refuses one that isn't signed with Lumi's key.
- **The first public version is 0.2.1.** `tools/release.sh` builds the file for a release and signs it with Lumi's own key, which is kept outside the repo.

## Novels

**Where chapters come from**
- **Novels that get new chapters every day come from sources**, like comics do. You paste the link to a list or to one source on the same page. Lumi reads the format of LNReader, the best-known app for novels, so sources that were made for it work here too.
- **EPUB files are for books you already own.** They suit finished books, so they came second.
- **Lumi still comes without any source**, and a book that's locked to another app stays locked.
- **A novel source runs in a sealed box**: Android's own JavaScript sandbox. It can't see your library, your files or other sources. Lumi loads the pages for it.
- **A novel with thousands of chapters** is only asked for what's new. For most sites that's two or three pages per check, not thirty.

**The library**
- **Comics and Novels** are two sides of the Library and of Downloads. Lumi remembers which one was open. Search looks through both, and says "Novel on" where it is one, because many comics share their name with the novel they were made from. Those never count as the same.
- **Swiping sideways changes between comics and novels** from anywhere on the page (since 0.3.1), and each side stays where you scrolled to. The buttons still work. On the shelf itself a swipe moves the books, and with the first book in front, a swipe back goes to the comics. One that starts further along stops at the first book, so flicking through the shelf never leaves it by accident.
- **File names in lists can have any characters.** LNReader's own list has names like `Name[theme].js`, and 0.3.0 refused the whole list because of them.
- **What you're reading stands in front** on the shelf, then novels with new chapters, then the rest. Ones you're caught up with stand at the end, in ink.
- **A spine** is as thick as the novel is long, and takes its colour from the cover.
- **While you swipe**, books move in a straight line. In the clickable version a closing book drifted away and came back.

**A novel's page**
- **Chapters start at your place**, because nobody wants to scroll past 1,600 of them. "Go to chapter" takes a number, also in the reader.
- **There's no Pin.** Chapters you've read stay anyway, because text is small. "Download every chapter" in the menu keeps all of it on the phone, and new ones join.

**The reader**
- **Lumi draws the text itself.** Every chapter is laid out before it shows, so your place is exact to the line, and it stays when you change the size or the font.
- **What a site adds around the text** is left out: scripts, ads, buttons and odd fonts. Headings, italics, quotes, pauses and pictures stay.
- **Three fonts:** Literata for books, Lumi's own, and Atkinson Hyperlegible Next, which was made to be easy to read. The last one has no Cyrillic, so such text falls back to Android's font.

**Downloads**
- **The next 50 chapters**, one after the other with a short pause. Fifty at once would look like an attack to a site.

**Files**
- **Lumi keeps its own copy**, and deletes it when you remove the novel. Your file is never touched.
- **Files that belong together** become one novel, in the right order. Lumi tells by the series named inside, or by the same title and writer with different numbers. You can change it before you add them.
- **Copies aren't in backups**, because a backup should stay small. After a restore on another phone, the novel's page asks for the file, and your place is still there. Lumi refuses if the files have fewer chapters than before, because you'd lose what you read.
- **Suggestions and wide pictures** from AniList are only for comics. No novel's title is sent there.

## The new shelf, own covers and speed (0.3.2)

**The shelf**
- **The wall behind the books is the front book's cover**, huge, in its own colour and printed in dots. It reaches up behind the clock like the comics do, and changes as you flick through. Dots because printed comics have them, so both sides feel like one app.
- **Grey covers get a stronger colour**, the one there's most of on them, because the wall would be dull otherwise. A book you're caught up with has a grey wall, since colour always means there's something to read.
- **The novels slide over the comics** with a slanted edge, like the gap between two panels. The header stays still, and only the blue marker moves.

**How a book looks**
- **Hold a book and tap "Change how it looks".** Every change shows on the shelf right away, and is kept when you close it.
- **The cover:** the one it came with, your own picture, or plain cloth in a colour.
- **The spine:** automatic, a colour, a strip of the cover, or your own picture, which you can drag and zoom. So a book can look like the one you have at home.
- **The name on the spine** can be shorter or hidden. With your own picture it starts hidden, because a real spine has its name on it already.
- **Comics can have your own picture too**, in the menu that used to say "Move the picture".
- **"Restore defaults" always brings everything back.** The original cover is kept apart, so a source that changes its cover never overwrites yours.
- **Your pictures are copied into Lumi**, smaller, and they're in backups. Deleting the photo changes nothing. Android only shows Lumi the pictures you pick.

**Speed**
- **The clock and Android's buttons come back at once** when you leave a chapter. They used to wait for the page to appear and then pushed all of it down.
- **Nothing moves when they come or go**, because every page leaves room for them all the time.
- **Going back is quicker than going in**, and the tabs at the bottom change without any effect.
- **Lumi tells Android which of its own code to prepare** when it's installed. Otherwise it's slowest right after an update.

**Reading**
- **Long chapters don't jump any more.** Lumi keeps three chapters open. When it let go of the oldest one and that had more than about 100 parts, the list lost its place and landed near the end of the next chapter. Now it finds the exact line again, and only lets chapters go while nothing moves.

**Reading notes**
- **Lumi notes which chapter you read, when and for how long**, for a look back at the year later. Nothing shows them yet. They stay on the phone and in your backups.
- **Only real reading counts:** at most three minutes for a spot where nothing moves, and nothing under five seconds. After half an hour away, the same chapter gets a new note.

## Marinating and Dropped (0.3.3)

**Where they are**
- **Two panels at the end of the library**, one for each, on the comics and on the novels side. They're only there when something is in them.
- **Hold a cover** for "Let it marinate" and "Drop it". Both are also behind the three dots on a series' page, and both can be undone.

**Marinating**
- **You choose how many chapters to save up**, from four numbers above what's there already. Lumi says about how long that takes.
- **The cover is black and white, and its colour rises from below** with every chapter, because colour always means there's something to read.
- **Nothing is said and nothing new downloads** until there are enough. Then there's one alert, the series goes back to the page with "11 ready", and its next chapters download.
- **It stays on the page until all of them are read.** After that it marinates again with the same number, until you stop it.
- **A story that ends is ready at once**, however few chapters there are, because no more will come. Once it's read, it's an ordinary finished series.
- **The one alert comes even if that series' own alerts are off**, because you asked for it by choosing a number. The main switch in Settings still counts.

**Dropped**
- **The panel falls off the page.** Its cover lies in the pile, pale and crooked. "Pick it up" brings it back.
- **Lumi doesn't ask its source any more**, and deletes its downloads. What you read stays, and so does your place.
- **It isn't used for suggestions**, and isn't suggested again either.

**Reading notes**
- **They now have how far you scrolled**, in metres on the phone's glass, up and down. Jumping with the slider doesn't count. Lumi also remembers when you dropped something. Both are for the look back at the year.

## Read later (0.3.4)

- **For a series you want to read one day.** "Read later" is next to "Add to library" on its page, next to "Add" in Search, and in the menu of a suggestion. A series that's in the library already, but not started, has "Read it later" in its menu.
- **It has its own panel at the end of the library**, beside Marinating and Dropped, on the comics and on the novels side. With three panels, see 0.3.7. Its covers are in colour, because all of it is still to be read, and have a bookmark in them.
- **Nothing downloads, nobody gets an alert, and its source isn't asked** while it waits. Its own page still loads the newest chapters when you open it.
- **Reading a chapter to its end puts it on the page.** Looking into one doesn't, so you can try a series and leave it where it is. Marking a chapter as read counts as well.
- **What came out while it waited isn't new.** Otherwise the first check would send an alert about dozens of old chapters.
- **"Add to library" asks where you are**, as it always does, for a series you read somewhere else in the meantime.

## Finished (0.3.5)

- **A comic goes to "Finished" by itself** once its source says the story is over and every chapter is read. Before, it stayed under "Caught up", which says "Waiting for new chapters", and those covers piled up between the ones that really do get new chapters.
- **It's the fourth panel at the end of the library**, beside Read later, Marinating and Dropped. With all four, they're two by two. Its covers are straight, side by side and black and white, because there's nothing left to read.
- **Nothing is saved about it.** Lumi works it out from what the source says and what's read, so it goes back to the page by itself when a new chapter turns up, and there's nothing to undo.
- **Cancelled series count too**, because no more will come, and say "Cancelled" on the page. A series on a break doesn't.
- **Only comics.** Finished novels stay on the shelf, where read books belong. They already stand at the end there and say "Finished".
- **A source that never says a story is over** leaves it under "Caught up". Finished series still aren't checked for new chapters, so a second season shows up when you open the series.
- **"Change the picture" is in the menu there too**, because a finished series had it before, in its panel on the page.

## More reliable (0.3.6)

A night of looking for bugs. What Lumi does stayed the same, but a few things had to be decided for it.

**Backups**
- **A restore changes everything or nothing.** Downloads are put aside for a minute, so "Undo" brings them back too.
- **An empty library is never saved**, not even with "Back up now". It would take the place of that day's good backup.
- **A nightly backup that fails waits for the next night**, also when Lumi is opened meanwhile. Settings say what went wrong, and "Back up now" always works.
- **A source that can't be read during a restore stays on the phone**, as long as the backup has it too.
- **An EPUB with fewer chapters than the restored novel has is refused**, because the rest would lose what was read. For a novel that was removed, only if something was read in them.
- **Alerts go away with a restore**, because they could open something else afterwards.
- **A backup without reading notes leaves the ones on the phone.** It's from before Lumi took them, so it says nothing about them.

**New chapters**
- **A second translation of a chapter you have isn't new**, and it's read if the first one is. Two translations count as one wherever Lumi counts chapters.
- **The same number twice from the same translator is two chapters.** Some sites count from 1 again in every season. Reading one leaves the other alone, and both are counted, downloaded and opened. Two translations of such seasons go together in order, but only when both have as many of them. Otherwise nothing is guessed. A translation that comes later belongs to the season it's listed in, the first to the first.
- **Without a translator's name nobody can tell.** Then reading one still marks both, as before, but a new one is told, because hiding a season is worse than one alert too many.
- **Loading a series from another source keeps what was read at both.** Someone may have tried it there before, without adding it.
- **A chapter that only got another address isn't new.** What was read and your place go along, even while it's open. If the same number is there more often than before, the last ones are new.
- **What a check found is told later if Android stops it in the middle.** "Check now" doesn't clear that, but what it shows isn't told again.
- **A series that waited in "Read later" starts without old news.** Only when its chapters were looked up within the last hour, the next one counts as new.
- **A page of a novel's list of chapters that had some and is empty now is an error**, so nothing is deleted for it.

**Reading**
- **The chapter map only looks around.** Going to the end with it doesn't mark the chapter as read.
- **A chapter you pick from the list opens afresh**, at your place in it, and the one you leave stays as it was. "Next" still marks it as read.
- **A page that's missing or damaged on the phone keeps its place**, and "Try again" loads it from the source. The exact place on it stays as it was until someone scrolls, and Lumi goes there once the page is there.
- **Lumi comes back to the chapter that was on screen** when Android closed it, not to the one that was opened first.
- **A chapter that's marked as read outside the library is remembered**, like one that was opened.

**Downloads**
- **During a pause, only chapters you ask for one by one load.**

## Three places, page markers and quiet alerts (0.3.7)

- **With three panels at the end of the library, the first one is tall** and the other two stand beside it, one above the other. Before, it had the whole width, and a few covers left half of it empty. Up to three covers fill the tall one, each in its own slice: the newest in Read later, the nearest to done in Marinating.
- **A novel's new chapters are on a blue page marker behind the book**, which sticks out above it. The speech bubble lay on the cover and hid part of it. Comics keep their bubble, because there it belongs to the panel.
- **New chapters are only mentioned when they're close**: with at most 10 others to read before them. In chapter 3 of 3000, two more at the end don't matter. Before that point it only says how many there are to read, and the series doesn't move forward because of them. This counts for comics and novels, in the library and in Search. The list of chapters still says "New" next to each one.
- **Alerts follow the same rule**, so they stay quiet until you're close to the newest chapter. What came out in the meantime isn't told afterwards. An alert after marinating always comes, and "Check now" always says what it found. Settings say it, and so does the bell on a series that's far behind.
