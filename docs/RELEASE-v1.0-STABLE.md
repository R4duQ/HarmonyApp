# Harmony 1.0

First stable version. Android versionName **1.0**, versionCode **184**: higher than
every earlier build, including the earlier 1.0 builds (100 to 183), so it installs as an
update over any of them. Library, playlists and settings are kept.

## Build 240 — Online straight from YouTube

Everything from build 239, plus, for online music on the phone:

- **Songs play as YouTube has them**: its own AAC (about 128 kbps), with no conversion and no Python to
  start first, so the first song should begin sooner.
- **On Wi-Fi the first three recommendations are prepared ahead**, only their first seconds. On mobile data
  only the first is, and only if you allowed mobile data.
- **When YouTube refuses a song half-way**, a second engine goes on from the same place. When YouTube asks
  everyone to slow down, Harmony waits.
- **Settings → online mix has three engines**: YouTube AAC (the default), Python MP3, which makes MP3s from
  music you already own, on the phone or on your computer, and Mornye FLAC. If you had chosen Mornye, it stays.
- **Harmony is now free software** under the GNU General Public License, version 3.

Known: the notification may show no cover for these songs.

## Build 239 — a steadier Connect

Everything from build 238, plus, when playing on a computer:

- **Presses are no longer lost** when the Wi-Fi drops for a moment: pause, play, seek and volume are
  sent again, only the newest of each, and never over something newer.
- **Pause answers sooner**: it no longer waits while covers of the next songs are being read.
- **The volume and the position stop jumping back** after you change them.
- **Next or previous pressed on the computer** reaches the phone even if an answer got lost.
- **Safer pairing**: after five wrong codes the computer shows a new one and pauses pairing,
  longer each time.

Harmony for Windows got its own round of fixes in the same change (queue, small windows, keyboard,
library, saving). Update both for all the Connect fixes.

## Build 238 — a shorter hold on the vinyl

Everything from build 237, plus, in Now Playing:

- **Hold the vinyl for 0.7 seconds** to scrub, instead of a full second. A quick tap still plays
  or pauses, and letting go early still does nothing.

## Build 237 — Online on a weak connection

Everything from build 236, plus, for online music on the phone:

- **Songs start while they download**, instead of after the whole file. You can skip ahead to a
  part that has not arrived yet.
- **A drop no longer starts over**: the download goes on from where it stopped, and the song
  being played waits for the connection for about two and a half minutes.
- **The song you tap goes first**; the ones prepared in the background wait for it.
- **The Online page opens at once** with your last recommendations, then refreshes. On a weak
  connection it says so, puts the songs that are ready on top and tries again by itself.
- On Wi-Fi, the first recommendation is prepared ahead (about 3 MB).
- With lossless online mixes, or when playing on a computer, a song still waits for its whole file.

## Build 236 — a quicker Add page

Everything from build 235, plus, on the phone:

- **Songs, Albums and YouTube link** open straight from Add, ready for typing. Whatever is
  already in the search bar goes along.
- **A search button** in the bar, so Enter is no longer the only way.
- A search from Add no longer lands in the YouTube converter because it was used last.
- **Discover is gone**, with its "New for you" card: the Online page recommends music now.
  Playlists made with Discover and the songs it downloaded stay. A Discover download that is
  still unfinished does not continue after the update.

## Build 235 — Pro equalizer

Everything from build 234, plus, on the Equalizer page:

- **Pro**: up to ten free bands (20 Hz to 20 kHz, ±12 dB, Q 0.3 to 12) as peaks, shelves,
  high-pass or low-pass. Drag them on a graph that shows each band and their sum.
- **AutoEQ and Equalizer APO**: open or paste a headphone's file, with filters or a `GraphicEQ`
  curve. Harmony says what it had to leave out, and Undo brings your bands back.
- **Automatic preamp**: the level drops by the curve's highest point, so a boost doesn't clip.
- Pro takes the place of the ten sliders and of Auto live; both keep their settings. Bit-perfect
  USB still sends the file untouched, and the card says so.

## Build 234 — Mornye 5.6.0

Everything from build 233, plus, for downloads:

- **Mornye 5.6.0**: the download runtime moves to its latest release, with Harmony's faster
  transfers (metadata during the download, one file over several connections) carried over.
- **Current source packages again**: Tidal, Qobuz, Deezer and Amazon Music now need Mornye 5.6.0,
  so build 233 stayed on older ones. This build takes the new ones, and their later updates.
- **More time for a slow Tidal**: a source may take about two minutes to find its stream before
  Harmony moves on.
- When the phone's clock is wrong and a source refuses it, Harmony now says so.

## Build 233 — One place to steer Smart Shuffle

Everything from build 232, plus:

- **Smart Shuffle in one sheet**: source, energy, mood and fine tuning are together, and the queue
  has its own bar for them. "Tune" also works during a Journey, without ending it.
- **Optional audio model** (Settings): an 18 MB download from the Music Technology Group (UPF)
  that recognizes genres and moods on your phone, for better Smart Shuffle and mixes. The songs
  never leave the phone. The model is for non-commercial use; without it nothing changes.
- **The record in Now Playing**: a tap in its middle pauses at once. On the sides, a double tap
  still skips 10 seconds and each further tap adds 10 more. Hold the vinyl for a second to scrub;
  letting go earlier no longer pauses.
- **Tidal searches**: Harmony now starts from newer source packages, meant to end the "401"
  refusals that new installs could get from Tidal.
- **On your computer**, a song whose file is no longer on the phone is skipped instead of
  stopping the music.
- The app is about 14 MB larger, for the engine that runs the audio model.

## Build 232 — FLAC on Samsung phones

Everything from build 231, plus:

- **16-bit FLAC songs should no longer play as loud noise** on Samsung phones. Samsung's FLAC
  decoder can say it sends one kind of sound and send another; Harmony now asks it for the
  song's own 16 bits. Nothing is lost in quality, and 24-bit songs play as before.
- Songs that sounded distorted for this reason are not damaged: no need to delete or download
  them again.

## Build 231 — Downloads checked whole

Everything from build 230, plus, for downloads:

- **Every FLAC is checked from start to end** before it is saved, so a damaged file is not kept.
- **The next source is asked** when one sends a damaged file. If no other source has the song,
  Harmony says the file was damaged and saves nothing.

## Build 230 — Steadier pauses on the computer

Everything from build 229, plus, when music plays on your computer:

- **Pausing no longer drops the link**: the phone keeps the session ready for ten minutes, so play
  picks up where you left off. Harmony's notification stays on the phone in the meantime.
- **Covers of online songs** now show on the computer too.

## Build 229 — More on the Online page

Everything from build 228, plus, on Online:

- **Moods**: Calm, Focus, Energy, Happy, Workout and Sleep, each with songs from one of YouTube
  Music's playlists for it, usually another one each day.
- **Mixes for you**: one for each artist you played lately, up to three.
- **Play again**: the online songs you last played to the end.
- **More like** the artist you finished most lately, and **Artists you might like**, with their
  photos; tap one to find their songs.
- **More variety**: recommendations start from different artists, not from one album played through.

## Build 228 — The Online page

Everything from build 227, plus a fourth tab, Online, between Listen and Library:

- **Quick picks**: songs that follow what you listened to, four to a page, with the artist they
  start from. "Online for you" moved here from Listen.
- **Search**: a song or an artist, at the top of the page.
- **The song you tap says how it's going**: that it is being prepared, or why it can't play.
- **Pick artists** when you haven't played anything yet: the first songs start from them. The
  artists are YouTube Music's most listened to in your country.
- **No internet**: the online songs you played that are still on the phone, ready to play.

## Build 227 — Online songs get ready sooner

Everything from build 226, plus, for online songs from YouTube:

- **Ready ahead**: with online mixes on, opening Listen starts and updates the YouTube downloader,
  so the first song doesn't wait for it. Not on mobile data, unless you allowed it.
- **Less repeated work**: what the downloader learns about YouTube's player is kept between songs.
- **Covers download alongside the song**, not after it.

## Build 226 — Less memory for covers

Everything from build 225, plus:

- **Covers use less memory**: the covers kept in memory have a fixed 24 MB limit instead of a
  quarter of what Android allows the app.
- **None kept in the background**: they are dropped once Harmony is off the screen, while music
  goes on, and read again from the phone when you come back.

## Build 225 — Online for you

Everything from build 224, plus, on Listen:

- **Online for you**: songs YouTube Music suggests from what you listened to lately, online or from
  your library. It works with an empty library too: search a song or an artist to start.
- **Tap to play**: the song is prepared, plays, and goes on as an online mix of songs like it.
- **Off until you turn it on**: it follows the online mixes setting, and the names of songs you
  listened to are sent to YouTube Music only while that is on.

## Build 224 — Online mixes with their own engine

Everything from build 223, plus, for online mixes:

- **Their own engine**: songs are prepared from YouTube Music in their original AAC or Opus, apart
  from the download sources, so a mix and your downloads no longer wait for each other. When a
  video isn't available, the same recording is looked for on ordinary YouTube. This audio is lossy;
  Settings → Mixes → Online mix engine → Mornye brings back lossless FLAC.
- **Download gets the FLAC**: Download on a mix's song looks for the same recording as lossless FLAC
  through the download sources, and saves YouTube's audio only when none of them has it.
- **No more stalls**: one song waiting for a check no longer stops new recommendations, which are
  now asked for while songs are still left.

## Build 223 — Vinyl scrub and Sage & Chalk

Everything from build 222, plus:

- **Now Playing seeks on the record**: the elapsed card is gone; drag along the exposed vinyl arc to
  move through the song, with a small time pill and light ticks as you go. A swipe on the sleeve goes
  to the next song (right) or back (left).
- **New type on Now Playing**: Grenze Gotisch for the title and album, Space Grotesk for the artist,
  and a handwritten key for the format, which now reads e.g. "FLAC 16-bit".
