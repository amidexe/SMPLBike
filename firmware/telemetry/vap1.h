/* SPDX-License-Identifier: GPL-3.0-or-later
 * Read-only SMPL Bike VAP 1 payloads. No sensor I/O or VESC framing here.
 * The caller supplies one coherent sample from its own firmware.
 */
#ifndef SMPL_BIKE_VAP1_H
#define SMPL_BIKE_VAP1_H

#include <stdbool.h>
#include <stdint.h>
#include <string.h>

enum smpl_vap1_source {
    SMPL_VAP1_CAN_COUNTS = 0x00,
    SMPL_VAP1_ADC2_MV = 0x80
};

struct smpl_vap1_sample {
    enum smpl_vap1_source source;
    bool fresh;
    int32_t raw;           /* M600-compatible counts or ADC2 millivolts */
    int32_t centi_rpm;     /* Signed crank rpm times 100 */
};

enum { SMPL_VAP1_REPLY_SIZE = 10 };

/* Call inside COMM_CUSTOM_HW_DATA, after VESC has consumed command 119. */
static inline bool smpl_vap1_requested(const uint8_t *data, unsigned int len) {
    return len == 4 && memcmp(data, "VAP\001", 4) == 0;
}

/* The output includes command 119. Return zero for an unknown source.
 * Missing or invalid data produces a typed, unavailable reply.
 */
static inline unsigned int smpl_vap1_encode(
        uint8_t out[SMPL_VAP1_REPLY_SIZE], struct smpl_vap1_sample s) {
    if (s.source != SMPL_VAP1_CAN_COUNTS && s.source != SMPL_VAP1_ADC2_MV) {
        return 0;
    }

    const int32_t max_raw = s.source == SMPL_VAP1_ADC2_MV ? 3300 : 65535;
    const bool valid = s.fresh && s.raw >= 0 && s.raw <= max_raw &&
                       s.centi_rpm >= -25000 && s.centi_rpm <= 25000;
    const uint16_t raw = valid ? (uint16_t)s.raw : 0;
    const uint16_t rpm = valid ? (uint16_t)s.centi_rpm : 0;
    out[0] = 119;
    memcpy(out + 1, "VAP\001", 4);
    out[5] = (uint8_t)(s.source | (valid ? 1u : 0u));
    out[6] = (uint8_t)(raw >> 8);
    out[7] = (uint8_t)raw;
    out[8] = (uint8_t)(rpm >> 8);
    out[9] = (uint8_t)rpm;
    return SMPL_VAP1_REPLY_SIZE;
}

#endif
