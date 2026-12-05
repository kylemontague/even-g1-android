/*
 * JNI bridge between com.even.g1.lc3.NativeLc3Codec and the vendored
 * google/liblc3 (Apache-2.0, see liblc3/LICENSE).
 */
#include <jni.h>
#include <stdint.h>
#include <stdlib.h>

#include "lc3.h"

typedef struct {
    void *mem;
    lc3_decoder_t decoder;
} g1_jni_decoder_t;

JNIEXPORT jlong JNICALL
Java_com_even_g1_lc3_NativeLc3Codec_nativeCreate(
        JNIEnv *env, jclass clazz, jint dt_us, jint sr_hz)
{
    (void)env;
    (void)clazz;

    unsigned size = lc3_decoder_size(dt_us, sr_hz);
    if (size == 0)
        return 0;

    g1_jni_decoder_t *d = malloc(sizeof(g1_jni_decoder_t));
    if (d == NULL)
        return 0;

    d->mem = malloc(size);
    if (d->mem == NULL) {
        free(d);
        return 0;
    }

    d->decoder = lc3_setup_decoder(dt_us, sr_hz, 0, d->mem);
    if (d->decoder == NULL) {
        free(d->mem);
        free(d);
        return 0;
    }

    return (jlong)(intptr_t)d;
}

JNIEXPORT void JNICALL
Java_com_even_g1_lc3_NativeLc3Codec_nativeDestroy(
        JNIEnv *env, jclass clazz, jlong handle)
{
    (void)env;
    (void)clazz;

    g1_jni_decoder_t *d = (g1_jni_decoder_t *)(intptr_t)handle;
    if (d == NULL)
        return;
    free(d->mem);
    free(d);
}

/*
 * Returns 0 on success, 1 when packet-loss concealment operated,
 * -1 on wrong parameters. `plc` forces concealment (null input).
 */
JNIEXPORT jint JNICALL
Java_com_even_g1_lc3_NativeLc3Codec_nativeDecode(
        JNIEnv *env, jclass clazz, jlong handle, jbyteArray in, jboolean plc,
        jshortArray out)
{
    (void)clazz;

    g1_jni_decoder_t *d = (g1_jni_decoder_t *)(intptr_t)handle;
    if (d == NULL || d->decoder == NULL)
        return -1;

    jbyte *in_ptr = NULL;
    jsize in_bytes = 0;
    if (!plc && in != NULL) {
        in_bytes = (*env)->GetArrayLength(env, in);
        in_ptr = (*env)->GetByteArrayElements(env, in, NULL);
        if (in_ptr == NULL)
            return -1;
    }

    jshort *pcm = (*env)->GetShortArrayElements(env, out, NULL);
    jint ret = -1;
    if (pcm != NULL) {
        ret = lc3_decode(d->decoder, in_ptr, in_bytes,
                LC3_PCM_FORMAT_S16, pcm, 1);
        (*env)->ReleaseShortArrayElements(env, out, pcm, 0);
    }

    if (in_ptr != NULL)
        (*env)->ReleaseByteArrayElements(env, in, in_ptr, JNI_ABORT);

    return ret;
}