- **Sage & Chalk**: the app, the Windows app and the equalizer move to a calm sage and chalk
  palette in light and dark.

## Build 222 — Steadier SpotiFLAC checks

Everything from build 221, plus, for SpotiFLAC downloads:

- **No double check**: the automatic check no longer starts while songs are downloading or waiting
  for a check, and a check that finishes after a download started is set aside.
- **No needless jump to another source**: a source that is already verified but slow to answer is
  waited for instead of asking the next one to verify, and a real failure (quality not available,
  wrong length) is shown rather than a verification prompt.
- **The signed session is used once**: it is read first and spent only after it is accepted, with
  one more try when the exchange fails for a passing network reason.
- **Fewer checks at startup**: a source with a live key is enough, and the check stops at the first
  one that works.

## Build 221 — Mornye 5.5.5

Everything from build 220, plus:

- **Mornye 5.5.5**: the download runtime moves to its new home and latest release, with Harmony's
  faster transfers (metadata during the download, one file over several connections) carried over.

## Build 220 — Clarity Studio

Everything from build 219, plus:

- **Clarity Studio**: an adaptive equalizer that rebalances the sound as the song plays, across 40
  bands, with Standard, Live and Master modes, an A–B range, Recover, Tame, Bias, Brighten and
  Boost, and a loudness-matched bypass for fair comparisons. The same engine runs on the phone and
  in Harmony for Windows.
- **On Windows too, and over Connect**: music sent from the phone to the computer, over Wi-Fi or
  USB, goes through Clarity Studio on the computer.
- **Your old Clarity sound is kept**: existing Clarity settings carry over as Classic; switching to
  Studio is your choice.
- **A new equalizer screen** on the phone: Graphic EQ, Clarity, Auto live and Output as four tiles
  that open to tune.
- **Reworked Now Playing controls.**

## Build 219 — Fuller sound on Windows

Everything from build 218, plus, in Harmony for Windows:

- **24-bit output**: songs reach the sound card in 24-bit (16-bit only on cards that take nothing
  else), so a 24-bit file is no longer cut down on the way.
- **Your sample rate**: Device setup picks the rate Harmony plays at (44.1 to 192 kHz). Set it to
  the Default Format in Windows' sound settings so nothing is converted twice; it applies the next
  time Harmony starts.
- **Untouched when nothing shapes the sound**: with Sound studio off and the volume at full, the
  samples go out exactly as decoded.
- **An honest Signal path**: it shows the real output format, and any conversion, bit depth or
  volume step on the way; "Lossless" only when the file arrives bit for bit.

## Build 218 — USB in Play on

Everything from build 217, plus:

- **USB cable is its own choice in Play on**: a computer on the cable and on the Wi-Fi shows twice,
  "USB cable" and "On this Wi-Fi", so you pick the way. The computer shows which one each phone
  uses.
- **Connect by USB** checks the computer over the cable directly, and the errors say what to look at.

## Build 217 — Connect over USB

Everything from build 216, plus:

- **Phone and computer over a USB cable**: with USB debugging on (once, in the phone's developer
  options), plug the phone into a computer running Harmony and they connect through the cable,
  no Wi-Fi needed. Unplug it and they reconnect over Wi-Fi by themselves.

## Build 216 — Steadier Tidal

Everything from build 215, plus:

- **Tidal gets a second try**: when Tidal takes too long to find a song's stream, Harmony tries the
  other sources and then Tidal once more, instead of leaving the song waiting for a check.
- **Sources that need a check go last**: a source waiting for its browser check is asked after the
  others, so songs no longer lose seconds on it before downloading.

## Build 215 — Long downloads keep going

Everything from build 214, plus:

- **Long downloads are no longer cut off**: a song whose source took a while to find the stream and
  then downloaded slowly could be stopped after 95 seconds while it was still coming in. Progress
  shown as a percentage now counts, so it carries on.
- **A second less before each download**: Harmony no longer asks song.link, which closed its free
  service, for other sources' ids.
- **Clearer timings in the diagnostics log**: finding the stream and the transfer are shown apart.

## Build 214 — Faster, quieter downloads

Everything from build 213, plus:

- **Dolby only when you choose it**: albums and Discover no longer note "No Dolby Atmos" under
  every song, and the Atmos badges in search show only in Dolby Atmos mode.
- **Conversions without the big unpack**: FLAC quality limits, MP4-wrapped FLAC and MP3 320 use
  Harmony's own small converter, built for phones with 16 KB memory pages.
- **Resumes on the same source**: when a source asks Harmony to wait, the download continues from
  where it stopped instead of starting again.
- **The download banner stays** while queued songs keep downloading after you leave Downloads.
- **Safer links and smoother Soulseek**: direct FLAC links open only public https addresses, and
  the Soulseek result list no longer redraws for every answer.
- **Separate notifications** for Discover and the download queue.

## Build 213 — Steadier releases

Everything from build 212, plus:

- **Steadier builds**: the parts the tests need are downloaded and checked once, before the
  tests start, so a brief network problem no longer stops a release. The app itself is the same
  as build 212.

## Build 212 — Downloads that find another way

Everything from build 211, plus:

- **A busy source steps aside**: each source remembers how long it asked to wait, and the next one
  is tried meanwhile.
- **Online mix keeps going**: it waits only when every source needs a check or a pause, starts
  again by itself after a check or when you allow mobile data, and keeps songs it has ready.
- **Better matches for the mix**: the right recording is picked, and Deezer FLAC is no longer
  skipped.
- **The queue never runs dry** while the mix waits for a source.

## Build 211 — Active source keys

Everything from build 210, plus:

- **Active source keys (30 min)**: once a source is verified or delivers a song, Downloads shows
  it with the minutes left, and it is not asked again until then.
- **A busy source waits instead of failing**: songs and albums pause and try again when Tidal's
  server is busy.
- **Finished checks restart waiting downloads**, wherever you verified, and an old forgotten
  check no longer holds up new ones.
- **Taps on a search result always count**, and a new **Get** button appears once a song is
  identified.

## Build 210 — Online mix that keeps going

Everything from build 209, plus:

- **Online mix waits for your downloads**: while a song or album you asked for is downloading,
  the mix holds one song and checks again every few seconds, instead of stopping and retrying
  over and over.
- **A busy source no longer stalls a download**: when Tidal says its server is busy, Qobuz or
  Amazon is tried first, and Tidal again after.
- **"Retrying soon" says why**, e.g. "Retrying soon · network".

## Build 209 — Smoother source verification

Everything from build 208, plus:

- **Source verification (e.g. Tidal) sticks**: once you finish a check in the browser, the old
  request no longer comes back, and the result returns to the screen that opened it.
- **Exact A–Z jumps**: the song list drops the letter dividers, so each letter lands right on
  its first song.

## Build 208 — A–Z bar in Library

Everything from build 207, plus:

- **A–Z bar in Library**: glide a finger along the letters to jump to songs starting with any
  letter, even ones further down that haven't loaded yet, with a light tick per letter.
- **Steadier tab bar swipes** on phones and the tablet side rail: the glass settles on the new
  tab without a jump, and a tap right after a swipe no longer switches tabs by mistake.

## Build 207 — Harmony on tablets

Everything from build 206, plus:

- **A floating glass side rail on tablets**, in the same Liquid Glass as the phone's tab bar.
  Slide along it to move between tabs; Sound and Settings sit in their own capsule below.
- **Wider pages on tablets**: Home, Library, Add, Discover, albums, artists, playlists and
  Downloads use more of the screen.
- **Two columns on large tablets** for Library, artists, Home and playlists.
- Phones are unchanged.

## Build 206 — Swipe across the tab bar

Everything from build 205, plus:

- **Slide a finger across the tab bar** to move between Home, Library and the rest; the glass
  follows your finger, with a light tick as you pass each tab.
- **The tab bar fits your phone's navigation**: a little lower with gesture navigation, the
  right height above the three buttons.
- **Volume sync with the PC** reacts only to the music volume (not ringtone or
  notifications), and its text clears when the phone disconnects.
- **Online mix**: clearing its cache keeps songs that are being prepared, and a short
  buffering spike no longer cancels one.

## Build 205 — Volume in sync between phone and PC

Everything from build 204, plus:

- **Volume stays in sync both ways with Harmony for Windows.** Turn the phone up or down and
  the PC shows it; move the volume on the PC while it shows the phone's song and the phone
  follows.
- **A short live text** tells you what changed and where ("Volum PC: 40%"), on the phone's
  Now Playing screen and on the PC.
- **Play on** shows the PC's volume next to "Playing here".

## Build 204 — Online mix you can steer

Everything from build 203, plus:

- **Retry** in the online mix panel tries again right away, and restarts a mix that stopped
  (no connection, nothing found).
- **Skip a single upcoming song** from Details, without skipping its artist.
- **Progress bar** while the next online song is found and prepared, and a live
  "Keeping 3/8…" count while you save them.
- **Two online songs are kept ready ahead**, so quick skips stay seamless, and a short
  buffering hiccup no longer cancels a song being prepared.
- Online songs are marked **Online** in the queue.

## Build 203 — Smoother queue dragging, volume in sync with Windows

Everything from build 202, plus:

- **Dragging a song to the top of the queue keeps scrolling** while you hold it at the
  edge, and the list no longer jumps while rows swap.
- **Harmony for Windows shows the right volume** when you turn it up or down from the
  phone: the number and the slider follow, not only the sound.

## Build 202 — Every lossless source checked for you

Everything from build 201, plus:

- **All lossless sources are checked automatically.** Tidal, Qobuz, Deezer and Amazon are
  checked together when downloads start, so a song downloads as long as any of them is
  ready. A check in your browser is asked for only when every source is blocked.
- **Verify all sources.** A new button under Get music checks every source again at once
  and takes you through the ones that need your browser, one after another. Use it only if
  downloads stop starting.
- **A source that cannot be checked is no longer shown as ready,** and if none can be
  checked, the real reason is shown.
