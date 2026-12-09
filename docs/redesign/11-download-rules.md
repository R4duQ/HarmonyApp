# Harmony: Getting Music, the Rules

**Status:** draft for approval. Figma (stage B) starts once this is approved.
**Scope:** the phone app only. The desktop app does not get music.

This document settles *how a person gets music into Harmony*. The engines
stay as they are: SpotiFLAC/Mornye, Soulseek, YouTube → FLAC, provider
order, quality ceilings and three songs at once. What changes is everything
above them: where a download starts, who decides what, where progress
lives, and what every state is called.

It builds on the principles in `03-research-synthesis.md` (P1–P5) and the
copy in `06-ux-copy.md`, and replaces the parts of `05-screens-and-flows.md`
§2.9 (Add), §2.10–2.12 (the Get parts) and §2.14 (Activity) that disagree
with it.

---

## 1. Decisions already taken

| # | Decision |
|---|---|
| 1 | Phone only. |
| 2 | Everything is open to change, including the Add tab. |
| 3 | **Add stays a tab** and becomes search-first. |
| 4 | Harmony picks the source and the quality. The listener can override both one tap deeper, never as a question asked first (P1). |
| 5 | The default quality ceiling is **Hi-Res up to 24-bit / 96 kHz**. Listeners who already saved a format keep it. |
| 6 | Both folders are chosen in **Settings, and only there**: the folder new music is saved to, and the folder shared on Soulseek (upload). |
| 7 | The design goes on a new page, *Descărcare · Redesign*, in the phone's Figma file. |

## 2. What is wrong today

Read from the code (build 194). Not yet tested with people.

| # | Problem | Where | Friction |
|---|---|---|---|
| W1 | You choose Songs, Albums or YouTube link before you search, then the source, then the format. | `GetMusicContent.kt` `ModeAndSource` | F1 |
| W2 | Add's search finds songs only. Only YouTube links are recognised. Albums are a separate search. | `DownloadsScreen.kt:90-99` | F1, F2 |
| W3 | A song, or a Spotify import, stops when you leave its page. | `DownloadsViewModel.kt:2208`, `SpotifyPlaylistTransferViewModel.kt:1023` | F6 |
| W4 | Progress lives in four places with four lifetimes: Activity, Add's "In progress", the Get music page, and each journey's own screen. Activity shows one item, and an album hides a song. | `DownloadStatusCenter.kt:66-76` | F6 |
| W5 | Starting a song while an album runs fails with "busy". | `DownloadEngineGate.kt:81-88` | F3 |
| W6 | The remembered source defaults to Soulseek. Format is chosen in four places. | `MusicDownloadRepository.kt:243` | F1 |
| W7 | A single song is never checked against the library, so it can be downloaded twice. | — | — |
| W8 | Identify, the Discover panel, Keep and album states are English-only. Identify drops the ISRC it found. | `RecognizeScreen.kt:145` | F13 |
| W9 | The download folder and the Soulseek shared folder hide under *Soulseek settings* on the Get music page. Settings points there. | `SoulseekSongs.kt:181-207`, `settings_sources_note` | F2 |

## 3. Journeys

Numbered D1–D7, so they don't clash with the jobs J1–J9 in
`02-user-research.md`. All of them serve J3, J4, J6 or J7.

| # | Journey | Starts from | Taps to start | Harmony decides | Progress | Done | Didn't work |
|---|---|---|---|---|---|---|---|
| D1 | A song I just heard of | Add search | type → **1** (Descarcă on the row) | source, quality, library check | the row, then Activity | row: "Added" + [Play] | row: reason line + one action |
| D2 | A whole album | Add search (album row) or an album page | **1** ("Get album") | edition (the first match), source, quality, which songs are missing | album row "4 of 9", then Activity | "Added to your library" + [Play] | "Partly added (8 of 9)" + [Retry the 1] |
| D3 | A Spotify playlist | paste the link in Add, or *From Spotify* | paste → **1** ("Get 12 missing") | matching, source, quality; creates the playlist at the end | the playlist card, then Activity as one group | "Road Trip is ready: 38 of 40" | the group shows what failed, with retry |
| D4 | A song from a mix | Queue | **1** (Keep) | nothing: it is a copy of the prepared file | the queue row | "Kept" | reason line |
| D5 | A song I identified | the mic in Add's search | listen → **1** | uses the ISRC first, then the text | the result card, then Activity | as D1 | as D1 |
| D6 | A link | paste in Add | paste → **1** | the kind of link; for YouTube, says it is lossy | the link card, then Activity | as D1 | as D1 |
| D7 | A Discover playlist | Discover review step | **1** ("Get the 9 missing") | source and quality, from the same planner | the review card, then Activity | the playlist is complete | the group shows what failed |

