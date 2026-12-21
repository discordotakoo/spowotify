#!/usr/bin/env bash
# Generates the test inputs with the machine's full system ffmpeg (9.x).
# Usage: gen_samples.sh OUTDIR
set -euo pipefail
O="$1"; rm -rf "$O"; mkdir -p "$O"
FF="ffmpeg -nostdin -hide_banner -loglevel error -y"
D=12   # seconds

# Raw sources: stereo 44.1 kHz, two tones; a mono 8/16 kHz one for AMR / G.711.
$FF -f lavfi -i "sine=frequency=440:sample_rate=44100:duration=$D" -f lavfi -i "sine=frequency=660:sample_rate=44100:duration=$D" \
    -filter_complex "[0][1]amerge=inputs=2[a]" -map "[a]" -c:a pcm_s16le "$O/src_s16.wav"
$FF -i "$O/src_s16.wav" -c:a pcm_s24le "$O/src_s24.wav"
$FF -i "$O/src_s16.wav" -c:a pcm_f32le "$O/src_f32.wav"
$FF -i "$O/src_s16.wav" -ar 48000 "$O/src_48k.wav"
$FF -i "$O/src_s16.wav" -ac 1 -ar 8000  -c:a pcm_mulaw "$O/mulaw.wav"
$FF -i "$O/src_s16.wav" -ac 1 -ar 8000  -c:a pcm_alaw  "$O/alaw.wav"

# Cover images
$FF -f lavfi -i "testsrc2=size=600x600:rate=1" -frames:v 1 -c:v mjpeg -q:v 3 "$O/cover.jpg"
$FF -f lavfi -i "testsrc2=size=300x300:rate=1" -frames:v 1 -c:v png "$O/cover.png"

TAGS=(-metadata "title=Original Title" -metadata "artist=Original Artist" -metadata "album=Original Album" -metadata "date=2020")

# Plain encodes
$FF -i "$O/src_s16.wav" -c:a libmp3lame -b:a 192k -id3v2_version 4 "${TAGS[@]}" "$O/plain.mp3"
$FF -i "$O/src_s16.wav" -c:a aac -b:a 160k "${TAGS[@]}" "$O/plain.m4a"
$FF -i "$O/src_s16.wav" -c:a aac -b:a 160k "${TAGS[@]}" "$O/plain.mp4"
$FF -i "$O/src_s16.wav" -c:a flac "${TAGS[@]}" "$O/plain.flac"
$FF -i "$O/src_s16.wav" -c:a libvorbis -q:a 4 "${TAGS[@]}" "$O/vorbis.ogg"
$FF -i "$O/src_48k.wav" -c:a libopus -b:a 128k "${TAGS[@]}" "$O/opus.opus"
$FF -i "$O/src_48k.wav" -c:a libopus -b:a 128k "${TAGS[@]}" "$O/opus_in.ogg"
$FF -i "$O/src_s16.wav" -c:a aac -b:a 160k -f adts "$O/adts.aac"
$FF -i "$O/src_s16.wav" -c:a alac "${TAGS[@]}" "$O/alac.m4a"
cp "$O/src_s16.wav" "$O/plain.wav"

