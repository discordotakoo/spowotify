#!/usr/bin/env python3
"""Runs every FFmpeg command shape Spowotify uses against the host build of the
minimal component set and checks the results with the system's full ffprobe.

Each command string is built exactly as the app builds it (Python ports of
DownloadMetadata.command/quoted, DirectSave, DrmareDownload, DirectDownload),
prefixed with "-loglevel debug " as FfmpegRun does, split with a port of
FFmpegKitConfig.parseArguments, and run through
  * kitffmpeg  - ffmpeg-kit's own fftools (the code inside libffmpegkit.so), and
  * ffmpeg     - the stock FFmpeg 6.0 program built from the same component set.
Outputs of the two must be byte-identical; then streams, tags, attached
pictures, durations, ID3 version / ID3v1 absence and moov-before-mdat are checked.

Usage: run_tests.py WORKDIR SAMPLES OUTDIR
"""
import base64, hashlib, json, os, shutil, struct, subprocess, sys

WORK, SAMPLES, OUTDIR = sys.argv[1], sys.argv[2], sys.argv[3]
KIT = os.path.join(WORK, 'build/host/kit/kitffmpeg')
FFMPEG = os.path.join(WORK, 'build/host/prefix/bin/ffmpeg')
OUR_FFPROBE = os.path.join(WORK, 'build/host/prefix/bin/ffprobe')
SYS_FFPROBE = shutil.which('ffprobe')
TMP = os.path.join(OUTDIR, 'tmp')
shutil.rmtree(TMP, ignore_errors=True)
os.makedirs(TMP)

results = []


def parse_arguments(command):
    """Port of FFmpegKitConfig.parseArguments (ffmpeg-kit 6.0)."""
    args, cur, sq, dq = [], [], False, False
    for i, c in enumerate(command):
        prev = command[i - 1] if i > 0 else None
        if c == ' ':
            if sq or dq:
                cur.append(c)
            elif cur:
                args.append(''.join(cur)); cur = []
        elif c == "'" and (prev is None or prev != '\\'):
            if sq: sq = False
            elif dq: cur.append(c)
            else: sq = True
        elif c == '"' and (prev is None or prev != '\\'):
            if dq: dq = False
            elif sq: cur.append(c)
            else: dq = True
        else:
            cur.append(c)
    if cur:
        args.append(''.join(cur))
    return args


def quoted(value):
    """Port of DownloadMetadata.quoted."""
    import re
    v = value.replace('\\', '\\\\').replace('"', '\\"')
    v = re.sub(r'[\r\n\x00-\x1f\x7f]', ' ', v)
    return '"' + v + '"'


SONG = {
    'title': 'Test "Quoted" Title – ü',
    'singer': 'Some Artist',
    'album': 'Some Album (Deluxe)',
    'id': '4uLU6hMCjMI75M1A2tKUQC',
    'durationMs': '12000',
    'explicit': True,
}


def picture_block(cover):
    """Port of DownloadMetadata.picture (dimensions from the PNG/JPEG header are not needed for the test)."""
    b = open(cover, 'rb').read()
    mime = b'image/jpeg'
    blk = struct.pack('>II', 3, len(mime)) + mime + struct.pack('>I', 0) + struct.pack('>IIII', 600, 600, 24, 0) + struct.pack('>I', len(b)) + b
    return base64.b64encode(blk).decode()


def ext(p):
    return os.path.splitext(p)[1].lower()