## 4. The rules

**R1. One verb.** EN *Get*, RO *Descarcă*, on every button that starts a
download. *Keep* / *Păstrează* stays for the mix, because it is a copy,
not a download. The progress page is called *Downloads* / *Descărcări*.
That is a place, not a verb; it is the only exception to the glossary in
`06-ux-copy.md` §1.

**R2. A tap starts it.** No question before the download starts. Options sit
one tap deeper: the chevron next to Get, or a long press, opens *Get
options*.

**R3. Harmony picks.** One planner (`DownloadPlanner`) decides for every
journey:

| What | Rule |
|---|---|
| Source | SpotiFLAC first, using the engine's provider order. If it finds nothing and Soulseek is connected, Soulseek next, automatically. **Never YouTube on its own.** |
| Quality | Up to the ceiling in Settings: Hi-Res 24/96 for new installs, or the listener's saved format. |
| Dolby Atmos | Never chosen automatically for the main file. The companion Atmos file follows the existing *Dolby Atmos for albums and Discover* setting. |
| Wi-Fi | Follows the Settings switch, which is off by default. |

**R4. An override is for that one download.** *Get options* changes only
the download it was opened from. Lasting choices live in Settings › Adding
music. "Last source used" is no longer remembered, and the Soulseek default
goes away.

**R5. One search.**
- From 3 characters, songs and albums are searched together.
- A pasted link is recognised before any search: YouTube, a Spotify
  playlist, Spotify/Deezer/Tidal track or album links, or a direct `.flac`.
- Results come in this order: the link card, the top result, songs (5, then
  *More*), albums (3, then *More*).
- Results are not hidden behind tabs.

**R6. Say when it is already here.** A song or album you own says *In your
library*, and its action is [Play]. *Get it anyway* lives in *Get options*.
An album with some songs owned says *7 of 9 in your library* and gets only
the missing ones.

**R7. One place for progress.** Activity pill → Activity sheet → Downloads
page. Every other place (a result row, an album page, the Spotify card, the
Discover card, the queue) shows **the same row, with the same words**, as a
mirror. Nothing else keeps its own progress.

**R8. It keeps going.** A download keeps going when you:
- leave the page;
- close the app;
- lose the network (it waits, then continues);
- restart the phone (it continues the next time Harmony runs).

**R9. Order.**
- First asked, first done.
- A song you tapped jumps ahead of group items (an album, playlist or
  Discover) at the next song boundary. It never waits behind a whole album.
- Albums still run one at a time.
- Up to three songs at once, as the engine allows today.

**R10. State words.** These extend `06-ux-copy.md` §8. Each state has an
icon and a word, never colour alone (`04-design-system.md` §1.1).

| State | EN | RO | Tone |
|---|---|---|---|
| Queued | Waiting | În așteptare | muted |
| Finding | Finding it… | Caut… | amber |
| Running | Getting… 34% | Se descarcă… 34% | amber |
| Group running | Getting song 4 of 9 | Se descarcă melodia 4 din 9 | amber |
| Slowed | Slowed by Tidal · continues at 14:32 | Tidal a cerut o pauză · continuă la 14:32 | slate |
| Offline | Waiting for the internet | Aștept internetul | slate |
| Wi-Fi only | Waiting for Wi-Fi | Aștept Wi-Fi | slate |
| Needs you | Needs a quick check | Are nevoie de o verificare rapidă | slate |
| Paused | Paused | Pus pe pauză | muted |
| Added | Added | Adăugat | moss |
| Added lower | Added in CD quality · Hi-Res wasn't available | Adăugat în calitate CD · Hi-Res nu exista | moss + note |
| Owned | In your library | În bibliotecă | moss |
| Partial | Partly added · 8 of 9 | Adăugat parțial · 8 din 9 | wine + moss |
| Failed | Couldn't get it | N-a mers | wine |

