#!/usr/bin/env python3
"""Static checks of the Android libraries in OUT/jni/<abi> against the originals.

  * LOAD segment alignment, NEEDED, SONAME
  * every symbol imported by libffmpegJNI.so (original Media3 JNI library) and
    by each new library resolves, with the same symbol version, in the library
    named by NEEDED
  * exported dynamic symbols compared with the original library of the same name
  * decoder presence for every Media3 FfmpegLibrary.getCodecName() name
    (ff_<name>_decoder in the unstripped build of the shipped libavcodec.so,
    matched by GNU build-id)
  * sizes: stripped and deflate -9, new vs original

Usage: check_android.py WORK REFDIR OUTDIR    (writes OUTDIR/android-checks.md and .json)
"""
import json, os, re, subprocess, sys, zipfile, io

WORK, REF, OUTDIR = sys.argv[1:4]
TC = os.path.join(WORK, 'tools/android-ndk-r30/toolchains/llvm/prebuilt/linux-x86_64/bin')
READELF = os.path.join(TC, 'llvm-readelf')
NM = os.path.join(TC, 'llvm-nm')
ABIS = ['arm64-v8a', 'armeabi-v7a']
SYSTEM_LIBS = {'libc.so', 'libm.so', 'libdl.so', 'liblog.so', 'libz.so', 'libandroid.so'}
MEDIA3 = ['aac', 'mp3', 'ac3', 'eac3', 'truehd', 'dca', 'vorbis', 'opus', 'amrnb', 'amrwb',
          'flac', 'alac', 'pcm_mulaw', 'pcm_alaw']


def sh(*a):
    return subprocess.run(a, capture_output=True, text=True, check=True).stdout


def dynsyms(path):
    """Returns (exports, imports) as sets of 'name@VERSION' (VERSION may be '')."""
    exports, imports = set(), set()
    for line in sh(READELF, '--dyn-syms', '-W', path).splitlines():
        f = line.split()
        if len(f) < 8 or not f[0].rstrip(':').isdigit():
            continue
        ndx, bind, name = f[6], f[4], f[7]
        if not name or bind == 'LOCAL':
            continue
        if '@@' in name:
            n, v = name.split('@@', 1)
        elif '@' in name:
            n, v = name.split('@', 1)
        else:
            n, v = name, ''
        if ndx == 'UND':
            imports.add((n, v))
        else:
            exports.add((n, v))
    return exports, imports


def dynamic(path):
    needed, soname = [], None
    for line in sh(READELF, '-d', path).splitlines():
        m = re.search(r'\((NEEDED|SONAME)\).*\[(.*)\]', line)
        if m:
            if m.group(1) == 'NEEDED':
                needed.append(m.group(2))
            else:
                soname = m.group(2)
    return needed, soname


def aligns(path):
    return sorted({l.split()[-1] for l in sh(READELF, '-lW', path).splitlines() if l.strip().startswith('LOAD')})


def build_id(path):
    m = re.search(r'Build ID: ([0-9a-f]+)', sh(READELF, '-n', path))
    return m.group(1) if m else None


def deflate9(path):
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, 'w', zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        z.write(path, os.path.basename(path))
    with zipfile.ZipFile(buf) as z:
        return z.infolist()[0].compress_size