# Sources that already carry embedded cover art
$FF -i "$O/src_s16.wav" -i "$O/cover.jpg" -map 0:a -map 1:v -c:a libmp3lame -b:a 192k -c:v copy -disposition:v:0 attached_pic -id3v2_version 3 "${TAGS[@]}" "$O/cover_jpg.mp3"
$FF -i "$O/src_s16.wav" -i "$O/cover.png" -map 0:a -map 1:v -c:a libmp3lame -b:a 192k -c:v copy -disposition:v:0 attached_pic -id3v2_version 3 "${TAGS[@]}" "$O/cover_png.mp3"
$FF -i "$O/src_s16.wav" -i "$O/cover.jpg" -map 0:a -map 1:v -c:a aac -b:a 160k -c:v copy -disposition:v:0 attached_pic "${TAGS[@]}" "$O/cover_jpg.m4a"
$FF -i "$O/src_s16.wav" -i "$O/cover.png" -map 0:a -map 1:v -c:a flac -c:v copy -disposition:v:0 attached_pic "${TAGS[@]}" "$O/cover_png.flac"
$FF -i "$O/src_s16.wav" -i "$O/cover.jpg" -map 0:a -map 1:v -c:a flac -c:v copy -disposition:v:0 attached_pic "${TAGS[@]}" "$O/cover_jpg.flac"
# Ogg Vorbis whose cover is a METADATA_BLOCK_PICTURE comment (as written by the app)
PIC=$(python3 -I - "$O/cover.jpg" <<'EOF'
import sys, struct, base64
b = open(sys.argv[1], 'rb').read()
mime = b'image/jpeg'
blk = struct.pack('>II', 3, len(mime)) + mime + struct.pack('>IIIIII', 0, 600, 600, 24, 0, len(b)) + b
print(base64.b64encode(blk).decode())
EOF
)
$FF -i "$O/src_s16.wav" -c:a libvorbis -q:a 4 "${TAGS[@]}" -metadata "METADATA_BLOCK_PICTURE=$PIC" "$O/vorbis_pic.ogg"

# CENC (AES-CTR) encrypted MP4/AAC, as produced by protected downloads
KEY=00112233445566778899aabbccddeeff
KID=0123456789abcdef0123456789abcdef
$FF -i "$O/src_s16.wav" -c:a aac -b:a 160k -encryption_scheme cenc-aes-ctr -encryption_key $KEY -encryption_kid $KID "$O/cenc.mp4"
echo "$KEY" > "$O/cenc.key"

# Media3 decoder samples (decoded through avcodec_find_decoder_by_name in media3check)
$FF -i "$O/src_48k.wav" -c:a ac3 -b:a 192k "$O/m3_ac3.ac3"
$FF -i "$O/src_48k.wav" -c:a ac3 -b:a 192k "$O/m3_ac3.mka" 2>/dev/null || true
$FF -i "$O/src_48k.wav" -strict -2 -c:a dca -b:a 768k "$O/m3_dts.dts"
$FF -i "$O/src_48k.wav" -strict -2 -c:a truehd "$O/m3_truehd.thd"
$FF -i "$O/src_s16.wav" -ac 1 -ar 8000 -c:a libopencore_amrnb -b:a 12.2k "$O/m3_amrnb.amr"
$FF -i "$O/src_s16.wav" -ac 1 -ar 16000 -c:a libvo_amrwbenc -b:a 23.85k "$O/m3_amrwb.amr"
$FF -i "$O/src_s16.wav" -c:a mp2 -b:a 192k "$O/m3_mp2.mp2"
# Media3 decoder samples remuxed into containers this build can demux (Media3 uses
# its own extractors; the demuxer only feeds packets to media3check).
for f in m3_ac3.ac3 m3_dts.dts m3_amrnb.amr m3_amrwb.amr m3_mp2.mp2 mulaw.wav alaw.wav; do
  $FF -i "$O/$f" -map 0:a -c copy "$O/${f%.*}_${f##*.}.mov"
done
$FF -i "$O/m3_truehd.thd" -map 0:a -c copy -strict -2 "$O/m3_truehd_thd.mp4"
$FF -f lavfi -i "sine=f=300:d=3:sample_rate=48000" -ac 6 -strict -2 -c:a truehd "$O/m3_truehd51.mp4"
# E-AC-3: the system ffmpeg has no E-AC-3 encoder, so use FFmpeg's public FATE sample.
EAC3="$O/../fate/csi_miami_stereo_128_spx.eac3"
mkdir -p "$(dirname "$EAC3")"
[ -f "$EAC3" ] || curl -fsS -o "$EAC3" https://fate-suite.ffmpeg.org/eac3/csi_miami_stereo_128_spx.eac3
echo "f96b45fa4d249522cd83dea009cd528ce552ec9d947e03cdecab44652bc86ecb  $EAC3" | sha256sum -c --quiet -
$FF -i "$EAC3" -map 0:a -c copy "$O/m3_eac3.mp4"
ls -la "$O"
