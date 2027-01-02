// Liest oeffentliche Nachrichten fuer das Display, auch ohne Handy. Nur die allgemein bekannten Standardschluessel
// beider Netze. Ohne Arduino-Bezug, getestet in test/test_text.cpp.
#pragma once
#include <stdint.h>
#include <stddef.h>
#include <string.h>

namespace ctcrypt {
inline const uint8_t *sbox() {
  static uint8_t s[256]; static bool done = false;
  if (!done) {
    uint8_t p = 1, q = 1;
    do {
      p = p ^ (uint8_t)(p << 1) ^ (p & 0x80 ? 0x1B : 0);
      q ^= q << 1; q ^= q << 2; q ^= q << 4; if (q & 0x80) q ^= 0x09;
      auto r = [&](int n) { return (uint8_t)(q << n | q >> (8 - n)); };
      s[p] = q ^ r(1) ^ r(2) ^ r(3) ^ r(4) ^ 0x63;
    } while (p != 1);
    s[0] = 0x63; done = true;
  }
  return s;
}
inline uint8_t mul(uint8_t a, uint8_t b) { uint8_t r = 0; while (b) { if (b & 1) r ^= a; a = (uint8_t)(a << 1) ^ (a & 0x80 ? 0x1B : 0); b >>= 1; } return r; }

class Aes128 {
 public:
  explicit Aes128(const uint8_t *key) {
    const uint8_t *s = sbox(); uint8_t rc = 1; memcpy(k_, key, 16);
    for (int i = 16; i < 176; i += 4) {
      uint8_t t[4]; memcpy(t, k_ + i - 4, 4);
      if (i % 16 == 0) { uint8_t x = t[0]; t[0] = s[t[1]] ^ rc; t[1] = s[t[2]]; t[2] = s[t[3]]; t[3] = s[x]; rc = mul(rc, 2); }
      for (int j = 0; j < 4; j++) k_[i + j] = k_[i - 16 + j] ^ t[j];
    }
  }
  void encrypt(uint8_t *b) const {
    const uint8_t *s = sbox(); add(b, 0);
    for (int r = 1; r <= 10; r++) {
      uint8_t t[16]; for (int i = 0; i < 16; i++) t[i] = s[b[(i + 4 * (i % 4)) % 16]];
      if (r < 10) mix(t, 2, 3, 1, 1);
      memcpy(b, t, 16); add(b, r);
    }
  }
  void decrypt(uint8_t *b) const {
    const uint8_t *s = sbox(); static uint8_t inv[256]; static bool done = false;
    if (!done) { for (int i = 0; i < 256; i++) inv[s[i]] = i; done = true; }
    for (int r = 10; r >= 1; r--) {
      add(b, r); if (r < 10) mix(b, 14, 11, 13, 9);
      uint8_t t[16]; for (int i = 0; i < 16; i++) t[(i + 4 * (i % 4)) % 16] = inv[b[i]];
      memcpy(b, t, 16);
    }
    add(b, 0);
  }
 private:
  uint8_t k_[176];
  void add(uint8_t *b, int r) const { for (int i = 0; i < 16; i++) b[i] ^= k_[16 * r + i]; }
  static void mix(uint8_t *b, uint8_t c0, uint8_t c1, uint8_t c2, uint8_t c3) {
    for (int c = 0; c < 16; c += 4) { uint8_t a[4]; memcpy(a, b + c, 4);
      for (int i = 0; i < 4; i++) b[c + i] = mul(a[i], c0) ^ mul(a[(i + 1) % 4], c1) ^ mul(a[(i + 2) % 4], c2) ^ mul(a[(i + 3) % 4], c3); }
  }
};

class Sha256 {
 public:
  void add(const uint8_t *d, size_t n) { while (n--) { b_[len_++ % 64] = *d++; if (len_ % 64 == 0) block(); } }
  void end(uint8_t *out) {
    uint64_t bits = (uint64_t)len_ * 8; uint8_t x = 0x80; add(&x, 1); x = 0;
    while (len_ % 64 != 56) add(&x, 1);
    for (int i = 7; i >= 0; i--) { x = (uint8_t)(bits >> 8 * i); add(&x, 1); }
    for (int i = 0; i < 32; i++) out[i] = (uint8_t)(h_[i / 4] >> (24 - 8 * (i % 4)));
  }
 private:
  uint32_t h_[8] = {0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a, 0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19}, len_ = 0; uint8_t b_[64];
  static uint32_t r(uint32_t x, int n) { return x >> n | x << (32 - n); }
  void block() {
    static const uint32_t K[64] = {
      0x428a2f98,0x71374491,0xb5c0fbcf,0xe9b5dba5,0x3956c25b,0x59f111f1,0x923f82a4,0xab1c5ed5,0xd807aa98,0x12835b01,0x243185be,0x550c7dc3,0x72be5d74,0x80deb1fe,0x9bdc06a7,0xc19bf174,
      0xe49b69c1,0xefbe4786,0x0fc19dc6,0x240ca1cc,0x2de92c6f,0x4a7484aa,0x5cb0a9dc,0x76f988da,0x983e5152,0xa831c66d,0xb00327c8,0xbf597fc7,0xc6e00bf3,0xd5a79147,0x06ca6351,0x14292967,
      0x27b70a85,0x2e1b2138,0x4d2c6dfc,0x53380d13,0x650a7354,0x766a0abb,0x81c2c92e,0x92722c85,0xa2bfe8a1,0xa81a664b,0xc24b8b70,0xc76c51a3,0xd192e819,0xd6990624,0xf40e3585,0x106aa070,
      0x19a4c116,0x1e376c08,0x2748774c,0x34b0bcb5,0x391c0cb3,0x4ed8aa4a,0x5b9cca4f,0x682e6ff3,0x748f82ee,0x78a5636f,0x84c87814,0x8cc70208,0x90befffa,0xa4506ceb,0xbef9a3f7,0xc67178f2};
    uint32_t w[64], v[8]; memcpy(v, h_, 32);
    for (int i = 0; i < 64; i++) {
      w[i] = i < 16 ? (uint32_t)b_[4 * i] << 24 | (uint32_t)b_[4 * i + 1] << 16 | (uint32_t)b_[4 * i + 2] << 8 | b_[4 * i + 3]
                    : w[i - 16] + w[i - 7] + (r(w[i - 15], 7) ^ r(w[i - 15], 18) ^ w[i - 15] >> 3) + (r(w[i - 2], 17) ^ r(w[i - 2], 19) ^ w[i - 2] >> 10);
      uint32_t a = v[7] + (r(v[4], 6) ^ r(v[4], 11) ^ r(v[4], 25)) + ((v[4] & v[5]) ^ (~v[4] & v[6])) + K[i] + w[i];
      uint32_t b = (r(v[0], 2) ^ r(v[0], 13) ^ r(v[0], 22)) + ((v[0] & v[1]) ^ (v[0] & v[2]) ^ (v[1] & v[2]));
      for (int j = 7; j; j--) v[j] = v[j - 1];
      v[4] += a; v[0] = a + b;
    }
    for (int i = 0; i < 8; i++) h_[i] += v[i];
  }
};
}  // namespace ctcrypt