- Albums, Discover and Spotify playlist transfers use the same check.

## Build 201 — Reordering the queue follows your finger

Everything from build 200, plus:

- **A dragged song stays under your finger.** It no longer drifts past section headings or
  while the queue scrolls, and it takes a new place once it passes the middle of the song
  next to it.
- **Scrolling while you drag is gentler at the edge and faster past it,** so a song can be
  carried to the very top or bottom of a long queue in one move.
- **Holding the handle no longer plays the song,** and the list can no longer take the drag
  over as a scroll.
- **The queue opens at full height.**

## Build 200 — A faster library, steadier audio, a queue that scrolls with you

Everything from build 199, plus:

- **A faster library.** Albums, artists, folders, playlists and favourites are looked up
  through new indexes, so large libraries open and sort without scanning every song. Your
  library, playlists and Smart Shuffle memory are kept as they are.
- **Search finds songs by the tags you edited,** not by their old names.
- **Drag a song to the top or bottom of the queue and the list scrolls with it,** faster
  the closer you hold it to the edge, so a song far down a long queue can go first in one
  move. The queue no longer redraws twice a second while a song plays.
- **Library updates are lighter.** Updating the library runs on its own background thread,
  waits for copied files to settle, and still picks up files added while an update runs.
- **Steadier audio.** The equalizer's clarity and the analyzer cope with high sample rates
  and with damaged audio frames; Smart Shuffle's variety check is more predictable.
- **Dolby Atmos from Amazon uses far less memory,** being finished a piece at a time.
- **Settings are safer.** The last queue is kept apart from your settings, and settings
  that get damaged are reset instead of stopping the app.
- **Many smaller fixes** in the player, downloads, Connect and Harmony for Windows.

## Build 199 — Dolby Atmos in your library, search as you type

Everything from build 198, plus:

- **A Dolby Atmos section in the library.** A chip under the tabs shows how many songs have
  a Dolby version on this phone and lists them, newest first, each marked ATMOS or DOLBY
  with its channels.
- **Get music searches as you type.** A short pause after four letters is enough; one
  search runs at a time, so typing never piles up requests on the sources.
- **ATMOS is marked in more search results.** The track's audio quality is read as well as
  its audio modes, and only an explicit Dolby Atmos mark counts.
- **Harmony remembers which songs have Atmos.** A song saved in Atmos, or shown with Atmos
  in search, keeps its ATMOS mark for 14 days; a song whose source had no Atmos shows a grey
  NO ATMOS mark, which is only a hint: it can still be downloaded. Songs are told apart by
  their ISRC or Tidal id, so a remix or live version keeps its own mark.
- **In Atmos mode, songs confirmed in Atmos come first,** with a line saying how many.
- **The diagnostics log shows what each search source sends,** to check Atmos marks.

## Build 198 — Smoother screens, steadier internet notice, better Dolby Atmos

Everything from build 197, plus:

- **Smoother screens.** The turning record, the buttons, chips and tabs now change colour
  and focus without moving the layout, and the theme is no longer rebuilt on every frame.
  Turning off animations in Android's settings takes effect at once.
- **No wait at launch when you are online.** The five seconds before Discover and downloads
  work now only follow a real loss of connection, and switching between Wi-Fi and mobile
  data no longer restarts them. The notice slides in and out instead of jumping.
- **Dolby Atmos from Tidal gets the right track.** Tidal's own Atmos track id is kept from
  search to download, so the Atmos edition is the one asked for.
- **Amazon Dolby: AC-4 first, then Dolby Digital Plus.** If one quality fails, the next is
  tried before moving to another source; a source asked to slow down or busy is retried
  per quality. AC-4 no longer needs FFmpeg to finish.
- **Atmos is found in more files.** Files with several media blocks are checked in each one,
  and a song keeps exactly one Dolby version.
- **A deleted Dolby file falls back to the song's own file** without a pause when it starts,
  and is then forgotten. A Dolby version downloaded while a song plays is picked up at once,
  and a Dolby file that failed is not tried again in the same session.
- **The iOS and website parts are no longer in the project.**

## Build 197 — Downloads keep going

The iPhone app and the website are no longer part of Harmony: the release carries the
Android APK only (and Harmony for Windows its own release).

Songs now download in a queue that belongs to Harmony, not to the page that asked
for them (rules R6, R8 and R9 in `docs/redesign/11-download-rules.md`).

- **Leaving the page no longer stops a download.** A song from Get music (SpotiFLAC,
  Atmos, Soulseek, YouTube or a .flac link) carries on after you leave the page or
  close the app, and the page shows it again when you come back. The page says so:
  *It keeps downloading if you leave this page.*
- **The Spotify import carries on too.** The missing songs go to the queue together,
  and the Harmony playlist is made, in Spotify's order, when the last one ends,
  whether or not the page is open. Opening the page again shows how far it got, with
  *Stop* and *See the songs*, and *Open playlist* once it is made. Another playlist can
  be chosen meanwhile.
- **A song started while an album downloads waits its turn** instead of failing with
  "busy". It goes right after the album's current track.
- **A song you already have is not downloaded again.** Harmony looks in the library
  first and says *Already in your library*, with *Get anyway*.
- **Waits are said plainly and end on their own.** A source that asks Harmony to slow
  down: it carries on at the time shown. No network: it carries on when the network is
  back. A damaged file: Harmony gets it once more. A source that wants a check in the
  browser: once it is done, every song that waited for it carries on, from any page.
- Still to come: one place for all downloads (Activity), the new Add search, and the
  album page. Until then the download banner shows a song only while its page is open.

## Build 196 — Folders, in Settings

Both folders are now chosen in one place: **Settings › Adding music › Where music is
saved** (rule R17 in `docs/redesign/11-download-rules.md`).

- **New music goes to.** The folder for everything Harmony gets: songs, albums,
  Spotify, Discover, songs kept from a mix and files from your computer. *Choose
  folder* picks another one; *Back to default* returns to Music/Harmony/Downloads.
- **When Android stops letting Harmony write to the folder** (an SD card taken out,
  access withdrawn), the card turns red and says so, with *Choose it again*. Harmony
  looks again each time you come back to Settings. Until the download queue arrives
  in the next builds, a download started meanwhile stops and says why.
- **Shared on Soulseek (upload).** The folder people on Soulseek can download from:
  how many songs it shares, *Reading the folder…* while it is read, and *Soulseek isn't
  connected* (the folder stays chosen) with *Connect Soulseek*.
- The pickers on the Get music page are gone; it links to Settings instead. A transfer
  from the computer to a folder that is no longer available now points to Settings.
- The section was built against its Figma frames, in English and Romanian, light and
  dark, and checked at double text size.

## Build 195 — One way to get a song, underneath

The first step of the new way to get music (`docs/redesign/11-download-rules.md`).
Nothing on screen changes yet; the code that gets a song now lives in one place
instead of one copy per screen, so the coming download queue can run it after you
leave the screen.

- **An MP3 from Soulseek is saved as an MP3.** Get music used to save it under a
  `.flac` name. It is now checked as an MP3 and saved as one, as the Spotify import
  already did.
- **A Soulseek file is checked before it is saved.** A broken file counts as that peer
  failing, and the next peer is asked, instead of the file reaching the library.
- **The Spotify import asks the quickest peer second.** The peer that answered the
  connection race fastest is tried right after the first one, as Get music does.
- Links (YouTube, Spotify, Deezer, Tidal, .flac) are recognised by one shared reader,
  and every download state and failure has one name, ready for the new rows.

## Build 194 — Faster albums, each song written once

- **Albums download up to three songs at once, by default.** Settings can still turn it
  off. It goes back to one song at a time while music is playing, and for ten minutes
  after a source asks Harmony to slow down.
- **A song comes over up to three connections.** When a source's server can send a file
  in parts, one song downloading alone comes over three connections at once (two each
  when two songs download, one each from three). A server that limits how fast each
  connection goes no longer holds the song back. If it turns the extra connections down,
  the first connection brings the rest, as before.
- **Each song is written to storage half as often.** The download is no longer copied
  while it is tagged, and Harmony writes the tags, cover included, as it saves the song
  into the library. Before, the song was written four times its size; now twice.
- **Genre, label and copyright are looked up once per album,** not for every song, and
  the lookups for a song now run while it downloads instead of after it. The song keeps
  every tag it had: genre, label, copyright, composer, barcode, explicit and release type.

## Build 193 — Atmos found in the audio itself, Tidal asked again, every check shown

- **Dolby Digital Plus that carries Atmos is now recognised by its audio.** Some files leave
  the Atmos flag out of their header box; the encoder also writes it into the start of
  every audio frame, and Harmony now reads it there. Such a file is kept as Atmos.
- **Tidal's Atmos gets a second try.** In Dolby Atmos mode, when Tidal takes too long to
  find the Atmos stream, Harmony asks it once more before moving on.
- **Why Amazon's AC-4 was not kept is now in the log.** Amazon sent its Atmos (AC-4) for
  Money, but Harmony's finishing step turned it down without saying why. The diagnostics
  log now says at which step and what it found, and the message on screen says Amazon sent
  Atmos that could not be finished, instead of "only Dolby Digital Plus surround".
- **Every source's check shows before the download.** Downloads used to ask only Tidal
  whether it wants a browser check; Tidal's session now renews itself, so nothing showed,
  while Qobuz and Amazon still wanted theirs. Now, when Tidal is ready, Qobuz and Amazon
  are asked too, and the first one that wants a check shows with **Open browser**. After
  one check is done, the next source's appears.
- **A check is no longer lost when the download fails for another reason.** When Tidal was
  busy and Qobuz and Amazon wanted checks, the error hid the check, and the check Harmony
  kept was Qobuz's (often without a page) rather than Amazon's (with one). Now the check
  with a page is kept and stays on screen next to the error, and **Try again** downloads
  again instead of waiting for that check.

