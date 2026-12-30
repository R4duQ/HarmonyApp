# Harmony for Windows 1.0

Harmony on your computer: play the music in your folders, and play the music on your phone
through the computer's speakers with **Harmony Connect**.

## Download

- `Harmony-Windows-1.0.x.msi`: the installer (Windows 10 or 11, 64-bit).
- `Harmony-Windows-1.0.x-setup.exe`: the same, as a setup program.

The phone app is a separate download, on its own release: **Harmony 1.0** (tag `v1.0`).
Harmony Connect needs the phone at build 128 or newer (129 or newer for songs running
straight into each other and next acting at once on the computer).

Each new build installs over the last one, into your own app folder (no administrator
needed).

**Can't uninstall?** An earlier build let you pick the folder; installed on another drive
than C:, removing it from Settings fails with "Could not set file security ... Config.Msi
... Error: 5". Download `Dezinstaleaza-Harmony.cmd` from this release and double-click it:
it asks for administrator rights and removes Harmony. Then install the new build. The installer isn't signed yet, so Windows may
say "Windows protected your PC": choose **More info**, then **Run anyway**.

## Latest changes: steadier everywhere

- **Your data is safer.** Playlists, settings, plays and history are written whole or not at all;
  a damaged file is kept aside instead of being replaced by an empty one.
- **The queue** shows every song, and dragging a song by its handle moves it where the line shows,
  also with shuffle on and past the edge of the list.
- **Playback goes on** after a lost sound output, a song that can't be read, or a phone that went
  away for a while: it continues from where it stopped.
- **Songs on an unplugged drive** stay in the library.
- **Small windows**: every player button stays in view, and tables drop columns before titles get cut.
- **Back** returns to the page as you left it, with its filter and scroll position.
- **Keyboard**: Space plays and pauses, arrows seek, Ctrl + arrows skip and change the volume,
  Ctrl+F or / goes to the filter.
- **Covers** of the previous song no longer stay under the new one, and missing ones are tried again.
- **Safer pairing**: five wrong codes change the code and pause pairing for a while.

For all the Harmony Connect fixes, update the phone too (build 239).

## What's in it

- **A new look.** Harmony's own window frame with search at the top, a sidebar (Listen,
  Library, Playback, Devices) and the player bar along the bottom, in light and dark
  (**Dark appearance** at the bottom of the sidebar). **Listen** opens on an album from your
  library with its record, your most played songs and what to jump back into. The queue
  slides in from the right; **Play on** opens over the page from the player bar.
- **A real Windows window.** Rounded corners and the system's shadow (Windows 11), Windows'
  own animations when the window opens, minimizes, maximizes and comes back, and Snap: drag
  the title bar to an edge, double-click it to maximize, right-click it for the window menu.
  Maximized, it stops at the taskbar. **F11** makes it full screen, over the taskbar too;
  F11 again, or the button next to Close, puts it back.
- **Any window size.** From the smallest window (1100 × 700, a 1366 × 768 laptop) to 1440p
  and 4K: the sidebar tightens in a short window, popovers scroll instead of running off the
  top, the Parametric EQ puts the preamp under the bands in a narrow one, and the cover on
  Now playing grows on a large screen. On a display smaller than that, the window starts at
  the display's size, and maximized or full screen it fits the display exactly.
- **Search.** The search at the top opens a page of its own: one big field, ideas to try in it,
  and, before you type, **Recently played**: the songs you listened to on this computer and on
  your phone (linked, or through Connect), newest first, by where they played. Pick one to play
  it again, here or on the phone. Typing searches this computer and the linked phone.
- **Your music.** Choose your music folders; Harmony reads every song in them (FLAC, MP3, AAC,
  ALAC, OGG, Opus, WAV, AIFF, WMA, APE, WavPack, DSD and more) with its tags and cover, and
  remembers them, so it opens at once next time. Songs, Albums and Artists, with search.
- **The player.** The record turning while the music plays, the wave you can click or
  drag to seek, the song's details (codec, bit depth, sample rate, channels) a click away, shuffle, repeat, what plays next, volume, and the sound quality of every song
  (FLAC 24/96, MP3 320). Buttons and seeking act at once, and one song runs straight into the
  next without a gap: the next one is made ready while the current one is still playing.
- **Equalizer.** See it work: a live analyzer shows the music as you hear it, over how it
  came in, above the ten bands and the preamp. Click a setting under them (preset, bass and
  treble, stereo width, even volume, Clarity) to change it. Hold **Hold to compare** to hear the music without the equalizer for as
  long as you hold it.
  - Winamp's equalizer, with its 18 presets.
  - **Tone:** bass and treble you can turn up to 12 dB either way, and stereo width (from mono
    to twice as wide).
  - **Even volume** brings quiet songs up and loud ones down, slowly, so you don't reach for
    the volume between songs.
  - **Clarity**, the same as on the phone.
- **Harmony Connect.** Play your phone's music on the computer:
  1. Phone and computer on the same Wi-Fi.
  2. On the phone, open the song that's playing and tap where it plays, under the title
     ("Phone speaker", your headphones): **Play on** lists the computers on the Wi-Fi.
     Choose yours. (Not listed? Add it by the address shown on its Connect page.)
  3. Type the four-digit code shown on the computer's **Connect** page (only the first time).

  The phone stays the remote and keeps the queue: play, pause, skip and seek from either side,
  from the app, the notification, the lock screen or your headphones' buttons. The phone's
  volume buttons turn the computer up and down. Choose **This phone** in Play on to bring
  the music back, paused where it was.
  The song is fetched from the phone over the Wi-Fi while it plays, with the next one, so
  seeking and the next song don't wait; the copies are kept only in a temporary folder and
  deleted when the phone lets go and when Harmony starts. With a phone at build 129 or newer
  the computer also goes straight on to the next song by itself, without a gap, and next
  pressed on the computer acts at once; the phone follows.
  The progress bar knows each phone song's length, and the player shows its quality
  (FLAC 16/44.1) as for your own songs. If the phone's Wi-Fi drops mid-song, the computer starts the song again where it stopped
  (from its copy when it has one). Play music from the computer's own library while the
  phone is connected and the phone's song is set aside, paused; play on the phone brings it
  back.
  If Windows asks whether Harmony may use the network, allow it on private networks.
- **Your phone, while it plays in your headphones** (phone at build 184 or newer). When the
  phone plays near this computer, it links by itself (switch it off on the phone in **Play on
  → Show on your computer**):
  - the player bar and Now Playing show what the phone plays, live ("On Pixel 8"), and their
    buttons steer it: play, pause, previous, next, seek, shuffle, repeat. Music started on the
    computer takes the screen back; the phone keeps playing.
  - **Phone library** in the sidebar lists the phone's library: songs, albums and artists, with search.
    A click plays on the phone, with the list it's in as its queue; **Play next** and **Add to
    queue** go into the phone's queue.
  - With **Connect → Shared queue** on, the phone's queue shows in the Queue panel and can be
    changed from there.
- **The same icon as on the phone.** The window, the taskbar, the Start menu and the installer
  show Harmony's mark from the phone app, the slanted H on amber, and so does the title bar.

Harmony for Windows uses FFmpeg (LGPL build, from FFmpeg-Builds/FFmpeg-Builds) to read and decode
audio; its licence is installed next to it.
