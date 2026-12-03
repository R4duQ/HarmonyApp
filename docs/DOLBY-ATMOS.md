# Dolby Atmos in Harmony

What Harmony does with Dolby Atmos, what was decided, and what still has to
be checked on a phone. Every claim names the file it comes from.

## The decisions

| Question | Decision |
|---|---|
| Who decodes Atmos | **The phone's own Dolby decoder.** Harmony bundles no Dolby decoder (no larger app, no Dolby licensing question). A phone without one plays the song's FLAC. |
| What the library keeps | **Albums and Discover: both.** The FLAC stays the song's own file; the Atmos file is another version of the same song, linked to it. **Save as → Dolby Atmos: the Atmos file alone**, as the song itself, with no FLAC. |
| Where Atmos comes from | **Tidal** (Dolby Atmos: Dolby Digital Plus with Atmos objects) and **Amazon** (Dolby Digital Plus, then AC-4). |
| First step | Download, play, and show it: the "Dolby Atmos" tag in Now Playing and an "ATMOS" mark in the library. |
| When it is asked for | **Only when chosen.** For a single song, *Save as → Dolby Atmos* in Downloads; FLAC CD, FLAC max 24/96 and MP3 never make a Dolby request. Albums and Discover only with *Dolby Atmos for albums and Discover* (off by default). |

## How it works

**Can this phone play it?** `AndroidDolbyDecoders` (core/media) asks Android's
codec list for `audio/eac3-joc`, `audio/eac3` and `audio/ac4` decoders. Android
itself ships none; they come with the phone (most Samsung, Xiaomi, OnePlus,
Motorola and Sony phones have Dolby Digital Plus). Pixel phones have none. An
E-AC-3 decoder without the Atmos (JOC) part still plays an Atmos file's 5.1 bed.

**Downloading.** Atmos is its own request, made only when it was chosen:
*Save as → Dolby Atmos* for a single song in Downloads (shown only on a phone
with an Atmos decoder), or the albums-and-Discover setting.

*Save as → Dolby Atmos* downloads the Atmos file alone
(`DolbyCompanionDownloads.downloadAtmos`, `SpotiFlacDownloadEngine.downloadAtmos`):
no FLAC. It asks Tidal's `DOLBY_ATMOS`, then Amazon's `ac4`, then Amazon's
`eac3`, and keeps a file only when it is Atmos: AC-4, or Dolby Digital Plus
whose `dec3` carries Atmos objects. Dolby Digital Plus surround without them is
not kept. The file is saved in the download folder as a song of its own, with
the song's tags and cover written into it (`Mp4MetadataWriter`: an iTunes item
list in `moov`, with every chunk and fragment offset after it moved to match;
the audio is copied byte for byte), and it is recorded as its own Dolby
version, so the library marks it "ATMOS" and Now Playing shows "Dolby Atmos".
A song with no Atmos saves nothing, and Downloads says why.

The albums-and-Discover setting first saves the song's FLAC (up to 24/96), the
file that plays wherever Atmos cannot, then `DolbyCompanionDownloads.fetch`
asks the engine for its Dolby version (`SpotiFlacDownloadEngine.downloadDolby`):

- Only sources whose package offers a Dolby quality the phone can decode are
  asked (`SpotiFlacProviderQuality.selectDolby`): Tidal's `DOLBY_ATMOS`, then
  Amazon's `eac3`, then Amazon's `ac4`. Fallback stays off, so Tidal answers
  with Atmos or nothing, never a stereo file.