## Build 192 — Dolby Atmos alone

- **Save as → Dolby Atmos downloads only the Atmos file.** No FLAC comes with it. The
  file is saved in the download folder as the song itself, with the song's title, artist,
  album and cover written into it, and the library marks it "ATMOS".
- **Only real Atmos is kept.** Harmony asks Tidal's Dolby Atmos, then Amazon's AC-4 (its
  Atmos), then Amazon's Dolby Digital Plus, and keeps that last one only when the file
  carries Atmos objects. Dolby Digital Plus surround without them (as Blinding Lights came
  in build 191) is not kept in this mode.
- **A song with no Atmos saves nothing,** and Downloads says why: no Atmos version, only
  surround, or a source that wants a check first.
- Albums and Discover are unchanged: with *Dolby Atmos for albums and Discover* on, they
  still keep the FLAC and add the Dolby version next to it.

## Build 191 — Tidal is asked again instead of passed over

- **A stale Tidal session no longer costs the song.** Tidal answered "verify" when its
  session had only gone stale; Harmony renewed it without a browser, but had already moved
  on to Qobuz and Amazon. Now Tidal is asked again in the same download.
- **A busy Tidal server gets two more tries.** When Tidal's download server answers
  "Server busy" or "temporarily unavailable", Harmony asks again after 5 and 15 seconds
  before passing it over for that song.
- **The diagnostics log says whether a check is really waiting.** A `check` line follows
  each "verify" answer: whether the check is still pending and whether it has a page. (In
  build 190, `page=false` only looked inside the download answer and was misleading.)

## Build 190 — Why a source was skipped, and every check with a button

- **The diagnostics log says what each source answered.** Every download writes one line
  per source asked (Tidal, Amazon, …): the quality, and either `ok` or the error, its type
  and whether a check page came with it. A song that came from Amazon used to leave no
  trace of why Tidal was passed over.
- **A source's check shows even without a page.** When Tidal asks for a check but gives no
  page to open, Downloads still says so, with **Ask again**, which asks it for the page;
  then **Open browser** appears. Such a check used to be dropped without a word.
- **A check during the Dolby Atmos step has a button.** It shows on Downloads like any
  other, and the Atmos note points to it.
- **"No Dolby Atmos" names the right cause.** "The sources offer no Dolby quality" and
  "this phone cannot play the Dolby formats they offer" (`no_playable_dolby`) are no longer
  the same message.

## Build 189 — Tidal again, Dolby Atmos when you choose it, online mixes that wait for sign-in

- **Tidal is asked first again.** Every download used to start with whichever source
  delivered the last song, so after one song from Amazon, Tidal was only asked when Amazon
  failed and was never used again. Downloads follow the order again: Tidal first.
- **Tidal's check shows up.** When Tidal asks for a check in the browser and another source
  delivers the song, Downloads keeps "Tidal wants a quick check in your browser" with its
  **Open browser** button until it is done. Before, the check was dropped with the finished
  download. The line under it now says songs come from the other sources meanwhile.
- **Dolby Atmos is its own choice.** *Save as* in Downloads has a fourth choice, **Dolby
  Atmos** (on phones with a Dolby decoder): the song's FLAC up to 24/96, for when Atmos
  cannot play, then its Atmos version from Tidal or Amazon. FLAC CD, FLAC max 24/96 and MP3
  never ask for Atmos any more. Albums and Discover ask for it only with **Dolby Atmos for
  albums and Discover** in Settings, now off.
- **An online mix waits for a sign-in instead of turning every song away.** When a source
  wanted sign-in or a check, the mix tried each recommendation in turn, marked them all and
  never tried them again. Now it waits (your library plays, and the queue says a download
  service needs sign-in), asks again every three minutes with the same song, and carries on
  as soon as the check is finished in Downloads.

## Build 188 — See Dolby Atmos before you download

- **Search results say ATMOS** when Tidal or Amazon has a Dolby Atmos version of that exact
  recording. Results only Deezer or Apple Music found are not marked: they do not say.
- **The Atmos result of a song download is shown,** under the download: green when the Atmos
  version was kept, otherwise why not, with a code. (In build 187 it was written but not shown.)

## Build 187 — Dolby Atmos for single songs, and why a song has none

- **A song downloaded on its own gets its Dolby Atmos version too,** like album and Discover
  downloads already did.
- **Every download says what came of its Atmos:** "Dolby Atmos kept, from Tidal." or "No Dolby
  Atmos:" with the reason and a code: no Dolby decoder on this phone, switched off in Settings,
  no installed source offers Atmos, the source sent none for this song, or which of Amazon's
  steps failed. A single song shows it on its result line in Downloads; an album, under each
  downloaded song.

## Build 186 — Dolby Atmos

On a phone with a Dolby decoder (most Samsung, Xiaomi, OnePlus, Motorola and Sony phones;
not Pixel). Harmony checks the phone's own decoder list; it bundles no Dolby decoder.

- **Atmos comes with your downloads.** After an album or Discover song's FLAC, Harmony also
  gets its Dolby Atmos version from Tidal, or from Amazon (Dolby Digital Plus or AC-4), when one exists.
  It is kept in Music/Harmony/Dolby Atmos, next to the FLAC; the song is listed once.
- **It plays in Atmos.** A song with an Atmos version plays from it, through the phone's
  decoder. If that file is gone or will not play, the FLAC takes over at the same moment.
- **You can see it.** Now Playing says Dolby Atmos and its channels (5.1, 7.1); the library's
  songs list marks it ATMOS.
- **Settings → Dolby Atmos** (playback) and **Also get Dolby Atmos** (downloads), both on. A
  phone without a decoder says so, and downloads nothing extra.
- Amazon's AC-4 is decrypted by Harmony itself (FFmpeg cannot handle AC-4) and kept only if
  every frame checks out.
- Not yet: Atmos for songs downloaded before, and Online Mix. Not tested on a phone yet;
  docs/DOLBY-ATMOS.md lists what to check.

## Build 185 — A newer download engine

- **Downloads run on Mornye 5.5.0** (was 5.3.1). From its changes: tags with an ID3v2.4
  extended header are read correctly, FLAC and Ogg files keep their track and disc totals in
  their own fields, fewer lookups fail when only secure DNS can find a host, a cancelled
  download stops sooner, and its checks run faster. (The engine library itself is larger:
  28.5 MB against 24.8 MB.)
- Nothing changes in how Harmony picks a provider, resumes a transfer or tags a file.
- The licence notice for Mornye now says what its source says: LGPL-3.0-only.

## Build 184 — Your phone, on your computer

Needs the new Harmony for Windows (release `desktop-v1.0`), on the same Wi-Fi and paired.

- **See and steer the phone from the computer.** While the phone plays (in your headphones,
  or on its speaker) near a paired computer, the computer shows what it plays, live, and its
  buttons play, pause, skip, seek, shuffle and repeat it. It links by itself; switch it off in
  **Play on → Show on your computer**.
- **Your phone's library on the computer.** Its songs, albums and artists, with search: a
  click plays on the phone, and Play next and Add to queue go into the phone's queue.
- **One queue for both.** With Shared queue on, on the computer, the phone's queue shows there
  and can be changed from there.

## Build 183 — A steady elapsed time

- **The elapsed time on Now Playing ticks evenly,** once a second, instead of
  turning over at uneven moments.
- **Only the digit that changes moves:** it rolls up like a counter (down when
  you go back to the start), while the rest of the time stays still.

## Build 182 — A new Now Playing, with a record that turns

- **Now Playing has a new look,** in light and in dark: warm off-white or charcoal,
  thin-edged buttons, a lavender accent, the cover flat with the record beside it,
  and a time card with the elapsed time in big dot-matrix figures over the waveform.
- **The record's label turns** while the music plays, and settles upright on pause.
- **When the song changes,** the record slides under the cover, comes back out with
  the next song's label, and then the cover, title and artist fade over to it.
- **Previous shows a replay arrow** once a song is more than five seconds in, and
  takes you back to its start.
- **Tap LOSSLESS** to open the audio details over the time card: codec, sample rate,
  bit depth and bitrate.
- **The bottom bar is slimmer, with new icons,** and the icon of the tab you pick
  settles with a small bounce of its own.

## Build 181 — Previous song, and a mini player that flips

- **The left button goes back a song** for the first 5 seconds of one, then
  turns into the restart arrow. A swipe left does the same. The notification and
  headset buttons follow the same rule.
- **When a song ends by itself,** the mini player flips over like a card to the
  next one, while the skip button shows it's getting it ready.
- **Skipping and restarting are smoother:** the song slides in under the button
  that takes it, joined to it for a moment, and comes back out of it.
- **The bottom bar is now charcoal glass with a mint edge.** The tab you're on
  sits in the glass pill with its name under its icon; the pill glides to the
  tab you pick.

## Build 180 — A glass navigation bar and a new Now Playing

- **The bar at the bottom is new:** ruby-to-violet glass running to the edge of the
  screen, with the selected tab in a glass pill that slides along a notch in its top
  edge to the tab you pick.
- **Now Playing is redesigned,** soft and sculpted, in light and in dark: the record
  behind the album sleeve, the waveform pressed into the page, and buttons that sink
  when you press them and rise again. Play sits in its own well.
- **Tap LOSSLESS** (or the format of the song) to see its details: format, quality,
  bit depth and rate, bitrate. Tap outside or × to close them.
- **"Start a mix from this song"** is one tap under the controls; while a mix plays it
  becomes "Tune the mix". Queue, Steer, where the music plays and Sound sit under it.

## Build 179 — Replay and the end of a song, newly animated

- **Replay** now mirrors skip: swipe left and the song is drawn into the replay button,
  then starts again, growing back out of the same spot.
- **When a song ends by itself,** it slips into the skip button, which shows that the
  next song is being prepared, and lets it out as soon as it plays. If the next song
  takes a moment (an online mix preparing it, say), the button waits with it.

