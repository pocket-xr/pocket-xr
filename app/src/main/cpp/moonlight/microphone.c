#include "microphone.h"

#include <opus.h>
#include <stdlib.h>

struct PxMic {
    OpusEncoder* encoder;
    uint16_t seq;
};

PxMic* pxMicOpen(void) {
    PxMic* mic = calloc(1, sizeof(*mic));
    if (mic == NULL) return NULL;
    int err = 0;
    mic->encoder = opus_encoder_create(PX_MIC_RATE, 1, OPUS_APPLICATION_VOIP, &err);
    if (mic->encoder == NULL) {
        free(mic);
        return NULL;
    }
    opus_encoder_ctl(mic->encoder, OPUS_SET_BITRATE(32000));
    opus_encoder_ctl(mic->encoder, OPUS_SET_SIGNAL(OPUS_SIGNAL_VOICE));
    opus_encoder_ctl(mic->encoder, OPUS_SET_COMPLEXITY(5));
    return mic;
}

int pxMicPacket(PxMic* mic, const int16_t* pcm, uint8_t* out) {
    int n = opus_encode(mic->encoder, pcm, PX_MIC_FRAME, out + 2, PX_MIC_MAX_OPUS);
    if (n < 0) return n;
    out[0] = mic->seq & 0xFF;
    out[1] = mic->seq >> 8;
    mic->seq++;
    return n + 2;
}

void pxMicClose(PxMic* mic) {
    opus_encoder_destroy(mic->encoder);
    free(mic);
}
