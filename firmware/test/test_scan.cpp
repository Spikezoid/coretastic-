// Prueft den echten Code aus scan.h gegen einen simulierten Funkchip mit Zeitablauf.
#include "../src/scan.h"
#include "../src/frame.h"
#include "../src/duty.h"
#include <cstdio>
#include <cstdlib>
#include <cmath>
#include <vector>
#include <random>
#include <algorithm>
struct Air { double t0, preEnd, hdrEnd, end; int net; };
struct Sim {
  std::vector<Air> air; double t = 0; int tuned = -1; size_t lo = 0;
  const Air *lock = nullptr; double rxStart = 0; bool rx = false;
  std::mt19937 g{7}; double miss = 0, fa = 0; long got = 0;
  double u() { return std::uniform_real_distribution<>(0, 1)(g); }
  bool tune(const Net &n) { tuned = n.sf == 8 ? 0 : 1; t += 1.0; return true; }
  const Air *on(double x) { while (lo < air.size() && air[lo].end < t - 5000) lo++;
    for (size_t i = lo; i < air.size() && air[i].t0 <= x; i++) if (air[i].net == tuned && air[i].preEnd > x) return &air[i]; return nullptr; }
  int cad(const Net &n) {
    double s = n.symMs(); const Air *a = on(t); double st = t; t += 2.5 * s + .7; rx = false; lock = nullptr;
    bool d = (a && a->preEnd - st > 2 * s && u() >= miss) || u() < fa;
    if (d) { rx = true; rxStart = t; if (const Air *b = on(t)) if (b->preEnd - t >= 6 * s) lock = b; }
    return d;
  }
  uint8_t flags() { t += .1; if (!rx || !lock) return 0; uint8_t f = 0; double s = tuned ? 8.192 : 4.096;
    if (t > rxStart + 5 * s) f |= F_PRE; if (t > lock->hdrEnd) f |= F_HDR; if (t > lock->end) f |= F_DONE; return f; }
  bool read(int) { got++; return true; }
  void stop() { rx = false; t += .1; }
  uint32_t ms() { return (uint32_t)t; }
  void nap() { t += 1; }
};
static double run(double rate, double miss, double fa, int mode, double out[2]) {
  Net n[2] = {{869.618f, 62.5f, 8, 8, 0x12, 32, 22}, {869.525f, 250, 11, 5, 0x2b, 16, 25}};
  Sim s; s.miss = miss; s.fa = fa; std::mt19937 g(3); double H = 40 * 3600e3; long tot[2] = {0, 0};
  for (int k = 0; k < 2; k++) { double t = 0, last = 0; std::exponential_distribution<> e(rate / 60e3);
    while ((t += e(g)) < H) { if (t < last) continue; double ts = n[k].symMs(); int pl = 25 + g() % 86, sf = n[k].sf;
      double sy = 8 + ceil((8. * pl - 4 * sf + 44) / (4 * sf)) * n[k].cr; Air a{t, t + n[k].pre * ts, t + (n[k].pre + 12.25) * ts, t + (n[k].pre + 4.25 + sy) * ts, k};
      last = a.end; s.air.push_back(a); tot[k]++; } }
  std::sort(s.air.begin(), s.air.end(), [](const Air &a, const Air &b) { return a.t0 < b.t0; });
  Scanner<Sim> sc(s); sc.net[0] = n[0]; sc.net[1] = n[1]; sc.mode = mode;
  long steps = 0; while (s.t < H) { sc.step(); steps++; }
  for (int k = 0; k < 2; k++) out[k] = 100. * sc.st[k].ok / tot[k];
  return H / steps;
}
int main() {
  double o[2]; int bad = 0;
  double c[][3] = {{1, 0, 0}, {3, 0, .01}, {3, .1, .03}, {10, 0, .01}};
  for (auto &x : c) { double st = run(x[0], x[1], x[2], 3, o); printf("%2.0f Pakete/min je Netz, verpasst %.0f%%, Fehlalarm %.0f%% -> MeshCore %.1f%%, Meshtastic %.1f%%, Schritt %.1f ms\n", x[0], x[1] * 100, x[2] * 100, o[0], o[1], st); }
  run(3, 0, 0, 3, o); if (o[0] < 90 || o[1] < 90) bad++;
  run(3, 0, 0, 1, o); if (o[0] < 99 || o[1] != 0) bad++;   // nur MeshCore
  run(3, 0, 0, 2, o); if (o[1] < 99 || o[0] != 0) bad++;   // nur Meshtastic
  for (size_t mtu : {23, 185, 517}) for (size_t n : {1, 18, 19, 200, 267}) { std::vector<uint8_t> d(n), r; for (auto &b : d) b = rand(); size_t cnt = 0, tot = 0;
    bool k = sendFramed(5, d.data(), n, mtu, [&](uint8_t *b, size_t l) { if (l > mtu - 3) bad++; if ((b[1] >> 4) != cnt++) bad++; tot = b[1] & 15; r.insert(r.end(), b + 2, b + l); }); if (k ? (r != d || cnt != tot) : (n + 17) / 18 <= 15) bad++; }
  { Duty d; uint32_t t = 5000; if (!d.allows(t, 360000)) bad++; for (int i = 0; i < 100; i++) d.add(t += 1000, 3600); if (d.allows(t, 1) || d.used(t) != 360000) bad++;
    if (d.allows(t + 58 * 60000, 1)) bad++; if (!d.allows(t + 63 * 60000, 360000)) bad++; Duty e; e.add(0xFFFFFF00u, 5); if (e.used(100) != 5) bad++; }
  { Net n[2] = {{869.618f, 62.5f, 8, 8, 0x12, 32, 22}, {869.525f, 250, 11, 5, 0x2b, 16, 25}}; Sim s; s.air.push_back({0, 131, 180, 600, 0}); Scanner<Sim> sc(s); sc.net[0] = n[0]; sc.net[1] = n[1];
    if (sc.clear(1) || sc.st[0].ok != 1) bad++; if (!sc.clear(1) || s.tuned != 1) bad++; if (!sc.clear(0) || s.tuned != 0) bad++; }
  puts(bad ? "FEHLER" : "Alle Pruefungen bestanden"); return bad;
}
