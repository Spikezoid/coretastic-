// Coretastic fuer Heltec V3, V4 und T114
// Hoert MeshCore und Meshtastic im schnellen Wechsel und sendet Pakete, die die App vorbereitet hat.
#include "plat.h"
#include <RadioLib.h>
#include "scan.h"
#include "frame.h"
#include "duty.h"
#include "text.h"
#include "battery.h"

#define VERSION "0.4.0"
// Nummer des Bluetooth-Protokolls. Firmware 0.3 nannte keine (= 0). App und Firmware muessen immer mit der Nummer davor und danach zusammenarbeiten.
// Apps ab 0.4 nennen ihre Nummer nach dem Verbinden mit "app <Nummer>". Unbekannte Befehle bleiben ohne Wirkung.
#define PROTO 1
static const char BANNER[] = "Coretastic " VERSION " " BOARD_NAME;

static const Net DEF_MC = {869.618f, 62.5f, 8, 8, 0x12, 32, 22};
static const Net DEF_MT = {869.525f, 250.0f, 11, 5, 0x2b, 16, 25};

struct Pkt { uint32_t ms; uint16_t id; uint8_t net, len; int8_t rssi, snr4; uint8_t d[255]; };
struct Cmd { char s[64]; };
struct TxReq { uint32_t t0; uint8_t net, rid, len; uint8_t d[240]; };
struct TxRes { uint8_t rid, code; };
enum { TX_OK = 0, TX_BUSY = 1, TX_DUTY = 2, TX_RADIO = 3, TX_FULL = 4, TX_FREQ = 5 };

static SX1262 *radio;
static SemaphoreHandle_t irqSem;
static QueueHandle_t pktQ, radioCmdQ, cmdQ, txQ, resQ;
static uint16_t bootId; static uint32_t nodeId, pin;
static volatile bool radioOk = false;
static volatile int radioErr = 0;
static volatile uint32_t sent = 0, dutyUsed = 0;
static volatile bool offWanted = false, radioAsleep = false;
static volatile uint32_t ownKey[8]; static volatile uint8_t ownNext = 0;   // eigene Nachrichten, damit ihr Echo nicht aufs Display kommt