static const uint8_t MC_KEY[16] = {0x8b,0x33,0x87,0xe9,0xc5,0xcd,0xea,0x6a,0xc9,0xe5,0xed,0xba,0xa1,0x15,0xcd,0x72};
static const uint8_t MT_KEY[16] = {0xd4,0xf1,0xbb,0x3a,0x20,0x29,0x07,0x59,0xf0,0xbc,0xff,0xab,0xcf,0x4e,0x69,0x01};

/** Wandelt UTF-8 in die Zeichen des Displays (Latin-1). Unbekanntes wird '?'. false = kein gueltiges UTF-8. */
inline bool latin1(const uint8_t *s, size_t n, char *o, size_t cap) {
  size_t k = 0; bool ok = true;
  for (size_t i = 0; i < n;) {
    uint32_t c = s[i++]; int more = c < 0x80 ? 0 : (c & 0xE0) == 0xC0 ? 1 : (c & 0xF0) == 0xE0 ? 2 : (c & 0xF8) == 0xF0 ? 3 : -1;
    if (more < 0) { ok = false; c = '?'; } else if (more) {
      c &= 0x3F >> more; int m = more;
      while (m && i < n && (s[i] & 0xC0) == 0x80) { c = c << 6 | (s[i++] & 0x3F); m--; }
      if (m || c < (more == 1 ? 0x80u : more == 2 ? 0x800u : 0x10000u) || c > 0x10FFFF || (c >= 0xD800 && c < 0xE000)) { ok = false; c = '?'; }
    }
    if (c == 0x200D || (c >= 0xFE00 && c <= 0xFE0F)) continue;                       // unsichtbare Teile von Emojis
    if (c == 0x20AC) { if (k + 3 < cap) { memcpy(o + k, "EUR", 3); k += 3; } continue; }
    if (c == 0x2013 || c == 0x2014) c = '-'; else if (c >= 0x201C && c <= 0x201F) c = '"'; else if (c >= 0x2018 && c <= 0x201B) c = '\''; else if (c == 0x2026) c = '.';
    if (c < 32 || (c >= 0x7F && c <= 0xA0)) c = ' ';
    if (k + 1 < cap) o[k++] = c > 0xFF ? '?' : (char)c;
  }
  o[k] = 0; return ok;
}