- The file is kept only if it is an MP4 with Dolby audio that is not
  encrypted (`DolbyMp4Probe`, which reads the `ec-3`/`ac-4` sample entry and
  the Atmos flag in `dec3`; when `dec3` leaves the flag out, it reads the
  first E-AC-3 frames' own headers, whose `addbsi` carries the same flag). Nothing is converted or re-tagged.
- Amazon's Dolby Digital Plus goes through the same decryption step as its
  FLAC (`AmazonDownloadFinalizer`), which decodes the whole result with FFmpeg
  to prove the key was right.
- Amazon's AC-4 cannot: FFmpeg can neither repackage nor decode AC-4. Harmony
  decrypts it itself (`Mp4Cenc`: Common Encryption, `cenc` or `cbcs`, plain or
  fragmented MP4, done inside the file so no offset moves) and then checks
  every frame (`Ac4FrameCheck`): each AC-4 frame starts with its version,
  sample-rate and frame-rate indexes, which must match the track's `dac4`, and
  a counter that goes up by one per frame. A wrong key turns all of it into
  noise. If Amazon left those first bytes unencrypted, they prove nothing about
  the key, so the file is not kept.
- No Dolby version is the normal answer for most songs: it never fails the
  song's download, never asks for a sign-in, and never clears one the FLAC is
  waiting for.

**Before downloading.** Search results from Tidal and Amazon carry each
track's own audio mode (`audio_modes`, "DOLBY_ATMOS"); those songs are marked
ATMOS in the results (`SpotiFlacTrackSearch`, `GetMusicContent.ResultRow`).
Results that only Deezer or Apple Music found are never marked: they do not
say. When the same song comes from two sources, the mark stays with it.

Every song then says what came of it: "Dolby Atmos kept, from Tidal.", or
"No Dolby Atmos:" with the reason and its code (`no_dolby_source`,
`no_dolby_version`, `amazon_finalization_failed` with the step, …). A single
song shows it in the result line on Downloads; an album, under each song in
its download sheet; Discover writes it to the log (tag `HarmonyDolby`).

It is saved to `Music/Harmony/Dolby Atmos/<artist>/<album>/`, or a
`Harmony Dolby Atmos` folder inside a download folder you chose
(`MusicDownloadRepository.publishStagedDolby`), and linked to the FLAC in the
`dolby_versions` table (database version 5, `MIGRATION_4_5`).

**The library.** The scan leaves those two folders out (`DolbyFolders`,
`LibraryScanner`), so a song is never listed twice. A folder of your own
called "Dolby Atmos" anywhere else stays in the library as before.

**Playing.** `HarmonyPlayer` hands the player the Atmos file in place of the
FLAC when the song has a version, the phone can decode it, and *Settings →
Dolby Atmos* is on. Only what is decoded changes: the queue keeps the song's
own item, so the notification, Android Auto, Phone ↔ PC and the history all
see the same song. Then:

- If the Atmos file was deleted, the FLAC plays and the link is forgotten.
- If the Atmos file fails to play, the same song continues from the FLAC at
  the same moment, for the rest of the session.
- ReplayGain is not applied to the Atmos version (it was measured on the
  FLAC; a Dolby mix is levelled differently). The equalizer still applies to
  what the decoder outputs.
- Playing on a computer (Connect) sends the FLAC, as before.

**Showing it.** Now Playing's tag reads "Dolby Atmos" and the audio details
card shows the codec, sample rate, channels (5.1, 7.1) and bitrate. The
library's song list marks those songs "ATMOS" ("DOLBY" for Dolby Digital Plus
without Atmos).

**Settings.** *Playback → Dolby Atmos* (on) and *Adding music → Dolby Atmos
for albums and Discover* (off). On a phone without a decoder both say so, the
*Save as* choice is not shown, and nothing extra is downloaded.

## Left out, on purpose, for now

- **Songs downloaded before.** Atmos comes with new downloads; there is no
  "get Atmos for this album" yet.
- **Online Mix.** Its songs stream; none of them is downloaded for Atmos.
- **Atmos files you already have.** A Dolby file outside Harmony's folders is
  an ordinary song, as before; it is not linked to a FLAC of the same song.
- **Harmony for Windows.** Unchanged.
- **Album and playlist screens.** Only Now Playing and the library's song list
  show the mark.

## Still to do on a phone

Nothing here has been played on a phone yet. The JVM tests cover the file
check (with real E-AC-3 files FFmpeg wrote), the source choice, the folder
rule, the song key, Amazon's codec check, and AC-4 decryption: 19 real AC-4
frames (AndroidX Media's test file) encrypted four ways by
`feature/downloads/src/test/resources/cenc/make_fixtures.py`, which FFmpeg's
own decryption reads back to the same frames; Harmony's result reads back to
them too, and a wrong key is caught every time.

1. A Samsung (or other Dolby) phone: download an album that Tidal has in
   Atmos. The FLACs import as before; `Music/Harmony/Dolby Atmos/…` gets the
   Atmos files; the library lists each song once, marked ATMOS.
2. Play it: Now Playing says Dolby Atmos 5.1; with *Settings → Dolby Atmos*
   off it says the FLAC's quality and plays the FLAC.
3. Delete one Atmos file in a file manager: that song plays its FLAC.
4. A Pixel: Settings says there is no decoder; downloads fetch no Atmos.
5. Amazon with Atmos (Dolby Digital Plus): same as 1–2.
6. Amazon AC-4 (a phone with `c2.dolby.ac4.decoder`, Tidal off or without the
   album): Now Playing says Dolby Atmos; if Amazon's file is not kept, the
   download's details name the stage (`ac4_…`).
7. Crossfade and gapless between an Atmos song and a FLAC song.