**R11. Every failure has three parts:** what happened, what Harmony tried,
and one action. The copy starts from `06-ux-copy.md` §7.1, keyed by the
engine's `SpotiFlacFailureKind`. These rows are new:

| Situation | What happened | What Harmony tried | Action |
|---|---|---|---|
| Soulseek chosen, not connected | Soulseek isn't connected. | — | [Connect Soulseek] |
| Android stopped the work | Android paused your downloads to save battery. | Harmony will continue the next time it opens. | [Continue now] |
| Folder lost | Harmony can't save to your music folder any more. | Nothing was lost; the song is waiting. | [Choose folder] → Settings |
| Nothing anywhere | Couldn't find "So What" in lossless. | Looked on Tidal, Qobuz, Deezer, Amazon and Soulseek. | [Try YouTube (lossy)] · [Search again] |

**R12. True to the file** (P5).
- Never save lossy without saying so.
- If the file is lossless but below the ceiling, it is *Added*, with the
  quiet note from R10.
- If only lossy exists, the download stops at *Needs you* with "Only a lossy
  copy is available (320 kbps)", [Get it anyway] and [Skip].
- YouTube is always labelled lossy before converting (`06-ux-copy.md` §7.4).

**R13. Harmony recovers on its own.**

| Case | What Harmony does |
|---|---|
| Rate limit | Waits until the time it shows, then continues. |
| Offline | Waits for the network. |
| Damaged file | One automatic retry, then *Couldn't get it*. |
| Quick check | *Needs you* (one entry per source). After the browser, every download waiting on that source continues by itself. |

**R14. One notification.**
- While running: "Harmony · 3 downloads", with the current song and a
  [Pause all] action.
- At the end: "Added 12 songs · 1 didn't work".
- Albums and single songs share one channel and one group.
- Notification permission is asked at the first Get (Flow F), never before.

**R15. Both languages.** Every string is in `values/` and `values-ro/`,
including Identify, the Discover panel, Keep, the album states and the
engine's reasons. Plurals use `<plurals>`; see `06-ux-copy.md` §9.

**R16. Reachable.**
- Targets are at least 48 dp; Get is at least 48 × 48.
- Every screen holds at font scale 200%.
- TalkBack reads progress as "Getting So What, 34 percent" and announces
  *Added* once.
- Under *Remove animations*, the success morph becomes a plain swap.

**R17. Folders in Settings, and only there.**
Settings › Adding music gets a section, *Where music is saved*, with two
rows:

| Row | EN | RO | Actions | States |
|---|---|---|---|---|
| Music folder | **New music goes to** · Music/Harmony/Downloads | **Muzica nouă merge în** · Music/Harmony/Downloads | [Choose folder] · [Back to default] | default · chosen · **access lost** ("Android no longer lets Harmony write here." + [Choose it again]) |
| Upload folder | **Shared on Soulseek (upload)** · Off | **Partajat pe Soulseek (upload)** · Oprit | [Choose folder] · [Stop sharing] | off · sharing *N songs* · indexing · access lost · Soulseek not connected (the folder is kept and shared once connected) |

The music folder takes everything:
- songs, albums, Spotify and Discover downloads;
- songs kept from a mix;
- Dolby Atmos companions (in their subfolder, as today);
- files sent from the computer.

No other screen shows a folder picker. A failure that needs a folder sends
the listener here.

## 5. Add, the tab

