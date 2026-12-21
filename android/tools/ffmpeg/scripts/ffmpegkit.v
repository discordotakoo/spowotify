/* Exports of libffmpegkit.so: the JNI entry points (same names as the original
   ffmpeg-kit-audio 6.0-2.LTS library) plus the two command entry points that a
   native test harness can call.  Everything else is internal. */
{
    global:
        JNI_OnLoad;
        Java_com_arthenica_ffmpegkit_*;
        ffmpeg_execute;
        ffprobe_execute;
    local: *;
};