## Build 178 — A new mini player you can swipe

- **The song sits in a capsule between two buttons:** replay on the left, skip on
  the right. Swipe the song right (or tap skip) and it is drawn into the skip button,
  the next song growing back out of it; swipe left (or tap replay) and the song starts
  again from the beginning, in the same place in your queue.
- It follows your finger, and if you let go early it slides back without changing
  anything. One swipe is always one skip, however fast you swipe.
- Tap the song to open Now Playing; play and pause stay where they were.
- With reduced motion on, the song simply changes. Every swipe is also a button and a
  TalkBack action.

## Build 177 — Keep from the queue works

- **Keep saves the song and says so.** Keeping an online mix song saved the file but
  then could not find it in the library, so it showed "Not saved", and every "Try
  again" saved another copy. Now the saved song is found, counts as kept even while
  Android is still listing it, and is never saved twice.
- When a keep really fails, the queue shows why on screen.

## Build 176 — Crossfade without the hitch

- **Songs fade into each other without a break.** When the next song came in, the
  song ending could stop for a moment, the record stood still and the next song came in
  late. It happened with short fades and when the next song arrived in the last seconds
  (an online mix). The song ending is now simply faded out and goes on into the next
  one; if the next one isn't ready in time, it plays on without a gap.
- Your crossfade length, the queue order and the record are unchanged.
- Every crossfade is now timed and written to the log (`HarmonyXfade`), so it can be
  checked on a phone.

## Build 175 — Getting music, albums, Spotify, the queue, Settings and Discover in the new look

- **Get music is one page.** Songs, Albums or a YouTube link on top; the source is a
  quiet "From: SpotiFLAC" line you can change. Every result has **Get**. The provider
  check only shows when it needs you. A failed download says what happened, what
  Harmony already tried and what you can do, with the technical text behind Details.
  Soulseek: sign in once, then the same search; options and folders are folded away.
  YouTube: paste, check the title, convert. A YouTube link typed on Add goes straight
  to the converter.
- **Albums.** Each album page shows the cover and one main action (Get N songs,
  Pause, Resume, Try the failed again); every song says its state in words. Album
  search gives each edition **Get album** and **Choose songs**.