```
┌──────────────────────────────────────┐
│ Add                       (●2)  ⚙    │
│ [🔍 Song, album or paste a link  🎤 ]│  one field; the mic = Identify (D5)
│                                      │
│ ── empty field ──                    │
│ Other ways                           │
│   ⇪ Bring a Spotify playlist      ›  │  D3 (pasting a link works too)
│   ✦ Discover new music            ›  │  D7
│   💻 From your computer            ›  │  pairing and transfers
│ Getting now                 See all ›│  first 3 rows of Activity
│   So What · Getting… 34%      ◔      │
│   Kind of Blue · song 4 of 9  ▮▮▯    │
│ Recently added                       │  last 5 (download_records)
│                                      │
│ ── typing "kind of blue" ──          │
│ [Top result: Kind of Blue · album]   │
│ Songs                                │
│   So What · Miles Davis · Hi-Res [⬇▾]│  Get + chevron for options
│   Blue in Green · In your library [▶]│  R6
│   More songs ›                       │
│ Albums                               │
│   Kind of Blue · 1959 · 5 songs [⬇▾] │
└──────────────────────────────────────┘
```

- The four door cards become three compact rows plus the mic, so the search
  and *Getting now* stay above the fold.
- The old **Get music** page (`downloads?q=`) goes away. Its route opens
  Add with the query. Its Soulseek search moves into *Get options* ›
  Source › Soulseek, which shows Soulseek results for the same text.

## 6. Get options (sheet, one tap deep)

| Section | Song | Album | Group (Spotify, Discover) |
|---|---|---|---|
| Quality | Hi-Res 24/96 · CD quality · MP3 320 · Dolby Atmos only (if the phone has a decoder) | the same, without Atmos only | the same as album |
| Source | Automatic (SpotiFLAC, then Soulseek) · Soulseek only · YouTube (lossy) | Automatic · Soulseek only | Automatic · Soulseek only |
| Other | Get it anyway (when owned) | Choose songs · Edition (when there is more than one) · Only on Wi-Fi | Choose songs · Only on Wi-Fi |

The footer reads "Only for this download. Defaults are in Settings ›
Adding music." It has one button, *Get* / *Descarcă*.

## 7. Activity and the Downloads page

These are the only places that own progress.

- **Pill:** as `05-screens-and-flows.md` §2.14 (hidden / ● n / slate ! /
  wine ×). It counts **every** running item, songs and albums together.
- **Sheet:** the groups *Needs you*, *Getting now*, *Up next* (the first 3),
  *Didn't work* and *Done today*, then [See all].
- **Downloads page:** the same groups in full. It adds:
  - *Pause all* / *Resume all*;
  - per-row actions: Pause, Cancel, Retry, Skip, Open album, Play;
  - history: failures for 7 days and successes for 30 days. The permanent
    record stays `download_records`.
- **Rows:** a song, an album (expandable to its songs), a group (Spotify or
  Discover, expandable), a kept song ("From your mix"), and a computer
  transfer.

## 8. Discover and Keep

- **Discover** keeps its review step and its own background job. The
  "Download the missing N" card:
  - shows the planner's summary ("9 songs · Hi-Res · Automatic");
  - uses one Get button and the shared *Get options*;
  - shows its progress as the shared row.
- **Keep** stays in the queue. Kept songs appear in Downloads as *From your
  mix*. A keep that fails (for example, the cache was cleared) says why,
  with [Get it] (D1).

## 9. Defaults to confirm on approval

| Setting | Proposed default |
|---|---|
| Quality ceiling (new installs) | Hi-Res 24/96 *(decided)* |
| Automatic Soulseek fallback | On, only when Soulseek is connected |
| Only on Wi-Fi | Off |
| History kept | Failed: 7 days · Done: 30 days |
| Songs at once | Unchanged (up to 3, the existing setting) |
| Music folder | Music/Harmony/Downloads, until one is chosen in Settings |

## 10. After approval

- `05-screens-and-flows.md` §2.9, §2.14 and Flow B are rewritten to point
  here.
- `06-ux-copy.md` §8 gets the R10 table, and §7 gets the R11 rows.
- `settings_sources_note` is replaced by the *Where music is saved* section
  (R17).
- Stage B, Figma: the page *Descărcare · Redesign* in the phone file,
  covering:
  - the rules;
  - the as-is and to-be maps for D1–D7;
  - the components;
  - every screen and state, light and dark;
  - the 200% versions.
