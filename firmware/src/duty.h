// Sendezeit der letzten 60 Minuten, beide Netze zusammen. EU-Grenze im Bereich 869,40-869,65 MHz: 10 %.
#pragma once
#include <stdint.h>
class Duty {
 public:
  static const uint32_t LIMIT = 360000;  // ms pro Stunde
  uint32_t used(uint32_t now) { roll(now); uint32_t s = 0; for (int i = 0; i < 61; i++) s += b_[i]; return s; }
  bool allows(uint32_t now, uint32_t ms) { return used(now) + ms <= LIMIT; }
  void add(uint32_t now, uint32_t ms) { roll(now); b_[cur_] += ms; }
 private:
  uint32_t b_[61] = {0}, t_ = 0; int cur_ = 0;
  void roll(uint32_t now) {
    uint32_t n = (now - t_) / 60000;
    if (!n) return;
    for (uint32_t i = 0; i < n && i < 61; i++) { cur_ = (cur_ + 1) % 61; b_[cur_] = 0; }
    t_ += n * 60000;
  }
};
