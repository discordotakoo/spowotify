/*
 * Exercises the decoders the way Media3's libffmpegJNI.so (ffmpeg_jni.cc) does:
 * avcodec_find_decoder_by_name(<FfmpegLibrary.getCodecName()>), a fresh context
 * with only extradata / raw rate+channels set, request_sample_fmt, avcodec_open2,
 * avcodec_send_packet/avcodec_receive_frame, then swr_alloc_set_opts2 + swr_init +
 * swr_get_out_samples + swr_convert to S16 or FLT.  Packets come from libavformat
 * only as a stand-in for Media3's own extractors.
 *
 * Usage: media3check --names            (lists what each Media3 name resolves to)
 *        media3check FILE CODECNAME [float]
 */
#include <stdio.h>
#include <string.h>
#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/channel_layout.h>
#include <libavutil/samplefmt.h>
#include <libswresample/swresample.h>

static const char *names[] = { "aac", "mp3", "ac3", "eac3", "truehd", "dca", "vorbis", "opus",
    "amrnb", "amrwb", "flac", "alac", "pcm_mulaw", "pcm_alaw", "h264", "hevc", NULL };

int main(int argc, char **argv)
{
    if (argc == 2 && !strcmp(argv[1], "--names")) {
        int missing = 0;
        for (int i = 0; names[i]; i++) {
            const AVCodec *c = avcodec_find_decoder_by_name(names[i]);
            printf("%-10s -> %s%s%s\n", names[i], c ? c->name : "(none)", c ? " : " : "", c ? c->long_name : "");
            if (!c && i < 14) missing++;
        }
        return missing ? 1 : 0;
    }
    if (argc < 3) return 2;
    const char *file = argv[1], *name = argv[2];
    int out_float = argc > 3 && !strcmp(argv[3], "float");

    AVFormatContext *fmt = NULL;
    if (avformat_open_input(&fmt, file, NULL, NULL) < 0) { printf("FAIL open %s\n", file); return 1; }
    if (avformat_find_stream_info(fmt, NULL) < 0) { printf("FAIL info\n"); return 1; }
    int si = av_find_best_stream(fmt, AVMEDIA_TYPE_AUDIO, -1, -1, NULL, 0);
    if (si < 0) { printf("FAIL no audio\n"); return 1; }
    AVCodecParameters *par = fmt->streams[si]->codecpar;

    const AVCodec *codec = avcodec_find_decoder_by_name(name);
    if (!codec) { printf("FAIL no decoder named %s\n", name); return 1; }
    AVCodecContext *ctx = avcodec_alloc_context3(codec);
    ctx->request_sample_fmt = out_float ? AV_SAMPLE_FMT_FLT : AV_SAMPLE_FMT_S16;
    if (par->extradata_size > 0) {
        ctx->extradata = av_malloc(par->extradata_size + AV_INPUT_BUFFER_PADDING_SIZE);
        memset(ctx->extradata + par->extradata_size, 0, AV_INPUT_BUFFER_PADDING_SIZE);
        memcpy(ctx->extradata, par->extradata, par->extradata_size);
        ctx->extradata_size = par->extradata_size;
    }
    if (ctx->codec_id == AV_CODEC_ID_PCM_MULAW || ctx->codec_id == AV_CODEC_ID_PCM_ALAW) {
        ctx->sample_rate = par->sample_rate;
        av_channel_layout_default(&ctx->ch_layout, par->ch_layout.nb_channels);
    }
    ctx->err_recognition = AV_EF_IGNORE_ERR;
    int r = avcodec_open2(ctx, codec, NULL);
    if (r < 0) { char e[128]; av_strerror(r, e, sizeof e); printf("FAIL open2 %s\n", e); return 1; }

    AVPacket *pkt = av_packet_alloc();
    AVFrame *frame = av_frame_alloc();
    SwrContext *swr = NULL;
    long long samples = 0; int rate = 0, ch = 0, errors = 0;
    enum AVSampleFormat outfmt = out_float ? AV_SAMPLE_FMT_FLT : AV_SAMPLE_FMT_S16;
    for (;;) {
        int rr = av_read_frame(fmt, pkt);
        if (rr < 0) { avcodec_send_packet(ctx, NULL); }
        else if (pkt->stream_index != si) { av_packet_unref(pkt); continue; }
        else if (avcodec_send_packet(ctx, pkt) < 0) errors++;
        while (avcodec_receive_frame(ctx, frame) == 0) {
            rate = frame->sample_rate; ch = frame->ch_layout.nb_channels;
            if (!swr) {
                if (swr_alloc_set_opts2(&swr, &frame->ch_layout, outfmt, rate, &frame->ch_layout,
                                        frame->format, rate, 0, NULL) < 0 || swr_init(swr) < 0) {
                    printf("FAIL swr\n"); return 1;
                }
            }
            int outn = swr_get_out_samples(swr, frame->nb_samples);
            int size = av_samples_get_buffer_size(NULL, ch, outn, outfmt, 1);
            uint8_t *buf = av_malloc(size);
            int got = swr_convert(swr, &buf, outn, (const uint8_t **)frame->data, frame->nb_samples);
            if (got < 0) { printf("FAIL swr_convert\n"); return 1; }
            samples += got;
            av_free(buf);
        }
        av_packet_unref(pkt);
        if (rr < 0) break;
    }
    double secs = rate ? (double)samples / rate : 0;
    printf("OK %-28s name=%-9s decoder=%-9s in_fmt=%s out=%s rate=%d ch=%d seconds=%.3f send_errors=%d bytes_per_sample=%d\n",
           file, name, codec->name, av_get_sample_fmt_name(ctx->sample_fmt), av_get_sample_fmt_name(outfmt),
           rate, ch, secs, errors, av_get_bytes_per_sample(outfmt));
    swr_free(&swr); av_frame_free(&frame); av_packet_free(&pkt); avcodec_free_context(&ctx); avformat_close_input(&fmt);
    return (samples > 0 && errors == 0) ? 0 : 1;
}