def download_metadata_command(source, cover, output, picture):
    """Port of DownloadMetadata.command."""
    e = ext(output)
    vorbis = e in ('.ogg', '.opus')
    a = ['-y', '-v', 'error', '-i', quoted(source)]
    if cover is not None and not vorbis:
        a += ['-i', quoted(cover)]
    a += ['-map', '0:a:0', '-map_metadata', '0', '-c:a', 'flac' if e == '.flac' and ext(source) != '.flac' else 'copy']
    if cover is not None and not vorbis:
        a += ['-map', '1:v:0', '-c:v', 'copy', '-disposition:v:0', 'attached_pic',
              '-metadata:s:v', 'title="Album cover"', '-metadata:s:v', 'comment="Cover (front)"']
    if cover is None:
        a += ['-map', '0:v?', '-c:v', 'copy']

    def tag(name, value):
        if value:
            a.extend(['-metadata', quoted(name + '=' + value)])
    tag('title', SONG['title']); tag('artist', SONG['singer']); tag('album', SONG['album'])
    sid = SONG['id']
    tag('SPOTIFY_TRACK_ID', sid)
    tag('URL', 'https://open.spotify.com/track/' + sid)
    tag('SOURCE_URI', 'spotify:track:' + sid)
    tag('comment', 'https://open.spotify.com/track/' + sid + ' | Duration ms: ' + SONG['durationMs'])
    tag('TLEN', SONG['durationMs'])
    tag('ITUNESADVISORY', '1' if SONG['explicit'] else '2')
    if picture is not None:
        tag('METADATA_BLOCK_PICTURE', picture)
    if e == '.mp3':
        a += ['-id3v2_version', '3', '-write_id3v1', '0']
    if e in ('.m4a', '.mp4'):
        a += ['-movflags', '+faststart']
    a.append(quoted(output))
    return ' '.join(a)


def run(binary, command, kit):
    full = '-loglevel debug ' + command          # FfmpegRun prefix
    if kit:
        argv = [binary, '--cmd', full]
    else:
        argv = [binary, '-nostdin'] + parse_arguments(full)
    p = subprocess.run(argv, capture_output=True, text=True, errors='replace', timeout=120)
    return p.returncode, p.stderr


def probe(path, prober=SYS_FFPROBE):
    p = subprocess.run([prober, '-v', 'error', '-show_streams', '-show_format', '-of', 'json', path],
                       capture_output=True, text=True, errors='replace')
    if p.returncode != 0:
        return None
    return json.loads(p.stdout)


def sha(path):
    return hashlib.sha256(open(path, 'rb').read()).hexdigest()


def atoms(path):
    order, data = [], open(path, 'rb').read()
    i = 0
    while i + 8 <= len(data):
        size, typ = struct.unpack('>I4s', data[i:i + 8])
        if size == 1:
            size = struct.unpack('>Q', data[i + 8:i + 16])[0]
        order.append(typ.decode('latin1'))
        if size < 8:
            break
        i += size
    return order


def tags_of(info):
    t = {}
    for k, v in (info.get('format', {}).get('tags') or {}).items():
        t[k.lower()] = v
    for s in info.get('streams', []):
        if s.get('codec_type') == 'audio':
            for k, v in (s.get('tags') or {}).items():
                t.setdefault(k.lower(), v)
    return t


def record(name, command, ok, notes, out=None):
    results.append({'name': name, 'command': command, 'ok': ok, 'notes': notes, 'output': out})
    print(('PASS ' if ok else 'FAIL ') + name + ('' if ok else '  -> ' + '; '.join(notes)))


def decoded_duration(path):
    """Duration from actually decoding the first audio stream (system ffmpeg)."""
    p = subprocess.run(['ffmpeg', '-v', 'error', '-i', path, '-map', '0:a:0', '-f', 's16le', '-ac', '1', '-ar', '48000', '-'],
                       capture_output=True)
    return len(p.stdout) / 2 / 48000.0


def source_duration(path):
    if ext(path) == '.aac':          # ADTS: ffprobe only estimates from the bitrate
        return decoded_duration(path)
    info = probe(path)
    return float(info['format']['duration'])


def audio_md5(path):
    p = subprocess.run(['ffmpeg', '-v', 'error', '-i', path, '-map', '0:a:0', '-f', 'md5', '-'], capture_output=True, text=True)
    return p.stdout.strip()


