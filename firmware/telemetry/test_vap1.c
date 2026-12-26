/* SPDX-License-Identifier: GPL-3.0-or-later
 * Host-only examples for vap1.h. No device or firmware toolchain required.
 */
#include "vap1.h"
#include <stdio.h>

static const struct {
    const char *name;
    struct smpl_vap1_sample sample;
    uint8_t tail[5]; /* Flags, raw high/low, cadence high/low */
} cases[] = {
    {"CAN",       {SMPL_VAP1_CAN_COUNTS, true, 1534, 7100}, {0x01, 0x05, 0xfe, 0x1b, 0xbc}},
    {"stopped",   {SMPL_VAP1_CAN_COUNTS, true, 750, 0},     {0x01, 0x02, 0xee, 0, 0}},
    {"stale CAN", {SMPL_VAP1_CAN_COUNTS, false, 1534, 7100},{0x00, 0, 0, 0, 0}},
    {"ADC2",      {SMPL_VAP1_ADC2_MV, true, 800, 6025},     {0x81, 0x03, 0x20, 0x17, 0x89}},
    {"reverse",   {SMPL_VAP1_ADC2_MV, true, 1123, -2375},   {0x81, 0x04, 0x63, 0xf6, 0xb9}},
    {"no ADC2",   {SMPL_VAP1_ADC2_MV, false, 800, 6025},    {0x80, 0, 0, 0, 0}},
    {"ADC limit", {SMPL_VAP1_ADC2_MV, true, 3300, 25000},   {0x81, 0x0c, 0xe4, 0x61, 0xa8}},
    {"CAN limit", {SMPL_VAP1_CAN_COUNTS, true, 65535, -25000}, {0x01, 0xff, 0xff, 0x9e, 0x58}},
    {"ADC high",  {SMPL_VAP1_ADC2_MV, true, 3301, 123},     {0x80, 0, 0, 0, 0}},
    {"CAN high",  {SMPL_VAP1_CAN_COUNTS, true, 65536, 0},   {0x00, 0, 0, 0, 0}},
    {"negative",  {SMPL_VAP1_ADC2_MV, true, -1, 123},       {0x80, 0, 0, 0, 0}},
    {"rpm high",  {SMPL_VAP1_CAN_COUNTS, true, 0, 25001},   {0x00, 0, 0, 0, 0}},
    {"rpm low",   {SMPL_VAP1_ADC2_MV, true, 0, -25001},     {0x80, 0, 0, 0, 0}}
};

int main(void) {
    const uint8_t query[] = {0x77, 0x56, 0x41, 0x50, 0x01};
    uint8_t body[] = {'V', 'A', 'P', 1, 0};
    uint8_t out[SMPL_VAP1_REPLY_SIZE];
    if (!smpl_vap1_requested(query + 1, 4) || smpl_vap1_requested(query, 5) ||
        smpl_vap1_requested(body, 3) || smpl_vap1_requested(body, 5)) {
        fputs("FAIL request length\n", stderr);
        return 1;
    }
    for (unsigned int i = 0; i < 4; ++i) {
        body[i] ^= 3; /* Also checks VAP 2 when i == 3. */
        if (smpl_vap1_requested(body, 4)) {
            fputs("FAIL unrelated request\n", stderr);
            return 1;
        }
        body[i] ^= 3;
    }
    const struct smpl_vap1_sample unknown = {(enum smpl_vap1_source)0x40, true, 1000, 6000};
    if (smpl_vap1_encode(out, unknown) != 0) {
        fputs("FAIL unknown sensor type\n", stderr);
        return 1;
    }
    for (size_t i = 0; i < sizeof(cases) / sizeof(cases[0]); ++i) {
        memset(out, 0xaa, sizeof(out));
        if (smpl_vap1_encode(out, cases[i].sample) != 10 ||
            memcmp(out, query, sizeof(query)) || memcmp(out + 5, cases[i].tail, 5)) {
            fprintf(stderr, "FAIL %s\n", cases[i].name);
            return 1;
        }
        printf("%-10s", cases[i].name);
        for (size_t j = 0; j < sizeof(out); ++j) printf(" %02X", (unsigned int)out[j]);
        putchar('\n');
    }
    puts("PASS");
    return 0;
}
