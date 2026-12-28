// Kern des Netzwechsels: prueft abwechselnd MeshCore und Meshtastic (CAD) und
// bleibt bei erkanntem Signal dort, bis das Paket da ist. Ohne Arduino-Bezug, damit
// die Logik auf dem PC testbar ist (siehe test/test_scan.cpp).
#pragma once
#include <stdint.h>

struct Net {
  float freq, bw;       // MHz, kHz
  uint8_t sf, cr, sync;
  uint16_t pre;         // Praeambel in Symbolen
  uint8_t peak;         // CAD-Schwelle: hoeher = weniger Fehlalarme, aber tauber
  float symMs() const { return (float)(1UL << sf) / bw; }
};

struct Stat {
  uint32_t cad = 0;     // Pruefungen
  uint32_t det = 0;     // "da ist etwas"
  uint32_t fals = 0;    // danach kam kein Paketkopf
  uint32_t ok = 0;      // Pakete mit gueltiger Pruefsumme
  uint32_t crc = 0;     // beschaedigte Pakete
};

enum { F_PRE = 1, F_HDR = 2, F_DONE = 4, F_ERR = 8 };

// Hal: tune(Net), cad(Net)->1 erkannt/0 frei/-1 Fehler, flags(), read(i)->bool, stop(), ms(), nap()
template <class Hal> class Scanner {
 public:
  Hal &h; Net net[2]; Stat st[2];
  uint8_t mode = 3;     // Bit 0 MeshCore, Bit 1 Meshtastic
  uint32_t errors = 0;
  explicit Scanner(Hal &hal) : h(hal) {}
  void retune() { cur_ = -1; }

  // Ist gerade Ruhe? Prueft beide Netze, am Ende steht der Chip auf Netz i. Ein erkanntes Paket wird empfangen.
  bool clear(int i) {
    for (int k = 0; k < 2; k++) {
      int j = k ? i : i ^ 1;
      if (!h.tune(net[j])) { errors++; cur_ = -1; return false; }
      cur_ = j;
      int r = h.cad(net[j]);
      if (r < 0) { errors++; cur_ = -1; h.stop(); return false; }
      if (r) { st[j].cad++; st[j].det++; receive(j); return false; }
    }
    return true;
  }

  void step() {
    next_ ^= 1;
    if (!(mode & (1 << next_))) next_ ^= 1;
    int i = next_;
    if (cur_ != i) {
      if (!h.tune(net[i])) { errors++; cur_ = -1; h.nap(); return; }
      cur_ = i;
    }
    st[i].cad++;
    int r = h.cad(net[i]);
    if (r < 0) { errors++; cur_ = -1; h.stop(); h.nap(); return; }
    if (r == 0) return;
    st[i].det++;
    receive(i);
  }

 private:
  int cur_ = -1, next_ = 1;
  void receive(int i) {
    const float ts = net[i].symMs();
    const uint32_t t0 = h.ms();
    const uint32_t preMax = (uint32_t)(12 * ts) + 3;                         // Fehlalarm schnell verwerfen
    const uint32_t hdrMax = (uint32_t)((net[i].pre + 4.25f + 8 + 4) * ts) + 5;
    const uint32_t pktMax = 3000;
    bool pre = false, hdr = false;
    for (;;) {
      uint8_t f = h.flags();
      if (f & (F_DONE | F_ERR)) {
        if (f & F_DONE) { if (h.read(i)) st[i].ok++; else st[i].crc++; }
        else st[i].fals++;
        break;
      }
      if (f & (F_PRE | F_HDR)) pre = true;
      if (f & F_HDR) hdr = true;
      uint32_t dt = h.ms() - t0;
      if ((!pre && dt > preMax) || (!hdr && dt > hdrMax) || dt > pktMax) { st[i].fals++; break; }
      h.nap();
    }
    h.stop();
  }
};