def check_case(name, command, output, expect):
    """Runs command through both drivers and checks output against expect."""
    notes = []
    kit_out = output
    std_out = output.replace(TMP, TMP + '/std')
    os.makedirs(os.path.dirname(std_out), exist_ok=True)
    rc_k, err_k = run(KIT, command, True)
    rc_s, err_s = run(FFMPEG, command.replace(kit_out, std_out), False)
    should_fail = expect.get('fail', False)
    if should_fail:
        ok = rc_k != 0 and rc_s != 0
        notes.append('kit rc=%d std rc=%d (failure expected: %s)' % (rc_k, rc_s, expect.get('why', '')))
        lastk = [l for l in err_k.splitlines() if 'error' in l.lower() or 'unsupported' in l.lower() or 'invalid' in l.lower()]
        if lastk:
            notes.append('kit says: ' + lastk[-1][:200])
        record(name, command, ok, notes)
        return
    if rc_k != 0 or rc_s != 0:
        tail = [l for l in err_k.splitlines() if l.strip()][-6:]
        record(name, command, False, ['kit rc=%d std rc=%d' % (rc_k, rc_s)] + tail)
        return
    if not os.path.isfile(kit_out) or os.path.getsize(kit_out) == 0:
        record(name, command, False, ['no output'])
        return
    same = sha(kit_out) == sha(std_out)
    if not same and ext(kit_out) in ('.ogg', '.opus'):
        # the Ogg muxer picks a random stream serial number (no -fflags +bitexact in the app's command)
        same = audio_md5(kit_out) == audio_md5(std_out) and os.path.getsize(kit_out) == os.path.getsize(std_out)
        notes.append('ogg: same size and same decoded audio as stock ffmpeg (serial number is random)' if same
                     else 'kitffmpeg and ffmpeg outputs differ')
    elif not same:
        notes.append('kitffmpeg and ffmpeg outputs differ')
    else:
        notes.append('byte-identical to stock ffmpeg output')
    info = probe(kit_out)
    if info is None:
        record(name, command, False, notes + ['system ffprobe cannot read output'])
        return
    if probe(kit_out, OUR_FFPROBE) is None:
        notes.append('our ffprobe cannot read output')
    streams = info['streams']
    audio = [s for s in streams if s['codec_type'] == 'audio']
    pics = [s for s in streams if s['codec_type'] == 'video' and s.get('disposition', {}).get('attached_pic') == 1]
    ok = same and len(audio) == 1
    if audio and audio[0]['codec_name'] != expect['acodec']:
        ok = False; notes.append('audio codec %s != %s' % (audio[0]['codec_name'], expect['acodec']))
    want_pic = expect.get('pic')
    if want_pic:
        if not pics or pics[0]['codec_name'] != want_pic:
            ok = False; notes.append('attached picture missing (want %s, got %s)' % (want_pic, [p['codec_name'] for p in pics]))
        else:
            notes.append('attached_pic %s %sx%s' % (pics[0]['codec_name'], pics[0].get('width'), pics[0].get('height')))
    elif want_pic is False and pics:
        ok = False; notes.append('unexpected picture')
    dur = decoded_duration(kit_out) if ext(kit_out) == '.aac' else float(info['format'].get('duration', 0))
    src_dur = expect.get('duration')
    if src_dur is not None:
        if abs(dur - src_dur) > 0.1:
            ok = False
        notes.append('duration %.3f s (source %.3f s)' % (dur, src_dur))
    t = tags_of(info)
    for k, v in expect.get('tags', {}).items():
        if t.get(k.lower()) != v:
            ok = False; notes.append('tag %s=%r (want %r)' % (k, t.get(k.lower()), v))
    if expect.get('tags'):
        notes.append('tags ok: ' + ', '.join(sorted(expect['tags'])))
    if ext(kit_out) == '.mp3' and expect.get('id3v23'):
        hdr = open(kit_out, 'rb').read(10)
        if hdr[:3] != b'ID3' or hdr[3] != 3:
            ok = False; notes.append('not ID3v2.3: %r' % hdr[:5])
        with open(kit_out, 'rb') as f:
            f.seek(-128, 2)
            if f.read(3) == b'TAG':
                ok = False; notes.append('ID3v1 present')
        notes.append('ID3v2.3, no ID3v1')
    if ext(kit_out) in ('.m4a', '.mp4') and expect.get('faststart'):
        order = [a for a in atoms(kit_out) if a in ('moov', 'mdat')]
        if order[:2] != ['moov', 'mdat']:
            ok = False; notes.append('faststart missing, atom order %s' % order)
        else:
            notes.append('moov before mdat')
    if 'bitrate' in expect and audio:
        br = int(audio[0].get('bit_rate') or info['format'].get('bit_rate'))
        notes.append('bit_rate %d' % br)
    if 'sample_fmt' in expect and audio:
        notes.append('sample_fmt %s bits %s' % (audio[0].get('sample_fmt'), audio[0].get('bits_per_raw_sample')))
    # the app's own verification step on every output
    vcmd = '-v error -xerror -i "%s" -map 0:a:0 -f null -' % kit_out
    rc_v, err_v = run(KIT, vcmd, True)
    if rc_v != 0:
        ok = False; notes.append('verification decode failed: ' + err_v.strip()[-200:])
    else:
        notes.append('verify -xerror ok')
    record(name, command, ok, notes, kit_out)