/** Bricht einen Text auf Zeilen um, moeglichst an Leerzeichen. Liefert die Zahl der Zeilen. */
template <int W> int wrapText(const char *s, char (*out)[W + 1], int max) {
  int n = 0;
  while (*s && n < max) {
    while (*s == ' ') s++;
    int l = (int)strlen(s); if (!l) break;
    int k = l <= W ? l : W;
    if (l > W && s[W] != ' ') { int b = W; while (b > 0 && s[b - 1] != ' ') b--; if (b > W / 3) k = b; }
    memcpy(out[n], s, k); out[n][k] = 0; while (k && out[n][k - 1] == ' ') out[n][--k] = 0;
    n++; s += l <= W ? l : k;
  }
  return n;
}

struct Shown { uint8_t net; char from[21]; char text[201]; };

/** Erkennt neue oeffentliche Nachrichten und merkt sich Namen aus Meshtastic-Vorstellungen. */
class Reader {
 public:
  /** Gleich fuer alle Wiederholungen derselben Nachricht, egal ueber welchen Weg sie kam. */
  static uint32_t key(int net, const uint8_t *p, size_t n) {
    uint32_t h = 2166136261UL ^ (uint32_t)net;
    auto eat = [&](const uint8_t *d, size_t k) { while (k--) h = (h ^ *d++) * 16777619UL; };
    if (net) { if (n >= 12) eat(p + 4, 8); }
    else { const uint8_t *d; size_t k; uint8_t t; if (mcBody(p, n, t, d, k)) { eat(&t, 1); eat(d, k); } }
    return h ? h : 1;
  }
  /** Eigene Nachricht, die gleich gesendet wird: soll nicht als Echo auf dem Display landen. */
  void own(uint32_t k) { mark(k); }
  bool read(int net, const uint8_t *p, size_t n, Shown &o) {
    o.net = net;
    if (!(net ? meshtastic(p, n, o) : meshcore(p, n, o)) || !o.text[0]) return false;
    return mark(key(net, p, n));
  }

 private:
  struct Name { uint32_t id; char s[21]; } names_[16] = {}; uint8_t nn_ = 0;
  uint32_t seen_[32] = {0}; uint8_t sn_ = 0;
  uint8_t b_[256];
  bool mark(uint32_t k) { for (uint32_t s : seen_) if (s == k) return false; seen_[sn_++ % 32] = k; return true; }
  static uint32_t le(const uint8_t *p) { return p[0] | (uint32_t)p[1] << 8 | (uint32_t)p[2] << 16 | (uint32_t)p[3] << 24; }

