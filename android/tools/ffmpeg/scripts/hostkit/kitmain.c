/*
 * Host (x86_64 Linux) test harness for ffmpeg-kit's own fftools sources.
 *
 * libffmpegkit.so on Android = ffmpegkit.c (JNI glue) + the fftools_*.c files.
 * This file replaces only the JNI glue: it provides the few globals and
 * callbacks the fftools expect from ffmpegkit.c and runs ffmpeg_execute()
 * exactly the way FFmpegKitConfig.nativeFFmpegExecute() does (argv[0] =
 * "ffmpeg", default log level AV_LOG_INFO, session id set), so the same
 * command-line driver code that runs on the phone is exercised here against
 * the host build of the identical FFmpeg component set.
 *
 * Usage: kitffmpeg <ffmpeg arguments...>
 *        kitffmpeg --ffprobe <ffprobe arguments...>
 *        kitffmpeg --cmd "<one command string, split like FFmpegKitConfig.parseArguments>"
 *
 * LGPL-2.1-or-later (test code of the Spowotify FFmpeg build).
 */
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "libavutil/log.h"

int ffmpeg_execute(int argc, char **argv);
int ffprobe_execute(int argc, char **argv);

/* --- globals normally defined in ffmpegkit.c -------------------------------- */
volatile int handleSIGQUIT = 1;
volatile int handleSIGINT  = 1;
volatile int handleSIGTERM = 1;
volatile int handleSIGXCPU = 1;
volatile int handleSIGPIPE = 1;
__thread long globalSessionId = 0;
static volatile int cancelled = 0;

void cancelSession(long id) { (void)id; cancelled = 1; }
int cancelRequested(long id) { (void)id; return cancelled; }

/* ffmpegkit.c forwards every log line to Java; here they go to stderr. */
void ffmpegkit_log_callback_function(void *ptr, int level, const char *format, va_list vargs)
{
    av_log_default_callback(ptr, level, format, vargs);
}

/* Port of FFmpegKitConfig.parseArguments() (Java). */
static int parse_arguments(const char *cmd, char ***out)
{
    size_t n = strlen(cmd);
    char **list = calloc(n + 2, sizeof(char *));
    char *cur = calloc(n + 1, 1);
    size_t len = 0;
    int count = 0, sq = 0, dq = 0;
    for (size_t i = 0; i < n; i++) {
        char prev = i > 0 ? cmd[i - 1] : 0;
        char c = cmd[i];
        if (c == ' ') {
            if (sq || dq) cur[len++] = c;
            else if (len > 0) { cur[len] = 0; list[count++] = strdup(cur); len = 0; }
        } else if (c == '\'' && (i == 0 || prev != '\\')) {
            if (sq) sq = 0; else if (dq) cur[len++] = c; else sq = 1;
        } else if (c == '"' && (i == 0 || prev != '\\')) {
            if (dq) dq = 0; else if (sq) cur[len++] = c; else dq = 1;
        } else {
            cur[len++] = c;
        }
    }
    if (len > 0) { cur[len] = 0; list[count++] = strdup(cur); }
    free(cur);
    *out = list;
    return count;
}

int main(int argc, char **argv)
{
    int probe = 0;
    char **args = argv + 1;
    int nargs = argc - 1;

    if (nargs > 0 && !strcmp(args[0], "--ffprobe")) { probe = 1; args++; nargs--; }
    if (nargs == 2 && !strcmp(args[0], "--cmd")) {
        nargs = parse_arguments(args[1], &args);
    }

    char **v = calloc(nargs + 2, sizeof(char *));
    v[0] = probe ? "ffprobe" : "ffmpeg";
    for (int i = 0; i < nargs; i++) v[i + 1] = args[i];

    av_log_set_level(AV_LOG_INFO);   /* configuredLogLevel default in ffmpegkit.c */
    globalSessionId = 1;
    int rc = probe ? ffprobe_execute(nargs + 1, v) : ffmpeg_execute(nargs + 1, v);
    return rc;
}