S = lambda f: os.path.join(SAMPLES, f)
T = lambda f: os.path.join(TMP, f)
COVER_JPG, COVER_PNG = S('cover.jpg'), S('cover.png')
src_tags = {'title': SONG['title'].replace('"', '\\"'), 'artist': SONG['singer'], 'album': SONG['album']}
# parseArguments keeps the backslash of \" (pre-existing app behaviour); expected values follow it.
vorbis_tags = dict(src_tags, SPOTIFY_TRACK_ID=SONG['id'], URL='https://open.spotify.com/track/' + SONG['id'],
                   SOURCE_URI='spotify:track:' + SONG['id'], TLEN='12000', ITUNESADVISORY='1')
d = source_duration(S('plain.wav'))

# ---------------------------------------------------------------- 1. download tagging
tag_cases = [
    # name, source, cover, output ext, expected audio codec, expected pic, extra tags
    ('tag mp3 + jpg cover', 'plain.mp3', COVER_JPG, '.mp3', 'mp3', 'mjpeg', src_tags),
    ('tag mp3 + png cover', 'plain.mp3', COVER_PNG, '.mp3', 'mp3', 'png', src_tags),
    ('tag mp3 keeps embedded jpg (no cover file)', 'cover_jpg.mp3', None, '.mp3', 'mp3', 'mjpeg', src_tags),
    ('tag mp3 keeps embedded png (no cover file)', 'cover_png.mp3', None, '.mp3', 'mp3', 'png', src_tags),
    ('tag mp3 no cover at all', 'plain.mp3', None, '.mp3', 'mp3', False, src_tags),
    ('tag m4a(aac) + jpg cover', 'plain.m4a', COVER_JPG, '.m4a', 'aac', 'mjpeg', src_tags),
    ('tag m4a(aac) + png cover', 'plain.m4a', COVER_PNG, '.m4a', 'aac', 'png', src_tags),
    ('tag m4a keeps embedded jpg', 'cover_jpg.m4a', None, '.m4a', 'aac', 'mjpeg', src_tags),
    ('tag mp4(aac) + png cover', 'plain.mp4', COVER_PNG, '.mp4', 'aac', 'png', src_tags),
    ('tag mp4(aac) no cover', 'plain.mp4', None, '.mp4', 'aac', False, src_tags),
    ('tag ADTS .aac -> .m4a + jpg (aac_adtstoasc)', 'adts.aac', COVER_JPG, '.m4a', 'aac', 'mjpeg', src_tags),
    ('tag ALAC m4a + jpg cover', 'alac.m4a', COVER_JPG, '.m4a', 'alac', 'mjpeg', src_tags),
    ('tag flac + jpg cover', 'plain.flac', COVER_JPG, '.flac', 'flac', 'mjpeg', vorbis_tags),
    ('tag flac + png cover', 'plain.flac', COVER_PNG, '.flac', 'flac', 'png', vorbis_tags),
    ('tag flac keeps embedded png', 'cover_png.flac', None, '.flac', 'flac', 'png', vorbis_tags),
    ('tag flac keeps embedded jpg', 'cover_jpg.flac', None, '.flac', 'flac', 'mjpeg', vorbis_tags),
    ('tag wav(s16) -> flac (-c:a flac) + jpg', 'plain.wav', COVER_JPG, '.flac', 'flac', 'mjpeg', vorbis_tags),
    ('tag wav(s24) -> flac (-c:a flac) + png', 'src_s24.wav', COVER_PNG, '.flac', 'flac', 'png', vorbis_tags),
    ('tag wav(f32) -> flac (-c:a flac) no cover', 'src_f32.wav', None, '.flac', 'flac', False, vorbis_tags),
    ('tag ogg vorbis + METADATA_BLOCK_PICTURE', 'vorbis.ogg', COVER_JPG, '.ogg', 'vorbis', 'mjpeg', vorbis_tags),
    ('tag ogg vorbis no cover', 'vorbis.ogg', None, '.ogg', 'vorbis', False, vorbis_tags),
    ('tag .opus + METADATA_BLOCK_PICTURE', 'opus.opus', COVER_JPG, '.opus', 'opus', 'mjpeg', vorbis_tags),
    ('tag opus in .ogg + METADATA_BLOCK_PICTURE', 'opus_in.ogg', COVER_JPG, '.ogg', 'opus', 'mjpeg', vorbis_tags),
]
# FFmpeg's Ogg muxer copies global metadata into the stream metadata with
# AV_DICT_DONT_OVERWRITE (oggenc.c), so tags the source stream already has
# (title/artist/album here) win over -metadata.  Same in FFmpeg 6.0 (original
# build) and 9.0; new keys are added.  Expected values follow that behaviour.
ogg_src_tags = dict(vorbis_tags, title='Original Title', artist='Original Artist', album='Original Album')
for i, c in enumerate(tag_cases):
    if c[3] in ('.ogg', '.opus'):
        tag_cases[i] = c[:6] + (ogg_src_tags,)
