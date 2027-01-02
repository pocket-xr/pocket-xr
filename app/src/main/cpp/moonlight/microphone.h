// Unreleased: the phone's (or the glasses') microphone for a PC screen on a Mac: one 20 ms Opus packet a control message.
#pragma once

#include <stdint.h>

#define PX_MIC_RATE 48000
#define PX_MIC_FRAME 960    // 20 ms
#define PX_MIC_MAX_OPUS 200 // the control stream's plaintext buffer is 256 bytes
#define PX_MIC_MAX_PACKET (2 + PX_MIC_MAX_OPUS)

typedef struct PxMic PxMic;

PxMic* pxMicOpen(void);
// One frame of mono samples into [out], PX_MIC_MAX_PACKET long: the packet's number (two bytes, low first), then the Opus.
// Returns the length, or an Opus error (negative).
int pxMicPacket(PxMic* mic, const int16_t* pcm, uint8_t* out);
void pxMicClose(PxMic* mic);
