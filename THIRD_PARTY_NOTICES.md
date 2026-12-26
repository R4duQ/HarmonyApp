# Third-party notices — Harmony 1.0

Harmony's Android download runtime is **Mornye** (the successor of SpotiFLAC Mobile), distributed under the MIT License; see below. Earlier Harmony builds used SpotiFLAC Mobile v4.9.6's Go backend, which Harmony no longer builds or ships. Harmony does not embed the upstream Flutter UI.

Harmony can also download provider-extension packages listed by the **SpotiFLAC Extension** repository. That repository is distributed under the Apache License 2.0. Harmony 1.0 pins package URLs and SHA-256 values and verifies each downloaded package before execution.

No provider credentials, private tokens, or user passwords are committed in this Harmony source archive. Release CI builds the Mornye runtime from the pinned upstream source with `scripts/ci/build-mornye-backend.sh`.

Harmony's Discover screen includes a curated selection of album facts, public album-page links and remote cover-image links from **The Shfl** (theshfl.com). Harmony is not affiliated with, sponsored by, or endorsed by The Shfl. Listening notes are original Harmony copy; SHFL reviews remain on the source website and open in the user's browser through AndroidX Custom Tabs (**androidx.browser**, Apache License 2.0). The app does not fetch or scrape SHFL pages to build a live catalogue or upload the user's library, ratings or listening history. Cover requests go to the image host; all names, trademarks, artwork and source content remain the property of their owners.

Album edition/track metadata and optional song previews use **Deezer** public endpoints. Previews are requested only on an explicit Listen action when a matching local recording is unavailable. The selected public song's artist/title are sent in that lookup; Harmony's stored taste profile is not uploaded. Availability varies by recording and territory. Preview playback is separate from the selected full-track download engine.

Recognize computes Shazam audio fingerprints on the phone with a Kotlin port of the signature generator from **SongRec** (github.com/marin-m/SongRec, GNU General Public License v3.0; its Python version, also reflected in **ShazamIO**, MIT License) and sends only that fingerprint to Shazam's song-lookup service. Harmony is not affiliated with, sponsored by, or endorsed by Shazam or Apple; Shazam is a trademark of Apple Inc. Song names, artwork and links shown after a match come from Shazam.

Upstream license files and copyright notices remain authoritative for the respective upstream projects.


## Fonts on Android

- Figtree (SIL Open Font License 1.1), copyright 2022 The Figtree Project Authors.
  Source: https://github.com/erikdkennedy/figtree
  The variable font is bundled as core/ui/src/main/res/font/figtree.ttf;
  the license text is in core/ui/src/main/res/raw/figtree_ofl.txt.
- Inter 3.019 and 3.19 (SIL Open Font License 1.1), copyright 2016 The Inter Project Authors, in
  feature/player/src/main/res/font (the mini player, Now Playing and the navigation bar, as
  designed in Figma). Source: https://github.com/rsms/inter
- IBM Plex Mono Medium (SIL Open Font License 1.1), copyright 2017 IBM Corp., bundled as
  feature/player/src/main/res/font/ibm_plex_mono_medium.ttf (Now Playing's small labels and the
  audio details). Source: https://github.com/IBM/plex; the license text is in
  feature/player/src/main/res/raw/ibm_plex_mono_ofl.txt.
- Bitcount Grid Single (SIL Open Font License 1.1), copyright The Bitcount Project Authors,
  bundled as feature/player/src/main/res/font/bitcount_grid_single_semibold.ttf: the variable
  font fixed at SemiBold (CRSV 0, ELSH 0, ELXP 0) and cut to Basic Latin, for Now Playing's
  elapsed time. Source: https://github.com/petrvanblokland/TYPETR-Bitcount; the license text
  is in feature/player/src/main/res/raw/bitcount_ofl.txt.
- Grenze Gotisch 1.002 (SIL Open Font License 1.1), copyright 2020 The Grenze Gotisch Project
  Authors, bundled as feature/player/src/main/res/font/grenze_gotisch.ttf (Now Playing's song
  title and album name). Source: https://github.com/Omnibus-Type/Grenze-Gotisch; the license
  text is in feature/player/src/main/res/raw/grenze_gotisch_ofl.txt.
- Space Grotesk 2.000 (SIL Open Font License 1.1), copyright 2020 The Space Grotesk Project
  Authors, bundled as feature/player/src/main/res/font/space_grotesk.ttf (Now Playing's artist
  name and other copy). Source: https://github.com/floriankarsten/space-grotesk; the license
  text is in feature/player/src/main/res/raw/space_grotesk_ofl.txt.