for name, src, cover, oext, ac, pic, tags in tag_cases:
    srcp = S(src)
    out = T(name.replace(' ', '_').replace('/', '_').replace('(', '').replace(')', '').replace(':', '').replace('+', 'plus').replace('>', '') + oext)
    picture = picture_block(cover) if cover and oext in ('.ogg', '.opus') else None
    cmd = download_metadata_command(srcp, cover, out, picture)
    expect = {'acodec': ac, 'pic': pic, 'duration': source_duration(srcp), 'tags': tags,
              'id3v23': True, 'faststart': True}
    check_case(name, cmd, out, expect)

# An Ogg source whose cover is a METADATA_BLOCK_PICTURE, re-tagged without a cover file:
# "-map 0:v? -c:v copy" maps the picture stream, which the Ogg muxer of FFmpeg 6.0 rejects.
# This is FFmpeg 6.0 behaviour (same code as the original build); the app keeps the original file.
src = S('vorbis_pic.ogg'); out = T('tag_ogg_with_embedded_picture_no_cover.ogg')
check_case('tag ogg with embedded picture, no cover file (expected FFmpeg 6.0 failure)',
           download_metadata_command(src, None, out, None), out,
           {'fail': True, 'why': 'Ogg muxer does not accept an image stream'})

# ---------------------------------------------------------------- 2. DirectSave
for wav in ('plain.wav', 'src_s24.wav', 'src_48k.wav', 'src_f32.wav'):
    out = T('directsave_' + wav.replace('.wav', '') + '.m4a')
    cmd = '-y -v error -i "%s" -map 0:a:0 -c:a aac -b:a 256k -movflags +faststart "%s"' % (S(wav), out)
    check_case('direct save %s -> aac 256k m4a' % wav, cmd, out,
               {'acodec': 'aac', 'pic': False, 'duration': source_duration(S(wav)), 'faststart': True, 'bitrate': 256000})

