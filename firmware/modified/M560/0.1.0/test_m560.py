#!/usr/bin/env python3
"""Exercise the actual VAP switch case with the firmware's standard read-only getters stubbed."""
from pathlib import Path
import subprocess, sys, tempfile
tree = Path(sys.argv[1])
commands = (tree / 'comm/commands.c').read_text()
start = commands.index('case COMM_CUSTOM_HW_DATA:')
end = commands.index('case COMM_NRF_START_PAIRING:', start)
handler = commands[start:end]
for expected in ('app_adc_get_voltage2()', 'app_pas_get_pedal_rpm()', 'app_pas_is_running()'):
    assert expected in handler
unit = r'''
#include <assert.h>
#include <stdint.h>
#include <stdbool.h>
#include <string.h>
#include <math.h>
#define M600_Rev5
#define V_REG 3.3
enum { COMM_CUSTOM_HW_DATA = 119, APP_ADC_PAS = 10 };
static struct config { int app_to_use; } cfg = { APP_ADC_PAS };
static float volts_input, rpm_input;
static bool running = true;
static int replies, other;
static uint8_t bytes[10];
static struct config *app_get_configuration(void) { return &cfg; }
static bool app_pas_is_running(void) { return running; }
static float app_adc_get_voltage2(void) { return volts_input; }
static float app_pas_get_pedal_rpm(void) { return rpm_input; }
static void buffer_append_uint16(uint8_t *b, uint16_t n, int32_t *p) {
    b[(*p)++] = (uint8_t)(n >> 8); b[(*p)++] = (uint8_t)n;
}
static void buffer_append_int16(uint8_t *b, int16_t n, int32_t *p) {
    buffer_append_uint16(b, (uint16_t)n, p);
}
static void reply_func(uint8_t *data, unsigned len) {
    ++replies; assert(len == sizeof(bytes)); memcpy(bytes, data, len);
}
static void generic(uint8_t *data, unsigned len) { (void)data; (void)len; ++other; }
static void (*hwdata_func)(uint8_t *, unsigned) = generic;
static void handle(uint8_t *data, unsigned len) {
    replies = other = 0;
    switch (COMM_CUSTOM_HW_DATA) {
''' + handler + r'''
    }
}
static void check(float volts, float rpm, bool valid, unsigned mv, int scaled) {
    volts_input = volts; rpm_input = rpm;
    uint8_t req[] = {'V','A','P',1};
    handle(req, 4);
    assert(replies == 1 && other == 0);
    uint8_t expected[] = {119,86,65,80,1,(uint8_t)(128 + valid),
        (uint8_t)(mv >> 8),(uint8_t)mv,(uint8_t)((uint16_t)scaled >> 8),(uint8_t)scaled};
    assert(memcmp(bytes, expected, 10) == 0);
}
int main(void) {
    check(0.800f, 60.25f, true, 800, 6025);
    check(1.562f, 0.0f, true, 1562, 0);
    check(1.123f, -23.75f, true, 1123, -2375);
    check(3.3f, 250.0f, true, 3300, 25000);
    check(1.0f, -250.0f, true, 1000, -25000);
    check(0.0f, 0.0f, true, 0, 0);
    check(-0.1f, 50.0f, false, 0, 0);
    check(3.4f, 50.0f, false, 0, 0);
    check(0.8f, 251.0f, false, 0, 0);
    check(0.8f, -251.0f, false, 0, 0);
    check(NAN, 1.0f, false, 0, 0);
    check(0.8f, INFINITY, false, 0, 0);
    running = false; check(1.2f, 40, false, 0, 0);
    running = true; cfg.app_to_use = 0; check(1.2f, 40, false, 0, 0);
    uint8_t packet[] = {86,65,80,1,1,100,0,0};
    for (unsigned len = 0; len <= 8; ++len) {
        if (len == 4) continue;
        handle(packet, len);
        assert(other == 1 && replies == 0);
    }
    packet[3] = 2; handle(packet, 4); assert(other == 1 && replies == 0);
    packet[0] = 0; packet[3] = 1; handle(packet, 4); assert(other == 1 && replies == 0);
    return 0;
}
'''
with tempfile.TemporaryDirectory() as work:
    c = Path(work) / 'test.c'
    exe = c.with_suffix('')
    c.write_text(unit)
    subprocess.run(['cc','-std=c11','-O2','-Wall','-Wextra','-Werror',str(c),'-o',str(exe)],check=True)
    subprocess.run([str(exe)],check=True)
print('PASS | 24 M560 response and forwarding cases')
