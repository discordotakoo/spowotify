<!--
Spowotify - an open music player framework.
Copyright (C) 2026 Spowotify contributors. Portions are derived from the
upstream projects listed in NOTICE.md, whose authors retain their copyright.

This file is part of Spowotify and is distributed under the terms of the
GNU Affero General Public License version 3. See LICENSE and NOTICE.md in
the project root. Spowotify is not affiliated with, endorsed by, or
sponsored by any music streaming service.
-->

# Audio-only FFmpeg build

The app uses FFmpegKit 6.0 LTS to run FFmpeg commands (download tagging and covers, format
conversions, Direct M4A copies) and Media3's `libffmpegJNI.so` to decode some formats during
playback. Both use the native libraries in `com.music.spotui:ffmpeg-kit-audio-min`, which is
kept in `android/libs/maven` so a fresh clone builds offline.

Those libraries are an audio-only build of FFmpeg 6.0 with FFmpegKit's modifications, LAME 3.100
as the MP3 encoder, and FFmpegKit's own native code, for arm64-v8a and armeabi-v7a at API 29.
They replace the libraries of `com.arthenica:ffmpeg-kit-audio:6.0-2.LTS` (arm64-v8a: 17.8 MB to
4.0 MB stripped). The FFmpegKit Java classes are unchanged.

## Files

| file | what |
|---|---|
| `build.sh` | The whole build: downloads the pinned inputs and checks their SHA-256, applies FFmpegKit's modifications, builds both ABIs and a host test build, runs the tests and packages `out/jni`. Run `WORK=/some/dir ./build.sh all` on x86_64 Linux; no root needed. |
| `configure-*.txt` | The exact FFmpeg configure lines (`$WORK` is the build directory). |
| `scripts/components.sh` | The enabled decoders, encoders, demuxers, muxers, parsers, filters and protocols, with the app code that needs each one. |
| `scripts/*.v`, `scripts/swscale_stub.c` | Version scripts for the exported symbols, and the `libswscale.so` placeholder (FFmpegKit loads that name; the app does not scale images). |
| `scripts/hostkit/kitmain.c`, `tests/` | Host test harness: runs every FFmpeg command shape the app builds through FFmpegKit's own command-line code and the stock `ffmpeg`, compares the outputs and checks them with `ffprobe`; checks the Android libraries (alignment, sonames, needed libraries, versioned imports, JNI symbols). When `REF_URL` points to a server with the original AAR and the app's `libffmpegJNI.so`, the test step also compares the new libraries' symbols with them; without it that comparison is skipped. |
| `repack_aar.py` | Writes the AAR into `android/libs/maven` from `build.sh`'s `out/jni` and the original AAR (classes, manifest and R8 rules), with the licence texts from `licenses/ffmpeg` as raw resources. Deterministic. |

These scripts are the scripts used to control compilation and installation of the LGPL libraries.
`scripts/swscale_stub.c` and the FFmpeg build files are offered under LGPL-2.1 or later.

## Updating the libraries

1. Run `build.sh all` and check its test summary.
2. From `android/`: `python tools/ffmpeg/repack_aar.py --jni <WORK>/out/jni`.
3. When the libraries change, raise `VERSION` in `repack_aar.py` and the dependency in
   `app/build.gradle.kts` together, so Gradle does not reuse a cached copy.
4. Check one saved download of each format (tags and cover), a Direct M4A copy, and playback of a
   file that Media3 decodes through `libffmpegJNI.so`.

## Licences and source

`licenses/ffmpeg/README.txt` lists each shipped library with its licence. The source archives
named there (FFmpeg 6.0 with its signature, LAME 3.100, FFmpegKit at commit `d6be56d`, the NDK r30
cpu-features directory) are about 20 MB and are not kept in this repository; `build.sh` downloads
them with pinned hashes, and they are published together with each release.

## Known behaviour (unchanged from the original libraries)

- Re-tagging an Ogg or Opus file keeps the source file's title, artist and album, because the
  Ogg muxer copies the stream tags over the new global tags. Passing `-metadata:s:a:0` as well
  would change that.
- `FFmpegKitConfig.parseArguments` keeps the backslash of `\"`, so a quoted title with `"` gets a
  literal backslash in its tag.
- An Ogg source with an embedded picture and no separate cover file fails to re-tag: the Ogg
  muxer of FFmpeg 6.0 does not accept the picture stream that `-map 0:v? -c:v copy` selects.
- On armeabi-v7a, FFmpegKit first looks for `libffmpegkit_armv7a_neon.so`, logs that it was not
  found and loads `libffmpegkit.so`. The armeabi-v7a libraries are built with NEON.
- `FFmpegKitConfig` reports a package name and external library list derived from the build
  configuration; both differ from "audio" because the external libraries are not included.
