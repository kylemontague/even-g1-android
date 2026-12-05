#include <math.h>
#include <stdio.h>
#include <stdlib.h>

#include "lc3.h"

/*
 * Host smoke test for the vendored liblc3 sources, exercising the exact API
 * sequence the JNI bridge uses: lc3_setup_decoder(10ms, 16kHz, 0, mem),
 * lc3_decode(..., LC3_PCM_FORMAT_S16, pcm, 1) and NULL-input PLC.
 * Compiled and run by CI (gcc); not part of the Android build.
 */
int main(void) {
    const int dt_us = 10000;
    const int sr_hz = 16000;
    const int ns = lc3_frame_samples(dt_us, sr_hz);
    const int nbytes = 20; /* 16 kbps, matches the Even G1 mic stream */

    if (ns != 160) {
        printf("unexpected frame samples: %d\n", ns);
        return 1;
    }

    void *emem = malloc(lc3_encoder_size(dt_us, sr_hz));
    void *dmem = malloc(lc3_decoder_size(dt_us, sr_hz));
    lc3_encoder_t enc = lc3_setup_encoder(dt_us, sr_hz, 0, emem);
    lc3_decoder_t dec = lc3_setup_decoder(dt_us, sr_hz, 0, dmem);
    if (enc == NULL || dec == NULL) {
        printf("codec setup failed\n");
        return 1;
    }

    const int frames = 30;
    int16_t *in = malloc(frames * ns * sizeof(int16_t));
    int16_t *out = malloc(frames * ns * sizeof(int16_t));
    uint8_t frame[400];

    for (int f = 0; f < frames; f++) {
        for (int i = 0; i < ns; i++) {
            in[f * ns + i] = (int16_t)(8000.0 * sin(2.0 * M_PI * 440.0 * (f * ns + i) / sr_hz));
        }
        lc3_encode(enc, LC3_PCM_FORMAT_S16, in + f * ns, 1, nbytes, frame);
        int ret = lc3_decode(dec, frame, nbytes, LC3_PCM_FORMAT_S16, out + f * ns, 1);
        if (ret != 0) {
            printf("decode returned %d on frame %d\n", ret, f);
            return 1;
        }
    }

    /* The codec introduces a small time offset; find the best alignment. */
    double best_rms = 1e30;
    for (int shift = -10; shift <= 10; shift++) {
        double err = 0.0;
        int n = 0;
        for (int i = 10 * ns; i < frames * ns; i++) {
            int j = i + shift;
            if (j < 0 || j >= frames * ns) continue;
            double d = out[i] - in[j];
            err += d * d;
            n++;
        }
        if (n > 0) best_rms = fmin(best_rms, sqrt(err / n));
    }
    printf("best aligned rms error: %.1f\n", best_rms);

    int16_t plc_out[160];
    int plc = lc3_decode(dec, NULL, 0, LC3_PCM_FORMAT_S16, plc_out, 1);
    printf("plc ret: %d\n", plc);

    free(in);
    free(out);
    free(emem);
    free(dmem);

    if (best_rms > 1200.0 || plc < 0) {
        printf("smoke test failed\n");
        return 1;
    }
    printf("lc3 host smoke test passed\n");
    return 0;
}