#if IS_ESP
static void IRAM_ATTR onDio1() {
#else
static void onDio1() {
#endif
  BaseType_t w = pdFALSE;
  xSemaphoreGiveFromISR(irqSem, &w);
  if (w) portYIELD_FROM_ISR(w);
}

struct RadioHal {
  uint16_t nextId = 1;
  bool tune(const Net &n) {
    radio->standby();
    return radio->setFrequency(n.freq) == RADIOLIB_ERR_NONE && radio->setBandwidth(n.bw) == RADIOLIB_ERR_NONE &&
           radio->setSpreadingFactor(n.sf) == RADIOLIB_ERR_NONE && radio->setCodingRate(n.cr) == RADIOLIB_ERR_NONE &&
           radio->setSyncWord(n.sync) == RADIOLIB_ERR_NONE && radio->setPreambleLength(n.pre) == RADIOLIB_ERR_NONE;
  }
  int cad(const Net &n) {
    ChannelScanConfig_t c = {};
    c.cad.symNum = RADIOLIB_SX126X_CAD_ON_2_SYMB;
    c.cad.detPeak = n.peak;
    c.cad.detMin = RADIOLIB_SX126X_CAD_PARAM_DET_MIN;
    c.cad.exitMode = RADIOLIB_SX126X_CAD_GOTO_RX;     // bei Treffer sofort Empfang, spart Praeambel
    c.cad.timeout = 4000000UL;                          // Mikrosekunden
    c.cad.irqFlags = RADIOLIB_IRQ_CAD_DEFAULT_FLAGS | RADIOLIB_IRQ_RX_DEFAULT_FLAGS | (1UL << RADIOLIB_IRQ_PREAMBLE_DETECTED);
    c.cad.irqMask = RADIOLIB_IRQ_CAD_DEFAULT_MASK;
    xSemaphoreTake(irqSem, 0);
    if (radio->startChannelScan(c) != RADIOLIB_ERR_NONE) return -1;
    if (xSemaphoreTake(irqSem, pdMS_TO_TICKS(100)) != pdTRUE) return -1;
    return (radio->getIrqFlags() & RADIOLIB_SX126X_IRQ_CAD_DETECTED) ? 1 : 0;
  }
  uint8_t flags() {
    uint32_t f = radio->getIrqFlags(); uint8_t r = 0;
    if (f & RADIOLIB_SX126X_IRQ_PREAMBLE_DETECTED) r |= F_PRE;
    if (f & RADIOLIB_SX126X_IRQ_HEADER_VALID) r |= F_HDR;
    if (f & RADIOLIB_SX126X_IRQ_RX_DONE) r |= F_DONE;
    if (f & (RADIOLIB_SX126X_IRQ_TIMEOUT | RADIOLIB_SX126X_IRQ_HEADER_ERR)) r |= F_ERR;
    return r;
  }
  bool read(int net) {
    static Pkt p;
    size_t n = radio->getPacketLength();
    if (n == 0 || n > sizeof(p.d)) return false;
    float rssi = radio->getRSSI(), snr = radio->getSNR();
    if (radio->readData(p.d, n) != RADIOLIB_ERR_NONE) return false;
    p.ms = millis(); p.id = nextId++; p.net = net; p.len = n;
    p.rssi = (int8_t)constrain(rssi, -128.0f, 0.0f); p.snr4 = (int8_t)constrain(snr * 4, -127.0f, 127.0f);
    xQueueSend(pktQ, &p, 0);
    return true;
  }
  void stop() { radio->standby(); }
  uint32_t ms() { return millis(); }
  void nap() { vTaskDelay(1); }
};
static RadioHal hal;
static Scanner<RadioHal> scan(hal);
static Duty duty;
static volatile float cycleMs = 0;

static void saveCfg() { platSave("net2", scan.net, sizeof(scan.net)); platSave("mode2", &scan.mode, 1); }

// Laeuft nur in der Funk-Task, damit nie zwei Stellen gleichzeitig am Chip arbeiten
static void radioCommand(const char *s) {
  int khz, bw10, sf, v; char w[8] = {0};
  if (!strcmp(s, "mode both")) scan.mode = 3;
  else if (!strcmp(s, "mode mc")) scan.mode = 1;
  else if (!strcmp(s, "mode mt")) scan.mode = 2;
  else if (!strcmp(s, "reset")) { scan.st[0] = Stat(); scan.st[1] = Stat(); scan.errors = 0; return; }
  else if (!strcmp(s, "defaults")) { scan.net[0] = DEF_MC; scan.net[1] = DEF_MT; scan.mode = 3; }
  else if (sscanf(s, "peak %2s %d", w, &v) == 2 && v >= 15 && v <= 40 && (!strcmp(w, "mc") || !strcmp(w, "mt"))) scan.net[w[1] == 't'].peak = v;
  else if (sscanf(s, "net %2s %d %d %d", w, &khz, &bw10, &sf) == 4 && (!strcmp(w, "mc") || !strcmp(w, "mt")) &&  // kHz, Bandbreite in 0,1 kHz, SF
           khz >= 863000 && khz <= 870000 && (bw10 == 625 || bw10 == 1250 || bw10 == 2500) && sf >= 7 && sf <= 12) {
    Net &n = scan.net[w[1] == 't'];
    n.freq = khz / 1000.0f; n.bw = bw10 / 10.0f; n.sf = sf; n.peak = sf + 14;
    if (w[1] == 'c') n.pre = sf <= 8 ? 32 : 16;
  } else return;
  scan.retune(); saveCfg();
}

// Sendet erst, wenn beide Netze ruhig sind. true = erledigt (gesendet oder endgueltig abgelehnt)
static bool tryTx(TxReq &r, uint8_t &code) {
  const Net &n = scan.net[r.net];
  // 10 % Sendezeit gelten nur in diesem Bereich, ausserhalb wird nicht gesendet
  if (n.freq - n.bw / 2000 < 869.3995f || n.freq + n.bw / 2000 > 869.6505f) { code = TX_FREQ; return true; }
  if (millis() - r.t0 > 15000) { code = TX_BUSY; return true; }
  if (!scan.clear(r.net)) return false;
  uint32_t air = radio->getTimeOnAir(r.len) / 1000 + 1;
  if (!duty.allows(millis(), air)) { code = TX_DUTY; scan.retune(); return true; }
  radio->standby(); platTx(true);
  int16_t e = radio->transmit(r.d, r.len);
  platTx(false); radio->standby();
  duty.add(millis(), air); scan.retune(); xSemaphoreTake(irqSem, 0);
  code = e == RADIOLIB_ERR_NONE ? TX_OK : TX_RADIO;
  if (code == TX_OK) sent++;
  return true;
}

static void radioTask(void *) {
  radio = new SX1262(new Module(PIN_NSS, PIN_DIO1, PIN_RST, PIN_BUSY, platRadioSpi()));
  const Net &n = scan.net[0];
  int16_t e = radio->begin(n.freq, n.bw, n.sf, n.cr, n.sync, TX_POWER, n.pre, 1.8f, false);
  if (e == RADIOLIB_ERR_NONE) e = radio->setCurrentLimit(140);
  if (e == RADIOLIB_ERR_NONE) e = radio->setDio2AsRfSwitch(true);
  if (e == RADIOLIB_ERR_NONE) e = radio->setCRC(1);
  if (e != RADIOLIB_ERR_NONE) { radioErr = e; for (;;) vTaskDelay(1000); }
  radio->setRxBoostedGainMode(true);
  radio->setDio1Action(onDio1);
  radioOk = true;
  static Cmd c; static TxReq r; bool pending = false; uint32_t due = 0, t0 = millis(), n0 = 0;
  for (;;) {
    if (offWanted) { radio->sleep(); radioAsleep = true; for (;;) vTaskDelay(1000); }
    while (xQueueReceive(radioCmdQ, &c, 0) == pdTRUE) radioCommand(c.s);
    scan.step();
    if (!pending && xQueueReceive(txQ, &r, 0) == pdTRUE) { pending = true; due = millis(); }
    if (pending && (int32_t)(millis() - due) >= 0) {
      TxRes q; q.rid = r.rid;
      if (tryTx(r, q.code)) { pending = false; xQueueSend(resQ, &q, 0); }
      else due = millis() + 60 + platRandom() % 400;
    }
    uint32_t t = millis();
    if (t - t0 >= 2000) {
      uint32_t k = scan.st[0].cad + scan.st[1].cad; int nets = scan.mode == 3 ? 2 : 1;
      if (k > n0) cycleMs = (float)(t - t0) * nets / (k - n0);
      t0 = t; n0 = k; dutyUsed = duty.used(t);
    }
  }
}

// ---------- Befehle ----------
static void queueCmd(const char *s, size_t n) {
  Cmd c; if (n > sizeof(c.s) - 1) return;
  memcpy(c.s, s, n); c.s[n] = 0;
  while (n && (c.s[n - 1] == '\n' || c.s[n - 1] == '\r' || c.s[n - 1] == ' ')) c.s[--n] = 0;
  if (n) xQueueSend(cmdQ, &c, 0);
}
// Von der App: 'T', Netz, Auftragsnummer, Paket ... oder ein Textbefehl
static void onBle(const uint8_t *d, size_t n) {
  if (n >= 4 && d[0] == 'T') {
    static TxReq r; TxRes q = {d[2], TX_FULL};
    if (d[1] > 1 || n - 3 > sizeof(r.d)) { q.code = TX_RADIO; xQueueSend(resQ, &q, 0); return; }
    r.t0 = millis(); r.net = d[1]; r.rid = d[2]; r.len = n - 3; memcpy(r.d, d + 3, n - 3);
    ownKey[ownNext & 7] = Reader::key(r.net, r.d, r.len); ownNext = ownNext + 1;
    if (!radioOk || xQueueSend(txQ, &r, 0) != pdTRUE) xQueueSend(resQ, &q, 0);
  } else queueCmd((const char *)d, n);
}
static uint8_t seq = 0;
static void bleSend(const uint8_t *d, size_t n) {
  if (bleReady()) sendFramed(seq++, d, n, bleMtu(), [](uint8_t *b, size_t k) { if (bleReady()) bleNotify(b, k); });
}

// ---------- Verlauf ----------
#define HIST 64
static Pkt hist[HIST]; static uint16_t hCount = 0, hNext = 0;

static void sendPkt(const Pkt &p) {
  static uint8_t b[12 + 255]; uint32_t age = millis() - p.ms;
  b[0] = 'P'; b[1] = p.net; b[2] = (uint8_t)p.rssi; b[3] = (uint8_t)p.snr4;
  memcpy(b + 4, &age, 4); memcpy(b + 8, &bootId, 2); memcpy(b + 10, &p.id, 2);
  memcpy(b + 12, p.d, p.len);
  bleSend(b, 12 + p.len);
}
static int battMv = 0, usb = -1;
static size_t statusJson(char *o, size_t n) {
  // Zahlen als Ganzzahl, weil printf auf dem T114 keine Kommazahlen kann
  size_t k = snprintf(o, n, "S{\"v\":\"" VERSION "\",\"proto\":%d,\"bat\":%d,\"pct\":%d,\"usb\":%d,\"hw\":%d,\"id\":%lu,\"up\":%lu,\"mode\":%u,\"cyc\":%d,\"radio\":%d,\"err\":%lu,\"sent\":%lu,\"air\":%lu,\"n\":[",
                      PROTO, battMv, battPercent(battMv), usb, HW_MODEL, (unsigned long)nodeId, (unsigned long)(millis() / 1000), scan.mode, (int)(cycleMs + .5f), radioOk ? 1 : radioErr,
                      (unsigned long)scan.errors, (unsigned long)sent, (unsigned long)dutyUsed);
  for (int i = 0; i < 2 && k < n; i++) {
    const Stat &s = scan.st[i]; const Net &q = scan.net[i];
    k += snprintf(o + k, n - k, "%s{\"f\":%ld,\"bw\":%d,\"sf\":%u,\"pk\":%u,\"cad\":%lu,\"det\":%lu,\"fa\":%lu,\"ok\":%lu,\"crc\":%lu}",
                  i ? "," : "", (long)(q.freq * 1000 + .5f), (int)(q.bw * 10 + .5f), q.sf, q.peak, (unsigned long)s.cad, (unsigned long)s.det,
                  (unsigned long)s.fals, (unsigned long)s.ok, (unsigned long)s.crc);
  }
  if (k < n) k += snprintf(o + k, n - k, "]}");
  return k < n ? k : n - 1;
}

static char lastLine[22] = "Noch nichts gehoert";
// Neue Nachricht als Pop-up: oben Netz und Absender, darunter der Text, lange Texte seitenweise
static Reader reader;
static struct { char head[21], line[16][21]; int lines; uint32_t t0; bool on; } pop;
static const uint32_t POP_PAGE = 5000, POP_MIN = 15000;
static uint32_t tDraw = 0;
static void popUp(const Pkt &p) {
  static Shown s;
  for (int i = 0; i < 8; i++) if (ownKey[i]) { reader.own(ownKey[i]); ownKey[i] = 0; }
  if (!reader.read(p.net, p.d, p.len, s)) return;
  snprintf(pop.head, sizeof pop.head, "%s %.17s", p.net ? "MT" : "MC", s.from);
  pop.lines = wrapText<20>(s.text, pop.line, 16); pop.t0 = millis(); pop.on = pop.lines > 0; tDraw = 0;
}
static void drawNow(const char *a, const char *b = "", const char *c = "") { const char *l[5] = {"Coretastic", "", a, b, c}; platDisplay(l, 5); }
static bool offHint = false;                            // Taste ist lang genug gedrueckt
static void draw() {
  static char b[5][22]; const char *l[5]; for (int i = 0; i < 5; i++) { b[i][0] = 0; l[i] = b[i]; }
  if (offHint) { drawNow("Zum Ausschalten", "Taste loslassen"); return; }
  if (pop.on) {
    uint32_t pages = (pop.lines + 3) / 4, t = millis() - pop.t0;
    if (t >= POP_MIN && t >= pages * POP_PAGE) pop.on = false;
    else {
      l[0] = pop.head; int first = (int)(t / POP_PAGE % pages) * 4;
      for (int i = 0; i < 4 && first + i < pop.lines; i++) l[i + 1] = pop.line[first + i];
      platDisplay(l, 5); return;
    }
  }
  if (bleReady()) snprintf(b[0], 22, "Coretastic  verbunden"); else snprintf(b[0], 22, "Coretastic PIN%06lu", (unsigned long)pin);
  if (!radioOk) snprintf(b[2], 22, radioErr ? "Funkfehler %d" : "Funk startet...", (int)radioErr);
  else {
    const char *m[4] = {"", "MC", "MT", "MC+MT"}; int q = battPercent(battMv);
    snprintf(b[1], 22, "MeshCore   %6lu", (unsigned long)scan.st[0].ok);
    snprintf(b[2], 22, "Meshtastic %6lu", (unsigned long)scan.st[1].ok);
    snprintf(b[3], 22, "%s", lastLine);
    int k = snprintf(b[4], 22, "%s %dms", m[scan.mode & 3], (int)(cycleMs + .5f));
    char a[12]; if (q < 0) strcpy(a, "kein Akku"); else snprintf(a, sizeof a, "Akku %d%%", q);
    if (k < 20) snprintf(b[4] + k, 22 - k, "%*s", 20 - k, a);
  }
  platDisplay(l, 5);
}

static void battery() {
  int mv = platBattery(usb);                            // glaetten, weil Senden die Spannung kurz druckt
  battMv = mv < 2500 || battMv < 2500 ? mv : (battMv * 3 + mv) / 4;
}
/** Schaltet alles ab. Die Taste weckt das Geraet wieder, es startet dann neu. */
static void powerOff() {
  const uint8_t o = 'O'; bleSend(&o, 1);                // Bescheid an die App, damit sie nicht weitersucht
  Serial.println("Schalte aus");
  drawNow("Ausgeschaltet", "Taste = einschalten"); offWanted = true;
  // Die Funk-Task beendet erst Empfang oder Senden und legt dann den Funkchip schlafen
  for (int i = 0; i < 100 && radioOk && !radioAsleep; i++) delay(100);
  delay(1500);
  while (digitalRead(PIN_BTN) == LOW) delay(20);        // sonst weckt die noch gedrueckte Taste sofort wieder
  delay(50);
  platOff();
}

void setup() {
  Serial.begin(115200);
  pinMode(PIN_BTN, INPUT_PULLUP);
  irqSem = xSemaphoreCreateBinary();
  pktQ = xQueueCreate(8, sizeof(Pkt)); radioCmdQ = xQueueCreate(4, sizeof(Cmd)); cmdQ = xQueueCreate(8, sizeof(Cmd));
  txQ = xQueueCreate(4, sizeof(TxReq)); resQ = xQueueCreate(8, sizeof(TxRes));
  platEarly();
  bootId = (uint16_t)platRandom();
  scan.net[0] = DEF_MC; scan.net[1] = DEF_MT;
  Net saved[2]; if (platLoad("net2", saved, sizeof saved)) { scan.net[0] = saved[0]; scan.net[1] = saved[1]; }
  uint8_t m; if (platLoad("mode2", &m, 1) && m >= 1 && m <= 3) scan.mode = m;
  if (!platLoad("pin", &pin, 4) || pin < 100000 || pin > 999999) { pin = 100000 + platRandom() % 900000; platSave("pin", &pin, 4); }
  // Eigene Meshtastic-Kennung, absichtlich anders als die der frueheren Firmware auf diesem Geraet
  uint64_t mac = platMac(); nodeId = 2166136261UL;
  for (int i = 0; i < 6; i++) nodeId = (nodeId ^ (uint8_t)(mac >> 8 * i)) * 16777619UL;
  for (const char *q = "coretastic"; *q; q++) nodeId = (nodeId ^ (uint8_t)*q) * 16777619UL;
  if (nodeId < 16 || nodeId == 0xFFFFFFFFUL) nodeId = 0x43545354UL;

  char name[20]; snprintf(name, sizeof name, "Coretastic-%04X", (unsigned)(nodeId & 0xFFFF));
  bleBegin(name, pin, onBle);
  Serial.printf("%s, Bluetooth: %s, PIN: %06lu\n", BANNER, name, (unsigned long)pin);
  platStartRadioTask(radioTask);
}

void loop() {
  static uint32_t tStat = 0, tBtn = 0, tBat = 0; static bool btn = false, started = false, wantHist = false, off = false;
  static Pkt p; static Cmd c; TxRes q;
  while (xQueueReceive(pktQ, &p, 0) == pdTRUE) {
    hist[hNext] = p; hNext = (hNext + 1) % HIST; if (hCount < HIST) hCount++;
    snprintf(lastLine, sizeof lastLine, "%s %d dBm %uB", p.net ? "MT" : "MC", p.rssi, p.len);
    Serial.printf("%s;%u;%d;%d;", p.net ? "MT" : "MC", p.id, p.rssi, p.snr4 / 4);
    for (int i = 0; i < p.len; i++) Serial.printf("%02x", p.d[i]);
    Serial.println();
    sendPkt(p); popUp(p);
  }
  while (xQueueReceive(resQ, &q, 0) == pdTRUE) { uint8_t b[3] = {'R', q.rid, q.code}; bleSend(b, 3); }
  while (xQueueReceive(cmdQ, &c, 0) == pdTRUE) {
    if (!strcmp(c.s, "hist")) wantHist = true;
    else if (!strcmp(c.s, "status")) tStat = 0;
    else if (!strcmp(c.s, "off")) off = true;
    else xQueueSend(radioCmdQ, &c, 0);
  }
  static char l[64]; static size_t ln = 0;
  while (Serial.available()) {
    char ch = Serial.read();
    if (ch == '\n' || ch == '\r') { if (ln) queueCmd(l, ln); ln = 0; }
    else if (ln < sizeof(l) - 1) l[ln++] = ch;
  }
  if (wantHist) {
    wantHist = false;
    uint16_t cnt = hCount, st = (hNext + HIST - hCount) % HIST;
    for (uint16_t i = 0; i < cnt && bleReady(); i++) sendPkt(hist[(st + i) % HIST]);
  }
  blePoll();
  // Taste kurz = Pop-up schliessen oder Betriebsart wechseln, lang = ausschalten
  bool d = digitalRead(PIN_BTN) == LOW;
  if (!d) started = true;                               // der Druck zum Einschalten zaehlt nicht
  if (!started) d = false;
  if (d && !btn) tBtn = millis();
  if (d && !offHint && millis() - tBtn > 2000) { offHint = true; tDraw = 0; }
  if (!d && btn) {
    uint32_t t = millis() - tBtn;
    if (offHint) { offHint = false; off = true; }
    else if (t > 30 && pop.on) { pop.on = false; tDraw = 0; }
    else if (t > 30) { const char *m = scan.mode == 3 ? "mode mc" : scan.mode == 1 ? "mode mt" : "mode both"; queueCmd(m, strlen(m)); }
  }
  btn = d;
  if (off) powerOff();
  if (!tBat || millis() - tBat > 10000) { tBat = millis() | 1; battery(); }
  if (millis() - tStat > 2000 || tStat == 0) {
    tStat = millis() | 1; static char j[640]; size_t n = statusJson(j, sizeof j);
    bleSend((uint8_t *)j, n);
    static uint8_t k = 0; if (++k % 5 == 0) Serial.println(j + 1);
  }
  if (!tDraw || millis() - tDraw > 500) { tDraw = millis() | 1; draw(); }
  delay(10);
}
