/*
 * Um quadro-chave HEVC decodificado em software e já reduzido, para as miniaturas da linha do tempo (HevcFrame.kt).
 * O decodificador em software do Android só faz HEVC de 8 bits, e quase todo 4K é de 10. Compilado por
 * scripts/build-hevc-tv.sh com o FFmpeg (LGPL 2.1), só com o decodificador HEVC.
 */
#include <jni.h>
#include <stdlib.h>
#include <string.h>
#include <libavcodec/avcodec.h>
#include <libavutil/pixdesc.h>

typedef struct { AVCodecContext *av; AVPacket *pkt; AVFrame *frame; } Dec;

static void dec_free(Dec *d) {
    if (!d) return;
    av_frame_free(&d->frame);
    av_packet_free(&d->pkt);
    avcodec_free_context(&d->av);
    free(d);
}

JNIEXPORT jlong JNICALL Java_com_streamhub_anime_HevcFrame_open(JNIEnv *env, jclass cls) {
    const AVCodec *codec = avcodec_find_decoder(AV_CODEC_ID_HEVC);
    Dec *d = calloc(1, sizeof(Dec));
    if (!codec || !d) { free(d); return 0; }
    d->av = avcodec_alloc_context3(codec);
    d->pkt = av_packet_alloc();
    d->frame = av_frame_alloc();
    if (!d->av || !d->pkt || !d->frame) { dec_free(d); return 0; }
    d->av->thread_count = 2;
    d->av->thread_type = FF_THREAD_SLICE;
    d->av->skip_loop_filter = AVDISCARD_ALL;   /* não faz falta em 320 pixels */
    if (avcodec_open2(d->av, codec, NULL) < 0) { dec_free(d); return 0; }
    return (jlong) (intptr_t) d;
}

JNIEXPORT void JNICALL Java_com_streamhub_anime_HevcFrame_close(JNIEnv *env, jclass cls, jlong h) { dec_free((Dec *) (intptr_t) h); }

/* média de n x n pontos por pixel, sempre na escala de 8 bits */
static void shrink(const AVFrame *f, int plane, int w, int h, int shift, int wide, int out_w, int out_h, int n, jint *out) {
    memset(out, 0, sizeof(jint) * out_w * out_h);
    for (int j = 0; j < out_h * n; j++) {
        const uint8_t *row = f->data[plane] + (int64_t) (((int64_t) j * 2 + 1) * h / (out_h * n * 2)) * f->linesize[plane];
        jint *line = out + j / n * out_w;
        for (int i = 0; i < out_w * n; i++) {
            int x = (int) (((int64_t) i * 2 + 1) * w / (out_w * n * 2));
            line[i / n] += wide ? ((const uint16_t *) row)[x] >> shift : row[x];
        }
    }
    for (int i = 0; i < out_w * out_h; i++) out[i] /= n * n;
}

/*
 * data: parâmetros e quadro em Annex B. Preenche y/u/v (maxH linhas de outW) e info = altura, curva de cor, matriz e faixa
 * (números do H.273). Devolve 0 ou o erro do FFmpeg.
 */
JNIEXPORT jint JNICALL Java_com_streamhub_anime_HevcFrame_decode(JNIEnv *env, jclass cls, jlong handle, jbyteArray data, jint size,
        jint out_w, jint max_h, jintArray ya, jintArray ua, jintArray va, jintArray ia) {
    Dec *d = (Dec *) (intptr_t) handle;
    int r = av_new_packet(d->pkt, size);
    if (r < 0) return r;
    (*env)->GetByteArrayRegion(env, data, 0, size, (jbyte *) d->pkt->data);
    if ((*env)->ExceptionCheck(env)) { av_packet_unref(d->pkt); return AVERROR(EINVAL); }
    d->pkt->flags |= AV_PKT_FLAG_KEY;
    r = avcodec_send_packet(d->av, d->pkt);
    av_packet_unref(d->pkt);
    if (r >= 0) r = avcodec_send_packet(d->av, NULL);
    if (r >= 0) r = avcodec_receive_frame(d->av, d->frame);
    if (r >= 0) {
        const AVFrame *f = d->frame;
        const AVPixFmtDescriptor *p = av_pix_fmt_desc_get(f->format);
        int depth = p->comp[0].depth, wide = depth > 8;
        int h = (int) ((int64_t) out_w * f->height / f->width) & ~1;
        if (h < 80) h = 80;
        if (h > max_h) h = max_h;
        jint *buf = malloc(sizeof(jint) * out_w * h);
        jintArray outs[3] = { ya, ua, va };
        if (!buf) r = AVERROR(ENOMEM);
        for (int c = 0; buf && c < 3; c++) {
            if (c < p->nb_components) {
                int w0 = c ? AV_CEIL_RSHIFT(f->width, p->log2_chroma_w) : f->width;
                int h0 = c ? AV_CEIL_RSHIFT(f->height, p->log2_chroma_h) : f->height;
                shrink(f, c, w0, h0, depth - 8, wide, out_w, h, c ? 2 : 3, buf);
            } else for (int i = 0; i < out_w * h; i++) buf[i] = 128;
            (*env)->SetIntArrayRegion(env, outs[c], 0, out_w * h, buf);
        }
        free(buf);
        jint info[4] = { h, f->color_trc, f->colorspace, f->color_range };
        (*env)->SetIntArrayRegion(env, ia, 0, 4, info);
    }
    av_frame_unref(d->frame);
    avcodec_flush_buffers(d->av);
    return r < 0 ? r : 0;
}