- **From Spotify** walks you through connecting in three steps (create a free Spotify
  app, copy Harmony's address with one tap, paste the Client ID). A playlist then
  shows what you have, what is missing and what wasn't found, and one button gets the
  missing songs and makes the playlist.
- **The queue** reads Up next, You added and From the mix, with nothing under 12sp.
- **Settings** regrouped: Look, Playback, Mixes, Library, Adding music, Tools,
  Privacy, About; switches work on the whole row; sliders say what each end means.
- **Discover** in the new look; the old album and swipe screens nobody could reach
  are gone.
- Downloads, playback, mixes and the Rust engines are unchanged.

## Build 174 — The Listening Room: Listen, Library, Add

- **A new, warm look.** One amber accent (a valve amp's glow) on walnut and paper
  neutrals, in light and dark. Song, album and screen names are set in Bricolage
  Grotesque, everything else in Figtree; seven text sizes, nothing under 12sp. The
  record and the Winamp equalizer stay as they were.
- **Three places instead of five.** **Listen** (what to play), **Library** (songs,
  albums, artists and now **playlists**), **Add** (every way music comes in: one search,
  Identify a song, From Spotify, Discover, From your computer). Discover, Downloads and
  Identify are pages under them; nothing was removed.
- **Listen starts sound in one tap:** the song that is playing or where you stopped,
  **Mix my library**, or a mood (Calm, Focus, Energy, Happy, Late night, Party and more).
  Then what you played lately, the playlists that build themselves, and your own.
- **Activity in one place.** A small pill in every top bar shows what Harmony is doing
  in the background; it opens the song being fetched and each album with Pause, Resume
  and Stop. It replaces the banner above the mini player.
- **Now Playing: steer the mix in words.** **Calmer**, **Livelier**, a mood (switch now
  or ease into it over five songs) and **Tune** sit under the controls, or behind
  **Steer** on smaller phones and in landscape. One line under the title says why the
  mix picked the song and what the file is (tap it for the full format card). Tap the
  record to play or pause.
- **The mini player** is a solid dark block: the song's name larger, play/pause bigger
  and at the right edge; swipe it sideways to skip, up to open.
- **Accessibility.** TalkBack can play, pause and skip from the record and the mini
  player, reads the transport in order, and gets ten real sliders on the Winamp
  equalizer. With animations turned off the record stands still. With very large
  text, Now Playing scrolls and nothing is cut off.
- **Romanian.** The new screens are translated; the older ones follow.
- Downloads (SpotiFLAC/Mornye, Soulseek, YT Converter), playback, mixes and the Rust
  engines are unchanged.

## Build 173 — One look, the player in reach, every screen to its task

- **One look across the app.** One background, near-black text, blue for what you can
  act on and red only for what is playing now; one typeface (Archivo) on one type scale,
  nothing under 11sp. Screens no longer change colour from tab to tab, and nothing is
  see-through: the mini player is a solid block and the navigation bar a standard
  Android bar with a highlighted current tab. Light and dark keep the same hierarchy.
- **Now Playing keeps the record in the middle.** On a small phone the record gives way
  so the title, progress and controls stay on screen (they used to run off it); in
  landscape the format card no longer gets cut off. Under the controls: **Queue** (with
  how many songs are coming), **Mix**, where the music plays (blue while a computer plays
  it) and **Equalizer**, instead of the ⋮ menu or a long-press. The format card shows
  format, lossless or not, bit depth and sample rate, bitrate.
- **Mixes say what they are doing, on the player too.** While an online or combined mix
  works, the line under the controls and under the mini player's title says it: the song
  being prepared, that it starts by itself, Wi-Fi only, or that your library plays on.
- **Your picks stay findable.** Songs added with Play next show as **Your pick** under
  **Your picks**, and the queue says Smart Shuffle keeps them first. A song dragged while
  an online song joins the queue lands where you dropped it instead of jumping back.
  Saving an online song says **In library**.
- **Library filed like a record crate.** Songs, albums and artists have letter tabs; the
  letter you are in stays at the top. Album pages show the first tracks on a small phone;
  artist pages have Back, **Play all** and **Shuffle**.
- **Downloads: what is happening first.** A running download sits above the search; the
  provider check and a signed-in Soulseek session are one line when nothing is needed;
  empty "No results yet" cards are gone. A search result downloads in one tap (it is
  still verified first). The album queue says "Downloading song 4 of 7"; queued albums
  are no longer red; "24D Indexed" is now **Ready for mixes**.
- **YT Converter and Spotify import.** **Convert and save** sits right under the link and
  needs one; the Spotify button says what it does ("Download 4 missing songs with
  SpotiFLAC") and starts without a second confirmation.
- **Settings regrouped:** Smart Shuffle & mixes, Library, Downloads, Tools, Privacy (with
  what online mixes send). The equalizer names what is active; Discover's song actions
  have labels.

## Build 172 — Clearer mixes, "Save to library", Clarity Live in plain words

- **Choose the mix on the mix card.** In the queue, the card shows where the mix comes
  from before you start it (**Library**, **Combined** or **Online**) and changes it in one
  tap, all three shown at once; the button is **Start mix**. It is the same setting as in
  Settings, where the three are now shown side by side. Changing it while a mix plays
  starts the mix again from the song playing. (The card used to say "A radio from your
  library" whatever the source.)
- **One line says what happens next.** Under an online mix, the first line now says what
  the music is waiting for: the song being prepared and how far along, that playback
  starts by itself when it is ready, or that the mix continues from your library and the
  real reason (not on YouTube Music, no connection, a download service needs sign-in,
  Wi-Fi only). Each song's own state is under **Details**.
- **"Save to library" instead of "Keep".** Online songs are saved with **Save to
  library** (the song playing shows **In library ✓** once saved), the panel's button is
  **Save all to library**, and the setting is now **Save songs you finish twice**.
- **Clarity Live in plain words.** The card says what it does in one line; how it works
  is a tap away under **How it works**.

## Build 171 — Online mixes play online songs only

- **An Online mix is online songs only.** The queue used to fill up with songs from your
  library whenever no online song was ready, so the two played mixed. Now an Online mix
  queues only the songs YouTube Music recommends, each the moment it is ready (from your
  library when you already have that very recording); if the song playing ends first, the
  next one starts as soon as it is ready. Your library fills in only when nothing online
  can come: the song was not found, there is no connection, or every recommendation was
  turned down or waits for Wi-Fi. Combined is unchanged.

## Build 170 — Romanian credits, typos, a readable log

- **"cu" credits a guest, as "feat." does.** A song tagged "Agresiv cu Mitza", or titled
  "… (cu Mitza)", was looked for as one artist of that name, so online mixes never found it
  and its artist's radio never started. It is now read as Agresiv with Mitza, everywhere
  Harmony matches songs.
- **A typo in a song's name no longer hides it.** The name search takes a word one letter
  off ("minit" for "mint") as the same word, for words of four letters or more; the catalog
  still confirms every guess by artist, title and length.
- **The diagnostics log says what happened in words** (`identify=NO_MATCH`,
  `outcome=NotAvailable`) instead of the codes release builds wrote (`m0`, `Z`).

## Build 169 — Online mixes find songs by searching their name

- **A song nothing else found is searched for by its name, on every phone.** When the
  tags, the file's name and its sound (Shazam) don't find a song, its cleaned name is now
  searched as free text on Deezer, then on YouTube Music. Their searches forgive words in
  another order, a missing or misspelled artist and extra words. Only a recording of the
  same length whose title words are all in the file's name is used, and the catalog must
  still confirm it. Free: no account and no key. Phones with Gemini Nano still try the
  phone's own AI after that.

## Build 168 — Keep online songs, smarter offline mixes

- **Keep an online song in your library, from the queue.** Every song an online or
  Combined mix added has a Keep button in the queue (the song playing too), and the mix
  panel a "Keep all". The file is already on the phone, so keeping it is a copy, not a
  download: it goes to your download folder with its tags and cover, joins the library
  and is analysed like any song. Where it still waits in the queue it plays from the
  library, in its place; the song playing is not interrupted. New setting, off by
  default: **Keep songs you finish twice**.
- **Offline mixes learn what goes together.** Each YouTube Music radio an online mix
  reads is remembered on the phone: which songs and which artists it put with the song.
  Offline, "Mix from this song" uses that next to how songs sound, so it feels more like
  the online mix, with the songs you have. Songs you kept from an online mix play in
  offline mixes right away. Nothing extra is asked online; only names and ids are kept.
- **Online mixes find songs from messy file names.** A file without tags (named like
  `01 - Artist - Song (Official Video) [320kbps]`) is now read from its name: track
  numbers, site names and rip notes are taken off, and "Artist - Topic" or "ArtistVEVO"
  become the artist. Versions (live, remix) always stay, and every guess must still match
  the catalog's artist, title and length.
- **The phone's own AI guesses what nothing else found.** On phones with Gemini Nano
  (recent Pixels, Galaxy S24 and later, a few others), when neither the tags, the name
  nor the sound finds a song, the phone's AI guesses it from its name, without sending
  anything; the guess is used only if the catalog confirms it. Other phones skip this.
- Fixed: a song whose artist is unknown no longer starts the radio of an artist called
  "Unknown".

## Build 167 — Clarity Live, and online mixes that find more songs

- **Clarity Live, a live equalizer that sets every band by itself.** In the Equalizer
  screen, Clarity Live listens to the music about 190 times a second in 24 bands spaced
  the way the ear hears pitch (40 Hz to 16 kHz), and moves each band on its own while the
  song plays: what is covered up by louder sounds nearby comes forward, what pushes forward
  (a ringing resonance, harshness, boom) is held back, and the loudness stays where it was.
  A live view shows what each band measures, the line a sound must clear to be heard, and
  what Clarity does to it. Intensity and balance are yours to set; your sliders still apply
  on top, Auto rests while it runs, and it adds no delay. Off by default; switched off,
  the sound is exactly as before.
- **Online mixes find the song even when its tags don't.** When the title and artist in a
  file are not enough to find it on YouTube Music, Harmony recognises it by its sound (a
  12-second fingerprint is sent to Shazam, never the audio) and searches again. If the song
  still isn't found, the mix starts from the artist's radio, then from the file's genre,
  and the queue says these are looser suggestions.

## Build 166 — Faster library measuring

- **Measuring your library takes less work.** Each song's analysis runs about a fifth
  faster, with exactly the same results, so nothing is measured again.
- **Smart Shuffle keeps up with the measuring.** While Harmony measures new songs in the
  background, Smart Shuffle now takes in just those songs instead of reading the whole
  library again before every queue. Queues and mixes come out the same; there is simply
  less work behind each one, which matters most on large libraries.

## Build 165 — One app, on Rust

- **Downloads run on Mornye only.** The separate stable build (SpotiFLAC 4.9.6, Go) is
  gone: there is one phone APK, and its downloads use Mornye 5.3.1, the Rust runtime that
  replaced SpotiFLAC's. Coming from the stable build, a provider may ask you to verify
  once more, and sign-in pages now return on `mornye://` links.
- **The song analyzer, the equalizer and Smart Shuffle are now written in Rust** instead
  of C++. They give the same results (checked value for value against the C++), with
  memory safety, and a fault in them now fails that one call instead of closing the app.
  Songs that score exactly the same in Smart Shuffle are now ordered the same way on
  every phone.
- **No emulator APK any more:** Mornye is built for ARM phones only.

## Build 164 — Mix from an online song

- **"Mix from this song" on songs an online mix added.** The button was hidden for them;
  now a mix can start from such a song, straight from its YouTube Music radio.
- **The diagnostics log says which recommendations are already in your library**, and
  logs a failed library lookup instead of downloading the song again quietly.

## Build 163 — Online mixes start

- **Online and Combined mixes work again.** Builds 160 to 162 stopped every online mix at
  once: a text rule for reading YouTube Music's answers used syntax Android does not
  accept. Fixed, and a test now keeps that syntax out.

## Build 162 — Online mixes no longer close the app; a diagnostics log

- **Online mixes can't close the app.** Starting a mix on *Online* or *Combined* closed
  Harmony on some phones. Anything that goes wrong on the online side now stays there:
  the queue sheet says what failed, and your library's mix keeps playing.
- **Diagnostics log.** Settings › *Diagnostics log* shows crashes (with what failed),
  errors the app caught and went on from, and the online mix's steps. Share or copy it
  from there. It names code, ids and timings, not your songs.

## Build 161 — Online mix reliability

- Reuses matching local recordings from the first mix.
- Interrupts online preparation while buffering or connecting to the PC, then retries when playback is ready.
- Holds new recommendations when protected queue files fill the 1 GB online cache.
- Rechecks recording identity before inserting a recommendation, including songs queued while its audio was preparing.
- Online mixes remain experimental and off by default. A complete live flow on a physical phone still needs verification.

## Build 160 — Online mixes (experimental)

- **"Mix from this song" can reach past your library.** With Settings › *Online mixes
  (experimental)* on, the song playing is looked up on YouTube Music (no account), and its
  radio suggests what comes next. A suggestion you already have plays from your library;
  the others are downloaded as lossless FLAC through the download engine, checked, and
  only then added to the queue.
- **Three sources.** *Combined* (your library with about one online song in three),
  *Online* (online first, your library filling in while songs are prepared) and *Offline*
  (your library only; nothing is asked online). Off by default; downloads use Wi-Fi only
  unless you allow mobile data.
- **Careful matching.** Only songs are used, never videos, uploads or podcasts; live,
  remix, sped-up, cover and karaoke versions are not mistaken for the original; when it
  isn't sure, Harmony suggests nothing rather than the wrong song.
- **Your queue stays yours.** Online songs only join at the end; what you queued, moved or
  added twice stays where it is. The queue sheet shows each suggestion's state.
- **Your downloads come first.** A download you start takes over at once from an online
  mix preparing its next song.

## Build 159 — Steadier, safer downloads

- **Large files on a slow connection finish.** A download is no longer stopped after 95
  seconds in all; it goes on for as long as data keeps arriving, and is stopped only when
  it stalls.
- **An interrupted download can continue.** After Pause, a dropped connection or a restart,
  the next attempt picks up what was already received where the provider allows it (Tidal),
  and starts clean when the file changed in between.
- **Downloads start sooner.** The providers already on the phone are used at once; the
  provider registry is checked in the background and a newer version is taken between
  downloads. Updating one provider no longer signs you out of the others.
- **Albums do less twice.** One cover request per album instead of one per track; track
  lookups are remembered; each track gets the album's own artist, track and disc numbers.
  (The album artist used to be overwritten with the track's artist.)
- **Safer provider updates.** A provider package is installed only if it matches its
  checksum, is not older than the one in use and asks to reach no hosts beyond the ones
  known for that provider; one provider that fails no longer stops the others.
- **Cleaner diagnostics.** Download details no longer include tokens, keys or signed links.
- **Experimental, off by default:** Settings › *Two album tracks at once* (Mornye build).

## Build 158 — Mix from this song

- **A radio from any song, offline.** In the queue on Now Playing, **Mix from this song**
  starts a mix from the song playing, made only from your own library, so it works in
  airplane mode. The song you started from stays the mix's landmark; **Stop mix** goes back
  to how the queue played before.
- **It listens to you.** Songs you finish make the next batch lean their way; a quick skip
  pushes songs that sound like it out of the next batch, more so in the same context. The
  songs already in the queue and the ones you added never move.
- **New songs, but only good fits.** Songs you have never played come in only when they
  sound close enough to the mix, and never crowd out the ones you know; songs you often
  play after similar ones come along too.

## Build 157 — Mornye 5.3.1

The Mornye build's downloads (tracks and albums) now run on Mornye 5.3.1 (was 5.3.0). A
download extension that stops answering now times out instead of waiting indefinitely; the
rest of 5.3.1 is Mornye's own app. The stable build (SpotiFLAC 4.9.6) is unchanged.

## Build 156 — Album downloads, rebuilt

- **Download a whole album in one tap.** In Downloads › Albums, every search result has a
  **Download Album** button (and **Tracks** to pick songs). Albums wait their turn in a
  queue and download one after another, through the same engine as single tracks (Mornye
  in the Mornye build, SpotiFLAC in the stable one).
- **One card per album in the queue.** A 14-track album is one card: "Downloading (3/14)",
  the percentage, the speed and a progress line; open it to see each track (queued, a
  progress ring, "24D Indexed ✔", Retry). Pause, Resume, Retry the failed tracks or Cancel
  the album; skip a song that hasn't started, or retry just one.
- **Album files that sort like albums.** Songs are saved as `Artist/Album/01 - Title.flac`
  in your download folder, with the album artist, track and disc numbers, the release date
  and the large cover written into each file.
- **Ready for Smart Shuffle at once.** When an album is done, its new songs are measured
  straight away (unless Settings says to analyze only while charging).
- **Downloads in Cyber-Glass**, like the library: the Tracks and Albums tabs, the album
  queue and the album page.

## Build 155 — Amazon Music fix

Amazon Music downloads now complete the provider-requested local MOV audio step before
FLAC finalization, in both Stable and Mornye. Harmony checks that the entire result
decodes and that its actual codec is lossless FLAC or ALAC before accepting it. Tidal,
Qobuz, Deezer and provider fallback rules are unchanged.

## Download

- `Harmony-v1.0-arm64-v8a.apk`: for phones (64-bit ARM, Android 10 or newer). Downloads
  run on Mornye 5.3.1 (see below).

It installs over any earlier build, including the old stable and Mornye APKs, and keeps
your library, playlists and settings.

### Mornye

SpotiFLAC, the download runtime behind Harmony's lossless downloads, has become
**Mornye**, and from version 5 its Go runtime was replaced by a new one written in Rust.
Harmony uses Mornye 5.3.1 with the same extensions (Tidal, Qobuz, Deezer, Amazon), the
same requests and the same answers as before. Differences you may notice after the old
stable build:

- Sign-in and verification pages return to the app on `mornye://` links instead of
  `spotiflac://`. If the Mornye app itself is also installed, Android may ask which app
  should open them: choose Harmony.
- Mornye looks up network addresses with its own encrypted DNS.
- Extension sign-ins are stored separately per runtime, so a provider may ask you to
  verify once more.

`SHA256SUMS.txt` and `APK-SIGNATURE.txt` let you check the file and its signing
certificate.

Harmony for Windows is a separate download, on its own release: **Harmony for Windows 1.0**
(tag `desktop-v1.0`).

## What's in it

- **Discover** in three steps: preferences, songs, playlist.
  - Recommendations come from your listening history, favourites and playlists.
    Three exploration levels: For my taste, Balanced mix, Surprise me.
  - Per-song actions: 30 s preview, Keep, Replace, More like this and Not interested.
  - "Create playlist with the X available songs" saves what is ready now. The rest
    join the same playlist once they are downloaded.
  - Tick or untick each missing song to choose which ones are downloaded, with
    Select all and Select none. Unticked songs aren't downloaded.
  - Deezer and Apple Music are used with timeouts, retries and fallback. Offline, you
    can still build a playlist from your library.
- **Recognize** names the song playing near you with Shazam, including songs heard live,
  across a room or through a crowd. Tap the button on Home or in Downloads: a glowing
  orb on a moving aurora listens, its ring of bars follows the sound, and the five
  attempts light up as it goes; a match takes over the stage with its cover. Harmony
  listens for up to 20 seconds and asks Shazam after 4, 8, 12, 16 and 20 seconds, each time
  with the latest 12 seconds, so talking or applause at the start drops out; it stops at
  the first match. It records without the phone's voice noise filter (which treats music
  as noise), brings quiet recordings up to a normal level, and keeps going if one attempt
  loses the connection. No account or key is needed. Download sends the song straight to
  a SpotiFLAC search, My library looks it up in your files, and the last 30 recognitions
  are kept. Only a fingerprint of the sound is sent, never the recording. This uses
  Shazam's private app interface, so Shazam can limit or change it.
- **SpotiFLAC search** asks SpotiFLAC's own providers first, including Tidal. It then
  tries several phrasings on Deezer, then Apple Music, so titles with hyphens or
  missing diacritics are found.
- **SpotiFLAC engine 4.9.6** (was 4.9.5): stalled source resolution times out, a provider
  asking for verification pauses fallback instead of counting the track as unavailable,
  better matching of artist order, capitalization and title annotations, and ordinary
  lossless downloads no longer pick spatial audio by accident.
- **A provider asking for verification no longer stops the download.** Since engine 4.9.6
  each provider's session is checked first; a provider that asks for verification is now
  set aside and the others are tried. Its challenge is shown only if none of them works.
- **SpotiFLAC no longer hangs on "Resolving".** Selecting a result waits at most 8 s for
  Deezer's details and a download waits at most 15 s for song.link; past that Harmony
  continues with the data it already has.
- **Downloads.** Before a batch starts, Harmony checks that the provider is ready.
  Downloads show per-song progress. Albums and selected tracks can be downloaded
  through SpotiFLAC or Soulseek.
- **FLAC compatibility fix.** FFmpeg runs from its own verified library set.
- **A new Smart Shuffle that listens.** Smart Shuffle now runs on Harmony's own engine, written
  in C++, entirely on the phone: no internet, no account, and no genre tags. It knows each song
  by how it sounds.
  - *How it hears a song*: in the background, while nothing is playing, Harmony measures every
    song on 24 points: the level of ten octave bands from 31 Hz to 16 kHz, how much each band
    moves, the sub-bass punch, brightness, dynamics and how often it pulses. Songs not measured
    yet borrow an estimate from the older analysis until their turn comes.
  - *The vibe of the session*: as you listen, Harmony keeps a running picture of what the
    session sounds like. A song you hear past half pulls it toward that song; a song you skip
    in its first fifth pushes it away; a song you pick yourself or swipe in as Play next sets
    the direction. This only steers the songs added later: skipping, going back or tapping a
    song never changes the queue you see, and the next song stays the one shown.
  - *How songs are chosen*: each song is scored on how well it fits the vibe, the songs you
    usually play after the one before (learned from your own listening), how often you finish
    it, and a bonus for songs you have not heard in a while. Songs heard in the last few hours
    wait their turn. The next eight are drawn by weighted chance, so the best fits usually win
    but never always, then spread so the same artist doesn't come back within three songs, and
    ordered so each song flows into the next.
  - *It checks itself*: every time it builds the queue, Smart Shuffle checks that artists are
    spaced out, that a skip really moved it away from what you skipped, that the queue is not
    all the same sound, that its numbers are sound, and that no song jumps harshly from the one
    before. When a check fails it repairs the queue itself.
  - *Journeys* toward a mood now travel through the same 24-point space, a song at a time.
  - Energy, mood and the style sliders work as before.
  - *Diagnostic Brain*: in the Smart Shuffle sheet, Show brain HUD opens a panel over the
    player with the vibe as 24 live bars, a light per check (green passed, amber repaired, red
    could not be repaired) and, under each upcoming song, why it was picked ("94% Bass/Vibe
    Match", "Markov Favorite Transition", "Bandit Rediscovery Gem", "Post-Skip Pivot"). Run
    self-test plays a simulated session on 100 virtual songs and shows a pass or fail for each
    step. Developers can follow every queue in Logcat under `SHUFFLE_BRAIN`.
  - The first time, measuring the whole library takes a while; Smart Shuffle works from the
    start and gets better as more songs are measured.
- **Romanian letters in tags.** Titles, artists and albums tagged by older Windows software
  showed up as "ºtefan", "Þara" or "Fãrã", and UTF-8 tags in the wrong frame as "È™tefan".
  Harmony now recognises both mistakes and restores ș ț ă î â (in the correct comma-below
  form), leaving correct text in any language alone. Songs already in the library that show
  the problem are read again on the next scan, keeping their playlists, favourites and
  play counts.
- **Crossfade with two players, without a hitch at the end.** Harmony now has two players
  that take turns. While a song plays, the other player loads the next one 6 seconds before
  the fade, paused and muted, so its file is open and its first audio is ready. When the fade
  is due it starts at once, and the two are faded against each other. When the first song
  ends, the second player simply carries on: it is already playing the next song at full
  volume, so nothing is reloaded, sought or realigned at that moment. Before, the main player
  had to jump onto the song the crossfade player was playing and be brought into step with
  it, and that last step was where a short catch could be heard. Each player has its own
  EQ engine (with ReplayGain in it), so loudness and tone stay the same, and the visualiser
  follows whichever one is playing. Pausing, seeking, a call or a change to the queue that
  replaces the next song calls the fade off cleanly; adding songs to the queue during a fade
  does not. Shuffle uses one order for both players, so the next song is the same whichever
  one plays.
- **New equalizer engine.** The equalizer now runs on Harmony's own engine, written in C++ and
  working in 32-bit float at the file's own sample rate (44.1 to 384 kHz), so 24-bit and hi-res files
  reach it whole instead of being cut to 16 bits first. The old equalizer and the old Auto (song tone,
  speaker & room measurement, noise around you, Clarity) are gone, and so is the microphone service
  they used. Your curve is carried over to the new bands.
  - *Ten bands*: 31 Hz to 16 kHz, ±12 dB each, a shelf at each end and peaks between them that narrow
    as they rise so neighbours don't pile up, plus a preamp.
  - *Never clips*: the engine makes its own headroom as you boost (see *Live preamp*), moves every
    change smoothly so dragging a slider never clicks, then a soft saturator and a 2 ms look-ahead
    limiter keep peaks under −0.15 dBFS (−0.4 dBFS on Bluetooth, −0.05 dBFS on a USB DAC).
  - *Knows where it plays*: phone speaker, wired, Bluetooth or USB DAC. It filters out what that output
    can't play (below 90 Hz on the phone speaker, 24 Hz on Bluetooth, which also gets a little extra
    room for its codec, 18 Hz wired and 10 Hz on a DAC).
  - *AUTO LIVE*: Auto works only from what the music sounds like right now, never from tags or
    genres. The engine hears the music in the ten bands (about the last 1.2 seconds) and compares
    its balance with a target for the output (a warm −4.5 dB/octave curve on headphones, Bluetooth
    and DACs; a midrange curve on the phone speaker). It lifts thin sub-bass and air by up to 4.5 dB
    and takes out boxy mid-bass and harsh upper mids by up to 4.5 dB, gliding on top of your
    sliders. In silence and quiet intros it holds still, so it never lifts noise. Heavy kicks pull
    the bass boost back and sharp sibilance the 4–8 kHz boost, within milliseconds.
  - *Live preamp*: the headroom the EQ takes follows the music: a big bass boost only lowers the
    level while there is bass to boost, so vocals and acoustic passages stay as loud as they can.
  - *Live window*: one 60 fps display with the 32-bar spectrum behind ten sliders. Each slider has
    your thumb and a glowing "ghost" thumb that moves on its own to where the engine actually is,
    with a curve through each; EQ ON, AUTO LIVE, the live preamp, FLAT and a badge for the output
    (for example USB DAC • 96kHz / 32-bit Float) sit on top.
  - *Spectrum*: it comes from the engine's own FFT at 60 frames a second, timed to what you hear. The
    Now Playing visualiser uses it too.
  - *Bit-perfect USB* (Android 14 and newer, with a USB DAC): a switch to send the file to the DAC
    untouched instead of equalizing it.
  - ReplayGain now runs inside the engine, ahead of its limiter, so lifting a quiet record can't clip.
- **No more freezes at a bad spot in a song.**
  - Some files made playback stop or go silent at the same moment every time, until you seeked past it. Each cause is fixed:
    - a decoder buffer that ended mid-frame was never taken, and now always is;
    - corrupt samples (NaN, infinities, absurd values) are repaired before the EQ;
    - the engine heals itself if anything non-finite ever reaches its filters.
  - A corrupt frame now makes playback hop 200 ms past it instead of failing the song.
  - A decoder that fails hands over to another one.
  - MP3s without a proper seek table seek accurately.
  - If playback ever stands still for 3 seconds while it should be playing, it is nudged on by itself.
  - Developers can see each of these in Logcat under `EQ_DEBUG`.
- **New mini player.** The bar above the navigation is now a card with the record half out of
  it, turning while the music plays, coasting to a stop on pause and spinning on to the next
  song. It shows where the music is playing (AirPods, phone speaker, car…), the song, a
  rainbow wave that runs along as it plays (drag it to seek), shuffle, previous, play/pause,
  next and repeat, and the next songs as chips you can tap to play. On a light page the card is
  dark, on a dark page it is light. Tap it or swipe up to open Now Playing, swipe sideways to
  skip.
  - *Opening and closing the player is animated.* Swiping up lifts the card with your finger
    while the record grows and rises ahead of it; let go high enough (or flick) and it carries
    on into Now Playing, which grows up out of it; otherwise it springs back. Closing Now
    Playing shrinks it back down, and the card drops into place from above with a little
    bounce, its record spinning in and the controls settling in after it.
- **Where the music is playing.** Now Playing shows an icon for the kind of device:
  earbuds, headphones, neckband, wired earphones, speaker, car stereo, hearing aid,
  Android Auto or the phone itself. Harmony guesses the kind from the device; tap the
  line to set it for that device.
- **Harmony Connect: play on your PC.** Tap where the music plays, under the title in Now
  Playing: **Play on** lists the computers running Harmony for Windows on the same Wi-Fi.
  Choose one (the first time, type the four-digit code it shows) and the song carries on
  through the computer's speakers from the same place. The phone stays the remote and keeps
  the queue: play, pause, skip and seek from the app, the notification, the lock screen,
  your headphones or the computer, and the phone's volume buttons turn the computer up and
  down. The computer is told what plays next, so it goes straight on to the next song
  without a gap and its next button acts at once; the phone follows it. A Wi-Fi hiccup
  doesn't end it (the computer keeps playing; only half a minute of silence brings the
  music back to the phone), and the phone stays on the Wi-Fi through a pause. If music
  from the computer's own library takes over, the phone shows its song paused and play
  brings it back. The computer is told each song's length, so its progress bar follows
  along. Choose **This phone** to bring the music back, paused where it was.
- **The music moves between the phone and the PC without a gap.** Choosing your PC in
  **Play on** while a song plays now has the PC get the song ready first, a moment ahead,
  and take over at that point: no silence while it loads and no moment where both play.
  **This phone** while the PC plays now carries on playing on the phone from the same
  place (paused, it comes back paused, as before). If the other side can't take over,
  the music simply carries on where it was; if it stops answering midway, Harmony stays
  silent rather than risk both playing at once.
- **Mornye 5.3.0 in the Mornye build** (was 5.2.5). Its download runtime now treats the
  same recording found at different services as one song, keeps the cover art when a
  playlist is downloaded, prefers Deezer releases that can actually be played when it
  matches by ISRC, reads Opus tags with large artwork, keeps WAV INFO and ID3 tags in step,
  and copes with storage that can't rename a finished file in one step. The stable build
  is unchanged (SpotiFLAC 4.9.6). The iPhone build stays on Mornye 5.2.5 for now.
- **Choose how much room your PC's songs take on the phone.** In **Play on**, the songs
  from your computers kept on the phone (so they play without waiting on the Wi-Fi) show
  how much they take; the limit is 500 MB, 1 GB, 2 GB or 5 GB, never more than a tenth of
  the free space, and **Empty** removes them (they still play, from the PC). A lower limit
  frees the space at once, on the phone and in Harmony for Windows.
- **"Continue here" when it isn't clear where the music is.** If the PC stops answering
  in the middle of moving the music, the phone stays silent and asks: **Continue here**,
  or leave it where it is. The question goes by itself once the PC answers and plays.
- **Diagnostics for testing Connect.** On the phone, **Play on** → **Save diagnostics**
  saves a log of Connect, the shared queue, handoffs (with how long the music was silent)
  and transfers to Download/Harmony, to send from the Files app. In Harmony for Windows,
  **Connect** → **Open log folder** opens the computer's log. Both hold ids and timings
  only: no song titles, file names or pairing codes.
- **Send to phone: songs from your PC, kept for good.** In Harmony for Windows, choose
  **Send to phone** on a song, on songs you pick, or on an album, then the paired phone.
  With Harmony open on the phone, it asks once (or never again, if you choose to always
  accept from that computer) and saves the original files in Music/Harmony/From PC (or
  your download folder), where the library picks them up. Each file is checked against
  the computer's (size and SHA-256) before it is saved, so nothing arrives damaged; a cut
  connection or a restart carries on from where it stopped; songs you already have are not
  copied twice. The transfer runs in the background with a notification (progress,
  Cancel) and slows down while music plays. Only the phone it was sent to can take it.
- **Closing the app closes the notification.** Swiping Harmony away stops playback and
  removes its notification unless Android Auto is connected. Before, the system's media
  controls, Bluetooth or a watch could be mistaken for the car, leaving music and a
  notification that could not be dismissed.
  - *No player left behind.* Harmony no longer offers Android a "resume" player, so on
    phones and tablets that keep media players in quick settings (Samsung's do by
    default) no Harmony card stays there after you close or force-stop the app. A card
    left over from an earlier build goes once you swipe it away (or long-press it and
    choose Hide). Android Auto can still offer the last song when the car connects.
  - *It stays closed.* After you swipe Harmony away, nothing in the app connects to the
    player again on its own; before, a background task or a settings update could
    reconnect, restore the last queue (paused) and bring the notification back. The last
    queue is now only restored when you open the app (or a car connects), so the library
    analysis running in the background no longer makes a paused notification appear.
  - *Keep playing after closing the app*, a new switch in Settings > Playback, is off by
    default. When it is on, swiping Harmony away while music plays leaves the music and
    its notification; a paused player is still closed.
- **Notification opens the app.** Tapping the playback notification or the lock-screen
  player brings Harmony to the front, or starts it if it was closed.
- **Tablet layout.** On tablets a glass navigation rail on the left replaces the bottom
  bar; swipe up or down on it to move between sections. Pages keep a readable width, and
  Now Playing stays compact upright and side by side in landscape. Phones are unchanged.
- **Vinyl mode** in Library (the record button on Songs) is redesigned. Each song is now a real
  record, with grooves, track gaps and its artwork as the label, riding a lit rail. The centre
  record grows and spins under a fixed sheen. Its card shows the album, the audio quality
  (HI-RES 24/96, LOSSLESS 16/44.1 or the bitrate) and the length, with a round Play button.
  Delete moved into a menu, away from Play. A counter shows where you are ("8 of 1,240"), and
  the card is now readable in dark mode.
- **Home, redesigned.**
  - The header shows the date, the greeting and a line about right now ("2,418 songs ready when you are"), with a warm glow behind it.
  - The song in the player gets an immersive card: a dark stage lit by its own cover's colours (Android 12+), a large cover, album and year, a pill with the sound quality (LOSSLESS · FLAC 24/96), its place in the queue, and the time played next to the progress bar.
  - Smart Shuffle is a bright card that says how many songs it picks from.
  - "Your library" shows songs, albums, artists and playlists as four coloured tiles.
  - The cover rows carry more detail: each song's length and a HI-RES tag, the number of songs on each playlist, and NEW on recently added albums.
  - Discover is a colourful banner with an Explore button.
  - The tools each have their own colour, and the page ends with Harmony's sign-off.
- **Playlist page, in much more detail.**
  - The header sits on a wash of the playlist's own cover colours (Android 12+), with two more records peeking out behind the cover.
  - A chip shows when the song playing comes from this playlist.
  - Four tiles count its songs, length, artists and albums.
  - An "About this playlist" card shows the sound quality (Hi-Res, lossless and lossy in one bar, and the best file in it), the main genres with their share, and a chart of the years its songs come from.
  - "Most here" lists the artists with the most songs.
  - Each song shows its place in the list, its album and year, its length and a quality badge (HI-RES, LOSSLESS or the bitrate). The song playing gets moving bars and a highlight.
  - The list ends with a summary and the date the playlist was made.
- Redesigned **album page**: the cover as a record that turns while the album
  plays, a link to the artist, a quality badge (lossless, bit depth and sample
  rate), tracks in album order split by disc, a line for each track missing from
  your library, "About this album" details and the artist's other albums.
- **YouTube converter fix.** The release build's code shrinker had removed classes the
  YouTube downloader needs to unpack itself, so it could not start ("The free FLAC
  conversion failed"). They are now kept, and the release build checks for them. yt-dlp
  only downloads the audio, and Harmony converts it to FLAC with the same bundled FFmpeg
  that SpotiFLAC uses. Starting, converting and saving each report their own error with
  a Details log. YouTube's bot check is no longer shown as a login problem: no YouTube
  account or Premium is needed.
- **Android Auto.** The session stays alive when the phone app is swiped away.
  Connections are also written to a small diagnostic log, which you can read with
  `adb pull /sdcard/Android/data/com.harmony.app/files/android-auto-log.txt`.

## Limits

The APKs are built and signed by GitHub Actions from this source. Unit tests run
during the build. Behaviour on individual phones and head units is not certified.
Downloads depend on internet access and on provider availability and authentication.