report = {'abis': {}}
md = []
for abi in ABIS:
    new_dir = os.path.join(WORK, 'out/jni', abi)
    old_dir = os.path.join(REF, 'aar/jni', abi)
    jni = os.path.join(REF, 'ffmpegJNI', abi, 'libffmpegJNI.so')
    libs = sorted(f for f in os.listdir(new_dir) if f.endswith('.so'))
    info = {}
    for f in libs:
        p = os.path.join(new_dir, f)
        ex, im = dynsyms(p)
        needed, soname = dynamic(p)
        info[f] = {'exports': ex, 'imports': im, 'needed': needed, 'soname': soname, 'align': aligns(p),
                   'size': os.path.getsize(p), 'deflate9': deflate9(p)}
    a = {'libs': {}, 'problems': []}
    md.append('## %s\n' % abi)
    md.append('| library | SONAME | LOAD align | NEEDED |')
    md.append('|---|---|---|---|')
    for f in libs:
        i = info[f]
        md.append('| %s | %s | %s | %s |' % (f, i['soname'], ', '.join(i['align']), ' '.join(i['needed'])))
        if f != 'libc++_shared.so' and i['align'] != ['0x4000']:
            a['problems'].append('%s: LOAD alignment %s' % (f, i['align']))
        if i['soname'] != f:
            a['problems'].append('%s: SONAME %s' % (f, i['soname']))
    md.append('')

    # import resolution: libffmpegJNI.so + every new library
    def resolve(name, needed, imports):
        unresolved = []
        for sym, ver in sorted(imports):
            found = False
            for n in needed:
                if n in SYSTEM_LIBS:
                    continue
                if n in info and ((sym, ver) in info[n]['exports'] or (ver == '' and any(s == sym for s, _ in info[n]['exports']))):
                    found = True
                    break
            if not found:
                # unversioned imports normally come from system libraries
                if ver and not ver.startswith(('LIBC', 'LIBDL', 'LIBM', 'LIBLOG')):
                    unresolved.append('%s@%s' % (sym, ver))
                elif not ver and not any(n in info for n in needed):
                    pass
        return unresolved

    jex, jim = dynsyms(jni)
    jneeded, _ = dynamic(jni)
    ffmpeg_imports = sorted('%s@%s' % (s, v) for s, v in jim if v.startswith(('LIBAV', 'LIBSW')))
    un = resolve('libffmpegJNI.so', jneeded, jim)
    md.append('**libffmpegJNI.so (original Media3 JNI library)**: NEEDED %s; imports %d FFmpeg symbols, unresolved: %s\n'
              % (' '.join(jneeded), len(ffmpeg_imports), ', '.join(un) if un else 'none'))
    if un:
        a['problems'].append('libffmpegJNI.so unresolved: %s' % un)
    missing_needed = [n for n in jneeded if n not in SYSTEM_LIBS and n not in info]
    if missing_needed:
        a['problems'].append('libffmpegJNI.so NEEDED not shipped: %s' % missing_needed)
    a['jni_imports'] = ffmpeg_imports
    for f in libs:
        un = resolve(f, info[f]['needed'], info[f]['imports'])
        if un:
            a['problems'].append('%s unresolved: %s' % (f, un))
        mn = [n for n in info[f]['needed'] if n not in SYSTEM_LIBS and n not in info]
        if mn:
            a['problems'].append('%s NEEDED not shipped: %s' % (f, mn))

    # exports vs original
    md.append('| library | original exports | new exports | missing in new | extra in new |')
    md.append('|---|---|---|---|---|')
    details = []
    for f in libs:
        op = os.path.join(old_dir, f)
        if not os.path.exists(op):
            continue
        oex, _ = dynsyms(op)
        norm = lambda s: {(n, v) for n, v in s if not n.startswith('__emutls_t.')}
        old = {(n.replace('__emutls_v.', ''), v) for n, v in norm(oex)}
        new = norm(info[f]['exports'])
        missing = sorted(old - new)
        extra = sorted(new - old)
        a['libs'][f] = {'missing': ['%s@%s' % m for m in missing], 'extra': ['%s@%s' % e for e in extra]}
        md.append('| %s | %d | %d | %d | %d |' % (f, len(old), len(new), len(missing), len(extra)))
        if missing or extra:
            details.append((f, missing, extra))
    md.append('')
    for f, missing, extra in details:
        md.append('<details><summary>%s: %d missing, %d extra</summary>\n' % (f, len(missing), len(extra)))
        if missing:
            md.append('Missing: ' + ', '.join('`%s%s`' % (n, '@' + v if v else '') for n, v in missing) + '\n')
        if extra:
            md.append('Extra: ' + ', '.join('`%s%s`' % (n, '@' + v if v else '') for n, v in extra) + '\n')
        md.append('</details>\n')
    jni_old = {n for n, v in dynsyms(os.path.join(old_dir, 'libffmpegkit.so'))[0] if n.startswith('Java_')}
    jni_new = {n for n, v in info['libffmpegkit.so']['exports'] if n.startswith('Java_')}
    jabi_old = {n for n, v in dynsyms(os.path.join(old_dir, 'libffmpegkit_abidetect.so'))[0] if n.startswith('Java_') or n == 'JNI_OnLoad'}
    jabi_new = {n for n, v in info['libffmpegkit_abidetect.so']['exports'] if n.startswith('Java_') or n == 'JNI_OnLoad'}
    md.append('JNI symbols: libffmpegkit.so original %d / new %d, missing %s; libffmpegkit_abidetect.so original %d / new %d, missing %s; JNI_OnLoad exported: %s\n'
              % (len(jni_old), len(jni_new), sorted(jni_old - jni_new) or 'none', len(jabi_old), len(jabi_new),
                 sorted(jabi_old - jabi_new) or 'none', ('JNI_OnLoad', '') in info['libffmpegkit.so']['exports']))
    if jni_old - jni_new or jabi_old - jabi_new:
        a['problems'].append('JNI symbols missing')

    # decoders
    shipped = os.path.join(new_dir, 'libavcodec.so')
    unstripped = os.path.join(WORK, 'build', abi, 'ffmpeg/libavcodec/libavcodec.so.60')
    bid_s, bid_u = build_id(shipped), build_id(unstripped)
    syms = set(l.split()[-1] for l in sh(NM, unstripped).splitlines() if l.strip())
    present = {n: ('ff_%s_decoder' % n) in syms for n in MEDIA3}
    md.append('Media3 decoders in libavcodec.so (build-id %s, unstripped twin %s): %s\n'
              % (bid_s, 'matches' if bid_s == bid_u else 'DIFFERS',
                 ', '.join('%s %s' % (n, 'yes' if ok else 'NO') for n, ok in present.items())))
    if bid_s != bid_u or not all(present.values()):
        a['problems'].append('decoder check failed')
    a['decoders'] = present

    # sizes
    rows = []
    for f in sorted(set(libs) | set(os.listdir(old_dir))):
        if not f.endswith('.so'):
            continue
        op = os.path.join(old_dir, f)
        o = (os.path.getsize(op), deflate9(op)) if os.path.exists(op) else (0, 0)
        n = (info[f]['size'], info[f]['deflate9']) if f in info else (0, 0)
        rows.append((f, o, n))
    a['sizes'] = rows
    a['size_totals'] = {'old': [sum(r[1][0] for r in rows), sum(r[1][1] for r in rows)],
                        'new': [sum(r[2][0] for r in rows), sum(r[2][1] for r in rows)]}
    md.append('Problems: %s\n' % ('; '.join(a['problems']) if a['problems'] else 'none'))
    report['abis'][abi] = a

with open(os.path.join(OUTDIR, 'android-checks.md'), 'w') as fh:
    fh.write('\n'.join(md) + '\n')
json.dump(report, open(os.path.join(OUTDIR, 'android-checks.json'), 'w'), indent=1, default=list)
print('\n'.join(md))
sys.exit(1 if any(report['abis'][a]['problems'] for a in ABIS) else 0)
