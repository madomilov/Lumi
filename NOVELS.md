# Novels: research and questions

This is what I found on 25 December 2026, how novels would fit Lumi, and what you decided the same day. They were built after that: [DECISIONS.md](DECISIONS.md) says how.

## What you decided

| Question | Answer |
|---|---|
| Q24 Where chapters come from | LNReader plugins first, because the novels you follow get new chapters every day. EPUB files second, for finished books |
| Q25 Bookshelf | Yes, in Lumi's style, with a Comics / Novels switch. A clickable version comes before any app code |
| Q26 Scroll or pages | Scroll, flowing into the next chapter |
| Q27 Text settings | Text size, line spacing, margins, three fonts |
| Q28 Chapters on the phone | The next 50, and read ones are kept |
| Q29 to Q32 Recaps | **On hold.** You'll think about them later. Nothing about them gets built, and no novel text leaves the phone |
| Q33 When | Sooner than after the two weeks, so novels start now, next to your testing of comics |

The questions below stay as they were asked, so the reasons aren't lost.

## Your four novels

| Novel | Official ebook in English | Official online |
|---|---|---|
| Shadow Slave | Kindle, sold by WebNovel. [Book 87](https://www.amazon.com/Shadow-Slave-Book-Guiltythree-_-ebook/dp/B0HWP5WC1M) came out on 18 December. The volumes I saw cost $4.99 to $5.99 | WebNovel, still running |
| Supreme Magus | Kindle, sold by WebNovel. [Book 46 of 47](https://www.amazon.com/Supreme-Magus-Book-Legion20-_-ebook/dp/B0GV3T84DT) is listed | WebNovel |
| Lord of the Mysteries | [Yen Press](https://yenpress.com/titles/9798855413779-lord-of-mysteries-vol-1) lists six paperbacks. There is also a [Kindle volume 1](https://www.amazon.com/Lord-Mysteries-Clown-English-Version-ebook/dp/B0GR6WRSDB), but I couldn't tell who publishes it | WebNovel |
| Reverend Insanity | None found | WebNovel. [Wikipedia](https://en.wikipedia.org/wiki/Reverend_Insanity) says it has all 2,334 chapters in English, but an older copy of that page says it stopped at about 1,000. Worth a look on WebNovel |

## Where chapters could come from

1. **Your own EPUB files.** These never break and work offline. The catch is Kindle: Amazon gives buyers an EPUB [only for books sold without copy protection](https://kdp.amazon.com/en_US/help/topic/GDDXGH9VR22ACM8U). I couldn't check whether yours are, but a book's page on Amazon should say.
2. **Source plugins, like comics have.** Mihon's plugins don't do novels. [LNReader](https://github.com/lnreader/lnreader), the best-known novel app, has its own kind: small scripts that return a chapter as text. [Reikai](https://github.com/unseensnick/Reikai) already runs them inside a Kotlin app, so it can be done, and both projects allow reuse with credit.
3. **WebNovel's own site, opened inside Lumi.** Official, but you'd get their reader, not Lumi's, and no recaps. I found no public way for other apps to load its chapters, and its terms page blocked me, so I haven't read its rules.

The limits are the same as for comics. Lumi ships without sources and you add your own. I won't write or pick plugins for sites that copy novels, and I won't get around paid chapters or copy protection.

## How they'd fit Lumi

- **Stays the same:** search, series pages, "Where are you?", alerts, backup, and colour, ink and pencil.
- **New: a text reader.** I'd draw the text with Lumi's own code instead of a web page inside the app. It scrolls as smoothly as comics, reopens at the exact line, and lets you tap a name for a recap. Books with unusual layouts would look simpler than on paper.
- **New: a second plugin engine.** Novel scripts can run sealed off from the rest of Lumi, which is safer than comic plugins.
- **Storage is no problem.** I estimate about 30 MB of text for a 3,000-chapter novel.

## Questions

❓ **Q24** - **Where should chapters come from?**

➡️ EPUB files and LNReader plugins. I build the reader with EPUB first, because it can be tested without depending on a website, then plugins. Files alone wouldn't cover novels that get new chapters every week.

---

❓ **Q25** - **Do novels get the bookshelf?** You called it a "maybe".

➡️ Yes, redrawn in Lumi's style. The Library gets a Comics / Novels switch at the top, with a grid of all covers under the shelf. I show you a clickable version before building it.

---

❓ **Q26** - **Scroll or turn pages?**

➡️ Scroll, flowing into the next chapter like comics do. Turning pages is a second reader to build, so only if you miss it.

---

❓ **Q27** - **Which text settings?**

➡️ Text size, line spacing, margins, and three fonts: a book font, Lumi's own, and one made to be easy to read. White, Grey, Black, brightness and warm light stay as they are.

---

❓ **Q28** - **How many chapters stay on the phone?**

➡️ The next 50, and read ones aren't deleted. Text is tiny, and recaps need the old chapters.

---

❓ **Q29** - **What does a recap do?**

➡️ Two things, both using only chapters you've read. Tap a name to get "who is this again?", and after two weeks away you get a short "previously".

---

❓ **Q30** - **Who writes the recaps?** Google's free on-phone AI [doesn't list the Galaxy S24](https://developers.google.com/ml-kit/genai), so good recaps need an online one.

➡️ Claude Haiku 5.5, with your own API key. At [today's prices](https://platform.claude.com/docs/en/about-claude/pricing) I estimate $1 to $3, once, to take notes on a whole 3,000-chapter novel, and about a cent or less per question. I'd measure that on a real novel first. Friends need their own key. Without one, tapping a name shows its earlier mentions, found on the phone for free.

---

❓ **Q31** - **May novel text leave your phone?** An online AI can't write recaps without it.

➡️ Only for novels where you switch recaps on. Off by default.

---

❓ **Q32** - **What if you start at chapter 1,500?** Recaps only know chapters Lumi has.

➡️ When you switch recaps on, Lumi slowly loads the earlier chapters over Wi-Fi. Until then it says from which chapter it knows the story.

---

❓ **Q33** - **When do we start?**

➡️ After your two weeks with only Lumi for comics. What annoys you there will probably apply to novels too, and it's cheaper to fix once.
