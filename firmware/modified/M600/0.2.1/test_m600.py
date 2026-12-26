#!/usr/bin/env python3
"""Exercise the VAP 1 response and CAN sample lifetime, isolated from the VAP 2 control path."""
from pathlib import Path
import subprocess, sys, tempfile
tree = Path(sys.argv[1])
display = (tree / 'hwconf/luna/m600/luna_m600_display.c').read_text()
command = (tree / 'comm/commands.c').read_text()
core = (tree / 'hwconf/luna/m600/hw_luna_m600_core.c').read_text()
header = (tree / 'hwconf/luna/m600/hw_luna_m600.h').read_text()
assert '#define FW_NAME "SMPL M600 0.2.1"' in header
torque = core.split('float hw_get_PAS_torque(void)', 1)[1].split('}', 1)[0]
assert 'luna_canbus_get_PAS_torque()' in torque and 'app_adc_get_voltage2()' not in torque
assert 'LUNA_TORQUE_SENSOR_ID_LENGTH_BYTES = 4' in display
def block(text, start, end):
    return text[text.index(start):text.index(end, text.index(start))]
state = block(display, 'static uint16_t vap_torque;', '#endif')
save = block(display[display.index('case LUNA_TORQUE_SENSOR_ID:'):], 'utils_sys_lock_cnt();', '#endif')
expiry = block(display[display.index('delay_between_torque_sensor_message > 500'):], 'utils_sys_lock_cnt();', '#endif')
read = block(command, r'if (len == 4 && memcmp(data, "VAP\001", 4) == 0)', '#endif')
unit = r'''
#include <assert.h>
#include <stdbool.h>
#include <stdint.h>
#include <string.h>
#include <stdio.h>
typedef uint32_t systime_t;
static systime_t now;
static bool locked;
#define MS2ST(ms) ((ms) * 10u)
#define COMM_CUSTOM_HW_DATA 119
static systime_t chVTGetSystemTimeX(void) { assert(locked); return now; }
static void utils_sys_lock_cnt(void) { assert(!locked); locked=true; }
static void utils_sys_unlock_cnt(void) { assert(locked); locked=false; }
static uint8_t reply[10];
static bool replied;
static void reply_func(unsigned char *packet, int32_t len) {
  assert(!locked && len == 10);
  memcpy(reply, packet, len);
  replied=true;
}
static void buffer_append_uint16(uint8_t *packet, uint16_t value, int32_t *offset) {
  packet[(*offset)++]=value >> 8;
  packet[(*offset)++]=value;
}
''' + state + r'''
static void capture(uint16_t torque_sensor_output, uint8_t *data) {
''' + save + r'''
}
static void expire(void) {
''' + expiry + r'''
}
static void request(const char *data, unsigned len) {
  replied=false;
  switch (COMM_CUSTOM_HW_DATA) {
    case COMM_CUSTOM_HW_DATA:
''' + read + r'''
      break;
  }
}
static void expect(bool fresh, uint16_t torque, uint16_t cadence) {
  const uint8_t expected[]={119,'V','A','P',1,fresh,torque>>8,torque,cadence>>8,cadence};
  request("VAP\001",4);
  assert(replied && memcmp(reply,expected,10) == 0);
}
int main(void) {
  uint8_t data[]={0xfe,0x05,71,0};
  expect(false,0,0);
  now=70;
  capture(1534,data);
  expect(true,1534,7100);
  now+=MS2ST(500);
  expect(true,1534,7100);
  now++;
  expect(false,0,0);
  expire();
  now=71;
  expect(false,0,0);
  now=UINT32_MAX-49;
  capture(1534,data);
  now=40;
  expect(true,1534,7100);
  data[2]=0;
  capture(750,data);
  expire();
  expect(true,750,0);
  request("VAP\002",4);
  assert(!replied);
  request("VAP\001",3);
  assert(!replied);
  puts("PASS CAN telemetry host 9 cases");
}
'''
with tempfile.TemporaryDirectory() as work:
    c = Path(work) / 'can.c'
    exe = c.with_suffix('')
    c.write_text(unit)
    subprocess.run(['cc','-std=c11','-O2','-Wall','-Wextra','-Werror',str(c),'-o',str(exe)],check=True)
    subprocess.run([str(exe)],check=True)