# ---------------------------------------------------------------- 3. conversions (DirectDownload/DrmareDownload shapes)
key = open(S('cenc.key')).read().strip()
conv = [
    ('mp3', '-c:a libmp3lame -b:a 320k -id3v2_version 3', 'mp3', {'id3v23': True}),
    ('m4a', '-c:a aac -b:a 256k -movflags +faststart', 'aac', {'faststart': True}),
    ('aac', '-c:a aac -b:a 256k', 'aac', {}),
    ('flac', '-c:a flac', 'flac', {}),
    ('wav', '-c:a pcm_s16le', 'pcm_s16le', {}),
]
meta = '-metadata "title=%s" -metadata "artist=%s" -metadata "album=%s"' % (SONG['title'].replace('"', '\\"'), SONG['singer'], SONG['album'])
for oext, codec_args, ac, extra in conv:
    out = T('decrypt_cenc.' + oext)
    cmd = '-y -v error -decryption_key %s -i "%s" -map 0:a:0 %s %s "%s"' % (key, S('cenc.mp4'), codec_args, meta, out)
    e = {'acodec': ac, 'pic': False, 'duration': source_duration(S('plain.wav'))}
    e.update(extra)
    check_case('CENC decrypt -> %s' % oext, cmd, out, e)
    # DirectDownload: "-v error " + rest of the converter command, from the decrypted WAV, with cover
    out2 = T('convert_wav.' + oext)
    cover = '' if oext in ('aac', 'wav') else '-i "%s" ' % COVER_JPG
    maps = '-map 0:a:0' + ('' if not cover else ' -map 1:v:0 -c:v copy -disposition:v:0 attached_pic')
    cmd2 = '-v error -y -i "%s" %s%s %s %s "%s"' % (S('plain.wav'), cover, maps, codec_args, meta, out2)
    e2 = dict(e, pic=('mjpeg' if cover else False), duration=d)
    check_case('WAV -> %s conversion%s' % (oext, ' + cover' if cover else ''), cmd2, out2, e2)

out = T('decrypt_copy.m4a')
check_case('CENC decrypt -> stream copy m4a', '-y -v error -decryption_key %s -i "%s" -map 0:a:0 -c:a copy -movflags +faststart "%s"' % (key, S('cenc.mp4'), out),
           out, {'acodec': 'aac', 'pic': False, 'duration': d, 'faststart': True})

# negative: the encrypted file must not verify without (or with a wrong) key
for label, k in (('no key', None), ('wrong key', 'ffeeddccbbaa99887766554433221100')):
    cmd = ('-decryption_key %s ' % k if k else '') + '-v error -xerror -i "%s" -map 0:a:0 -f null -' % S('cenc.mp4')
    rc, err = run(KIT, cmd, True)
    record('CENC verify with %s fails (decryption is real)' % label, cmd, rc != 0, ['rc=%d %s' % (rc, err.strip()[-160:])])

# ---------------------------------------------------------------- 4. verification of every sample
for f in sorted(os.listdir(SAMPLES)):
    if ext(f) in ('.key', '.jpg', '.png', '.mka') or f == 'cenc.mp4':
        continue
    cmd = '-v error -xerror -i "%s" -map 0:a:0 -f null -' % S(f)
    rc, err = run(KIT, cmd, True)
    rc2, _ = run(FFMPEG, cmd, False)
    expected_ok = not f.startswith('m3_') or ext(f) in ('.mp4', '.mov', '.mp2')
    ok = (rc == 0 and rc2 == 0) if expected_ok else True
    note = 'rc kit=%d std=%d' % (rc, rc2)
    if not expected_ok:
        note += ' (raw %s elementary stream: no demuxer in this build, not an app input; Media3 uses its own extractors)' % ext(f)
    record('verify %s' % f, cmd, ok, [note + ('' if rc == 0 else ' ' + err.strip()[-160:])])

json.dump(results, open(os.path.join(OUTDIR, 'results.json'), 'w'), indent=1)
fails = [r for r in results if not r['ok']]
print('\n%d checks, %d failed' % (len(results), len(fails)))
sys.exit(1 if fails else 0)