  static bool mcBody(const uint8_t *p, size_t n, uint8_t &type, const uint8_t *&d, size_t &k) {
    if (n < 2) return false;
    int route = p[0] & 3; type = (p[0] >> 2) & 15;
    size_t i = route == 0 || route == 3 ? 5 : 1; if (i >= n) return false;
    i += 1 + (p[i] & 63) * (size_t)((p[i] >> 6) + 1); if (i > n) return false;
    d = p + i; k = n - i; return true;
  }
  bool meshcore(const uint8_t *p, size_t n, Shown &o) {
    const uint8_t *d; size_t k; uint8_t type;
    if (!mcBody(p, n, type, d, k) || type != 5 || k < 19 || (k - 3) % 16 || k - 3 > sizeof(b_) - 1) return false;
    uint8_t h[32], pad[64]; ctcrypt::Sha256 id; id.add(MC_KEY, 16); id.end(h);
    if (d[0] != h[0]) return false;
    for (int i = 0; i < 64; i++) pad[i] = (i < 16 ? MC_KEY[i] : 0) ^ 0x36;
    ctcrypt::Sha256 a; a.add(pad, 64); a.add(d + 3, k - 3); a.end(h);
    for (uint8_t &x : pad) x ^= 0x36 ^ 0x5C;
    ctcrypt::Sha256 b; b.add(pad, 64); b.add(h, 32); b.end(h);
    if (h[0] != d[1] || h[1] != d[2]) return false;
    k -= 3; memcpy(b_, d + 3, k); b_[k] = 0;
    ctcrypt::Aes128 aes(MC_KEY); for (size_t i = 0; i < k; i += 16) aes.decrypt(b_ + i);
    if (b_[4] >> 2) return false;                                                   // kein einfacher Text
    const char *s = (const char *)b_ + 5, *q = strstr(s, ": ");
    if (q && q > s) { latin1((const uint8_t *)s, q - s, o.from, sizeof o.from); s = q + 2; } else strcpy(o.from, "?");
    latin1((const uint8_t *)s, strlen(s), o.text, sizeof o.text); return true;
  }

  struct Field { uint32_t port; const uint8_t *d; size_t n; };
  static bool varint(const uint8_t *&p, const uint8_t *e, uint64_t &v) {
    v = 0; for (int s = 0; s < 64 && p < e; s += 7) { uint8_t x = *p++; v |= (uint64_t)(x & 127) << s; if (!(x & 128)) return true; } return false;
  }
  static bool fields(const uint8_t *p, size_t n, Field &f) {
    const uint8_t *e = p + n; uint64_t t, v; f = {0, nullptr, 0};
    while (p < e) {
      if (!varint(p, e, t) || t >> 3 == 0 || t >> 3 > 2000) return false;
      size_t skip = 0;
      switch (t & 7) {
        case 0: if (!varint(p, e, v)) return false; if (t >> 3 == 1) f.port = (uint32_t)v; break;
        case 1: skip = 8; break;
        case 5: skip = 4; break;
        case 2: if (!varint(p, e, v) || v > (uint64_t)(e - p)) return false; skip = (size_t)v; if (t >> 3 == 2) { f.d = p; f.n = skip; } break;
        default: return false;
      }
      if (skip > (size_t)(e - p)) return false;
      p += skip;
    }
    return true;
  }
  bool meshtastic(const uint8_t *p, size_t n, Shown &o) {
    if (n <= 16 || n - 16 > sizeof b_ || le(p) != 0xFFFFFFFFUL) return false;        // nur an alle
    uint32_t from = le(p + 4); size_t k = n - 16; memcpy(b_, p + 16, k);
    ctcrypt::Aes128 aes(MT_KEY);
    for (size_t i = 0; i < k; i += 16) {
      uint8_t c[16] = {0}; memcpy(c, p + 8, 4); memcpy(c + 8, p + 4, 4); c[15] = (uint8_t)(i / 16);
      aes.encrypt(c); for (size_t j = 0; j < 16 && i + j < k; j++) b_[i + j] ^= c[j];
    }
    Field f; if (!fields(b_, k, f) || !f.d) return false;
    if (f.port == 4) {
      Field u; char s[21]; if (!fields(f.d, f.n, u) || !u.d || !latin1(u.d, u.n, s, sizeof s) || !s[0]) return false;
      Name *w = nullptr; for (Name &x : names_) if (x.id == from) w = &x;
      if (!w) w = &names_[nn_++ % 16];
      w->id = from; strcpy(w->s, s); return false;
    }
    if (f.port != 1 || !latin1(f.d, f.n, o.text, sizeof o.text)) return false;
    o.from[0] = 0; for (const Name &x : names_) if (x.id == from) strcpy(o.from, x.s);
    if (!o.from[0]) { o.from[0] = '!'; for (int i = 0; i < 8; i++) o.from[1 + i] = "0123456789abcdef"[from >> (28 - 4 * i) & 15]; o.from[9] = 0; }
    return true;
  }
};
