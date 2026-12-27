// Aufteilung einer Nachricht auf Bluetooth-Haeppchen: [laufende Nr][Teil<<4 | Anzahl][Daten...]
#pragma once
#include <stdint.h>
#include <stddef.h>
#include <string.h>
template <class Send> bool sendFramed(uint8_t seq, const uint8_t *d, size_t n, size_t mtu, Send send) {
  if (mtu < 23) mtu = 23;
  size_t room = mtu - 3 - 2;
  if (room > 498) room = 498;
  size_t parts = (n + room - 1) / room;
  if (parts == 0 || parts > 15) return false;
  uint8_t b[500];
  for (size_t p = 0; p < parts; p++) {
    size_t k = n - p * room; if (k > room) k = room;
    b[0] = seq; b[1] = (uint8_t)(p << 4 | parts);
    memcpy(b + 2, d + p * room, k);
    send(b, k + 2);
  }
  return true;
}
