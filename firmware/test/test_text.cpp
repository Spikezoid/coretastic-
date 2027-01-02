// Prueft text.h und battery.h mit Paketen aus app/test/vectors.py (unabhaengig mit offiziellen Bibliotheken erzeugt).
#include "../src/text.h"
#include "../src/battery.h"
#include <cstdio>
#include <random>
#include <string>
#include <vector>
static const struct { int net; const char *hex; } V[] = {
  {1, "ffffffffd4c3b2a17856341262080000fff0538ba73d0520ed8f9655bb623b7a38d34c55a607b5fc4eac86ba8b"},
  {1, "ffffffffd4c3b2a105000000620800003be194eaff03519c3443ccb2c3e00fff44f21b5ea2f55bdb0d5868db4a9e9f442bb1"},
  {1, "ffffffffd4c3b2a1060000006208000061074a320b8dcc3f92d0b5"},
  {1, "01000000d4c3b2a17856341262000000fff0539d9807c7"},
  {0, "1502112211dfacc1b5b6f87728edb7a41d2dc1172b3e6a85ddcd48216cba9c55c1260ddd43d694"},
  {0, "150311223311dfacc1b5b6f87728edb7a41d2dc1172b3e6a85ddcd48216cba9c55c1260ddd43d694"},
  {0, "140000000002112211311d620fc555ac6551665221c141f74f5cf6b81913512e23e3158ffdce623a8fd896"},
  {0, "1100000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000092c0320a0360f590005265706561746572204bc3b66c6e"},
  {0, "15"},
  {1, "616263"},
  {1, "ffffffff443322114d0000006208000085dbcc44ffeaabf9ea304c6ae9852abc201c55822255f58bde00ae1f19b02e4d018cd794f9e33094d950263446ef52fd63f4e1ae65c2fe336d164cc3da7f0fa6a8cf2497117f3b546f2ddd5d877302ec00726dff10f663ed66e467936e9201abefe87456119197586fbde6466191c5289dedc9aaebb7aa7c1eb1e55e5c55e47dec8e53deac095d7a107666a79516d65de0b15de8a8241f2b668ed5cbc6f4e03979d41a871ab1"},
  {0, "1502112211d82f58ababeeb618287e71af8568a04be0228426a971cad08e57a5186d39165fb9c8360d7953fc8b020b09b4cf6ebecd9d7c360d7953fc8b020b09b4cf6ebecd9d7c360d7953fc8b020b09b4cf6ebecd9d7c360d7953fc8b020b09b4cf6ebecd9d7c360d7953fc8b020b09b4cf6ebecd9d7c360d7953fc8b020b09b4cf6ebecd9d7c360d7953fc8b020b09b4cf6ebecd9d7c2d411b04b2e593e14b3918e09dfb7c51"},
};
static std::vector<uint8_t> raw(const char *h) { std::vector<uint8_t> r; for (; *h; h += 2) { unsigned x; sscanf(h, "%2x", &x); r.push_back(x); } return r; }
static int bad = 0;
static void eq(const std::string &a, const std::string &b) { if (a != b) { bad++; printf("FEHLER: '%s' statt '%s'\n", a.c_str(), b.c_str()); } }
#define CHECK(x) do { if (!(x)) { bad++; printf("FEHLER Zeile %d: %s\n", __LINE__, #x); } } while (0)
int main() {
  Reader r; Shown s; auto get = [&](int i) { auto b = raw(V[i].hex); return r.read(V[i].net, b.data(), b.size(), s); };
  { uint8_t h[32]; ctcrypt::Sha256 x; x.add((const uint8_t *)"abc", 3); x.end(h); CHECK(h[0] == 0xba && h[1] == 0x78 && h[31] == 0xad); }
  CHECK(get(0)); eq(s.from, "!a1b2c3d4"); eq(s.text, "Gr\xfc\xdf" "e aus Kassel ?"); CHECK(!get(0));         // Wiederholung
  CHECK(!get(1)); CHECK(!get(2)); CHECK(!get(3));                                                          // Name, Position, privat
  CHECK(get(4)); eq(s.from, "Anna"); eq(s.text, "Hallo Netz \xe4"); CHECK(!get(5));                        // derselbe Text ueber anderen Weg
  CHECK(get(6)); eq(s.from, "Bob"); eq(s.text, "\xfc" "ber Region"); CHECK(!get(7)); CHECK(!get(8)); CHECK(!get(9));
  CHECK(get(10)); eq(s.from, "!11223344"); std::string w; for (int i = 0; i < 3; i++) w += "Langer Text mit Umlauten \xe4\xf6\xfc\xdf \"so\" - 5 EUR "; eq(s.text, w);
  CHECK(get(11)); eq(s.from, std::string(10, '\xc4')); CHECK(strlen(s.text) == 120);
  { Reader q; auto a = raw(V[1].hex), b = raw(V[0].hex); q.read(1, a.data(), a.size(), s); CHECK(q.read(1, b.data(), b.size(), s)); eq(s.from, "Test Knoten"); }
  { Reader q; auto a = raw(V[4].hex), b = raw(V[5].hex); q.own(Reader::key(0, a.data(), a.size())); CHECK(!q.read(0, b.data(), b.size(), s)); }  // eigenes Echo
  { char l[16][21]; int n = wrapText<20>("Hallo zusammen, das ist ein etwas laengerer Text", l, 16); CHECK(n == 3); eq(l[0], "Hallo zusammen, das"); eq(l[1], "ist ein etwas"); eq(l[2], "laengerer Text");
    n = wrapText<20>("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", l, 2); CHECK(n == 2 && strlen(l[1]) == 20); CHECK(wrapText<20>("   ", l, 16) == 0); eq((wrapText<20>("12345678901234567890 ab", l, 16), l[1]), "ab"); }
  CHECK(battPercent(0) == -1 && battPercent(3000) == 0 && battPercent(4200) == 100 && battPercent(3720) == 50 && battPercent(3760) == 55);
  for (int m = 2500; m < 4400; m++) CHECK(battPercent(m) <= battPercent(m + 1));
  std::mt19937 g(1); int ghost = 0;
  for (int i = 0; i < 400000; i++) { uint8_t b[256]; size_t n = g() % 256; for (size_t k = 0; k < n; k++) b[k] = (uint8_t)g(); if (i % 4 == 1) memset(b, 255, 4); if (i % 4 == 0) { b[0] = 0x15; b[1] = 0; b[2] = 0x11; } if (r.read(i & 1, b, n, s)) ghost++; }
  printf("Geister-Nachrichten aus 400000 Zufallspaketen: %d\n", ghost); CHECK(ghost < 8);
  puts(bad ? "FEHLER" : "Text und Akku: alle Pruefungen bestanden"); return bad != 0;
}
