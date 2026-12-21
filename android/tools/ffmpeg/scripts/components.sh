# Component set shared by the Android and host builds (sourced by build.sh).
# Each line notes the app code that needs it.  Keep the host and Android sets identical.

# Decoders.
#  Media3 FfmpegLibrary.getCodecName(): aac mp3 ac3 eac3 truehd dca vorbis opus
#    amrnb amrwb flac alac pcm_mulaw pcm_alaw  (h264/hevc deliberately left out).
#  CLI (tag / verify / convert): MPEG audio layers 1-3 in both fixed and float
#    flavours so that avcodec_find_decoder(AV_CODEC_ID_MP3) in the CLI still
#    picks mp3float and avcodec_find_decoder_by_name("mp3") still gets the
#    fixed-point "mp3" decoder, exactly as in the original build; PCM for WAV;
#    mjpeg/png so avformat_find_stream_info() learns the cover-art dimensions
#    (the muxers refuse a video stream with no width/height: "dimensions not set").
FF_DECODERS="
aac ac3 eac3 truehd dca vorbis opus amrnb amrwb flac alac pcm_mulaw pcm_alaw
mp1 mp1float mp2 mp2float mp3 mp3float
pcm_s8 pcm_u8 pcm_s16le pcm_s16be pcm_u16le pcm_u16be pcm_s24le pcm_s24be
pcm_u24le pcm_u24be pcm_s32le pcm_s32be pcm_u32le pcm_u32be
pcm_f32le pcm_f32be pcm_f64le pcm_f64be
mjpeg png
"

# Encoders.
#  aac: DirectSave (WAV -> AAC 256k .m4a) and AAC conversions.
#  flac: DownloadMetadata (-c:a flac for WAV/PCM -> .flac) and FLAC conversions.
#  pcm_*: default codec of the null muxer (-f null verification) and of WAV output.
#  wrapped_avframe: default video codec of the null muxer.
FF_ENCODERS="
aac flac pcm_s16le pcm_s24le pcm_s32le pcm_f32le wrapped_avframe
"

# Demuxers: every source container named in the brief plus the cover-image inputs.
FF_DEMUXERS="
mp3 mov aac flac ogg wav
image2 image_jpeg_pipe image_png_pipe
"

# Muxers: every output extension (.mp3 .m4a .mp4 .flac .ogg .opus) plus WAV,
# ADTS (.aac) and the null muxer used for verification.  mov shares movenc.c.
FF_MUXERS="
mp3 ipod mp4 mov flac ogg opus wav adts null
"

# Parsers for the audio codecs above and for the cover images.
FF_PARSERS="
aac ac3 dca flac mlp mpegaudio opus vorbis amr mjpeg png
"

# Bitstream filters: aac_adtstoasc is auto-inserted by the mov/mp4/ipod muxer
# for ADTS input; null is referenced by av_bsf_get_null_filter().
FF_BSFS="
aac_adtstoasc null
"

# Protocols: local files, pipes/fds (ffmpeg-kit named pipes), and ffmpeg-kit's
# own "saf:" protocol (Storage Access Framework), which ffmpeg-kit's build
# patches into libavformat/file.c.
FF_PROTOCOLS="
file pipe fd saf
"

# Filters the ffmpeg CLI inserts on its own:  buffer sources/sinks, the default
# "anull"/"null" simple graphs, aformat/format (encoder constraints), aresample
# (auto-inserted by libavfilter for sample format / rate / layout conversion),
# atrim/trim (-ss/-t/-to), apad (-apad), and hflip/transpose/vflip (autorotate).
# This is FFmpeg's own "ffmpeg_select" list for the ffmpeg program (which
# libffmpegkit.so is) plus aresample/apad and the buffer filters, so the
# Android libraries and the host test build resolve to the same components.
FF_FILTERS="
abuffer abuffersink aformat anull aresample atrim apad
buffer buffersink format null trim hflip transpose vflip
"

ff_component_flags() {
  local f=""
  for c in $FF_DECODERS;  do f="$f --enable-decoder=$c"; done
  for c in $FF_ENCODERS;  do f="$f --enable-encoder=$c"; done
  for c in $FF_DEMUXERS;  do f="$f --enable-demuxer=$c"; done
  for c in $FF_MUXERS;    do f="$f --enable-muxer=$c"; done
  for c in $FF_PARSERS;   do f="$f --enable-parser=$c"; done
  for c in $FF_BSFS;      do f="$f --enable-bsf=$c"; done
  for c in $FF_PROTOCOLS; do f="$f --enable-protocol=$c"; done
  for c in $FF_FILTERS;   do f="$f --enable-filter=$c"; done
  echo "$f"
}

# Options common to every build (library selection and licence).
FF_COMMON_FLAGS="
--disable-gpl --disable-nonfree
--disable-autodetect
--disable-everything
--disable-doc --disable-htmlpages --disable-manpages --disable-podpages --disable-txtpages
--disable-postproc --disable-swscale --disable-network
--enable-avcodec --enable-avformat --enable-avfilter --enable-avdevice --enable-swresample
--enable-zlib --enable-pthreads
--enable-small --disable-debug
"