- Edu VIC WA NT Hand 1.000 (SIL Open Font License 1.1), copyright 2023 The VIC WA NT School Hand
  Australia Project Authors, bundled as feature/player/src/main/res/font/edu_vic_wa_nt_hand.ttf
  (Now Playing's audio quality key). Source:
  https://github.com/SorkinType/VICWANTSchoolHandAustralia; the license text is in
  feature/player/src/main/res/raw/edu_vic_wa_nt_hand_ofl.txt.
- Bricolage Grotesque (SIL Open Font License 1.1), copyright 2022 The Bricolage
  Grotesque Project Authors. Source: https://github.com/ateliertriay/bricolage
  The variable font is bundled as core/ui/src/main/res/font/bricolage_grotesque.ttf;
  the license text is in core/ui/src/main/res/raw/bricolage_grotesque_ofl.txt.

## Fonts in Harmony for Windows

Bundled in desktop/src/main/resources/fonts, each with its license text next to it:

- Inter Regular, Medium, SemiBold and Bold (SIL Open Font License 1.1), copyright 2016 The Inter
  Project Authors (Inter-OFL.txt). Source: https://github.com/rsms/inter
- IBM Plex Mono Medium (SIL Open Font License 1.1), copyright 2017 IBM Corp.
  (IBMPlexMono-OFL.txt). Source: https://github.com/IBM/plex
- Bitcount Grid Single SemiBold (SIL Open Font License 1.1), copyright The Bitcount Project
  Authors (Bitcount-OFL.txt), for the elapsed time and the pairing code.
  Source: https://github.com/petrvanblokland/TYPETR-Bitcount
- Figtree (SIL Open Font License 1.1), copyright 2022 The Figtree Project Authors
  (Figtree-OFL.txt). Source: https://github.com/erikdkennedy/figtree
- Instrument Sans Medium and SemiBold (SIL Open Font License 1.1), copyright 2022 The Instrument
  Sans Project Authors (InstrumentSans-OFL.txt), for headings. Source:
  https://github.com/Instrument/instrument-sans
- Instrument Serif Regular (SIL Open Font License 1.1), copyright 2022 The Instrument Serif
  Project Authors (InstrumentSerif-OFL.txt), for album and song titles. Source:
  https://github.com/Instrument/instrument-serif

## Mornye downloads on Android

- Mornye 5.6.0 (GNU LGPL, version 3 only: LGPL-3.0-only), copyright 2026 zarzet.
  Source: https://github.com/mornyeapp/Mornye/tree/fc3503a6bb840b60b73df3234f2052652e5660f4
  (LICENSE and COPYING there hold the full terms). Harmony loads it as a separate
  shared library (libmornye_mobile.so), which can be replaced by one built from that
  source or a modified version of it.
  The Rust runtime (rust_backend) and its Kotlin bindings are built from source by
  scripts/ci/build-mornye-backend.sh and are not committed as binaries.
  Harmony modifies it before building: the changes are the patches in
  scripts/ci/mornye-patches/fc3503a6bb840b60b73df3234f2052652e5660f4/, under the
  same license (metadata lookups during the transfer; one file over several
  connections).

## Mornye downloads on iOS

- Mornye 5.2.5 (MIT), copyright (c) 2026 zarzet.
  Source: https://github.com/mornyeapp/Mornye/tree/9bf4c000a07fb7bf4b6b68cd80a552cdf8e81298
  The Rust runtime is built from source; the Swift FFmpeg command pump is adapted from its iOS host.
- Mornye-Extension provider packages (GNU LGPL v3), pinned source:
  https://github.com/mornyeapp/Mornye-Extension/tree/6b544663fb5b7a7dfbe1959f3c0edab017378f53
- FFmpegKit 8.1.2 audio (GNU LGPL v3), the maintained sk3llo fork used by Mornye:
  https://github.com/sk3llo/ffmpeg_kit_flutter/releases/tag/8.1.2-audio
  Sources and rebuild instructions: https://github.com/sk3llo/ffmpeg_kit_flutter
  Combined native XCFramework ZIPs are downloaded with fixed SHA-256 checksums.

The app includes these license texts under Resources/Licenses. Generated Swift
bindings, native XCFrameworks and extension packages are staged by
scripts/ci/build-mornye-ios.sh and are not committed as binaries.

## Optional AI audio model on Android

- Discogs-EffNet (`discogs-effnet-bsdynamic-1.onnx`), copyright Music Technology Group, Universitat Pompeu Fabra.
  License: Creative Commons BY-NC-SA 4.0, **non-commercial use only**.
  Source: https://essentia.upf.edu/models.html
  Harmony does not include the model: it is downloaded from essentia.upf.edu, unmodified, only when the
  listener asks for it in Settings, and runs on the phone.
- ONNX Runtime 1.32.0 (MIT License), copyright Microsoft Corporation, runs the model.
  Source: https://github.com/microsoft/onnxruntime
  Harmony removes its telemetry start-up component and turns its telemetry off.
