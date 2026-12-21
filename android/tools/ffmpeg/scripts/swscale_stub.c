/*
 * Placeholder for libswscale.so (FFmpeg 6.0, LIBSWSCALE_7).
 *
 * The audio-only Spowotify build does not include libswscale: nothing the app
 * runs scales or converts images (cover art is stream-copied).  FFmpegKit's
 * Java NativeLoader still calls System.loadLibrary("swscale"), so a library
 * with the same file name, soname and symbol version node must exist.  It only
 * exports the three informational functions; no other library links to it.
 *
 * This file is part of the Spowotify FFmpeg build scripts and is licensed under
 * the GNU Lesser General Public License, version 2.1 or later.
 */
#define AV_VERSION_INT(a, b, c) ((a) << 16 | (b) << 8 | (c))

__attribute__((visibility("default"))) unsigned swscale_version(void)
{
    return AV_VERSION_INT(7, 1, 100);
}

__attribute__((visibility("default"))) const char *swscale_configuration(void)
{
    return "placeholder: libswscale not built (audio-only Spowotify FFmpeg build)";
}

__attribute__((visibility("default"))) const char *swscale_license(void)
{
    return "LGPL version 2.1 or later";
}
