// Coretastic Testfirmware fuer Heltec WiFi LoRa 32 V3
// Hoert MeshCore und Meshtastic im schnellen Wechsel. SENDET NICHTS per LoRa.
#include <Arduino.h>
#include <SPI.h>
#include <Wire.h>
#include <Preferences.h>
#include <RadioLib.h>
#include <U8g2lib.h>
#include <BLEDevice.h>
#include <BLEServer.h>
#include <BLEUtils.h>
#include <BLE2902.h>
#include "scan.h"
#include "frame.h"

#define VERSION "0.1.0"
#define PIN_NSS 8
#define PIN_SCK 9
#define PIN_MOSI 10
#define PIN_MISO 11
#define PIN_RST 12
#define PIN_BUSY 13
#define PIN_DIO1 14
#define PIN_BTN 0
#define PIN_VEXT 36
#define UUID_SVC "c07e7a57-1c00-4b1e-9e5d-c0de00000001"
#define UUID_TX  "c07e7a57-1c00-4b1e-9e5d-c0de00000002"
#define UUID_RX  "c07e7a57-1c00-4b1e-9e5d-c0de00000003"

static const Net DEF_MC = {869.618f, 62.5f, 8, 8, 0x12, 32, 22};
static const Net DEF_MT = {869.525f, 250.0f, 11, 5, 0x2b, 16, 25};

struct Pkt { uint32_t ms; uint16_t id; uint8_t net, len; int8_t rssi, snr4; uint8_t d[255]; };
struct Cmd { char s[64]; };

static SPIClass loraSpi(HSPI);
static SX1262 radio = new Module(PIN_NSS, PIN_DIO1, PIN_RST, PIN_BUSY, loraSpi);
static U8G2_SSD1306_128X64_NONAME_F_HW_I2C oled(U8G2_R0, 21, 18, 17);
static Preferences prefs;
static SemaphoreHandle_t irqSem;
static QueueHandle_t pktQ, radioCmdQ, cmdQ;
static uint16_t bootId;
static volatile bool radioOk = false;
static volatile int radioErr = 0;

static void IRAM_ATTR onDio1() {
  BaseType_t w = pdFALSE;
  xSemaphoreGiveFromISR(irqSem, &w);
  if (w) portYIELD_FROM_ISR();
}

struct RadioHal {
  uint16_t nextId = 1;
  bool tune(const Net &n) {
    radio.standby();
    return radio.setFrequency(n.freq) == RADIOLIB_ERR_NONE && radio.setBandwidth(n.bw) == RADIOLIB_ERR_NONE &&
           radio.setSpreadingFactor(n.sf) == RADIOLIB_ERR_NONE && radio.setCodingRate(n.cr) == RADIOLIB_ERR_NONE &&
           radio.setSyncWord(n.sync) == RADIOLIB_ERR_NONE && radio.setPreambleLength(n.pre) == RADIOLIB_ERR_NONE;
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
    if (radio.startChannelScan(c) != RADIOLIB_ERR_NONE) return -1;
    if (xSemaphoreTake(irqSem, pdMS_TO_TICKS(100)) != pdTRUE) return -1;
    uint32_t f = radio.getIrqFlags();
    return (f & RADIOLIB_SX126X_IRQ_CAD_DETECTED) ? 1 : 0;
  }
  uint8_t flags() {
    uint32_t f = radio.getIrqFlags(); uint8_t r = 0;
    if (f & RADIOLIB_SX126X_IRQ_PREAMBLE_DETECTED) r |= F_PRE;
    if (f & RADIOLIB_SX126X_IRQ_HEADER_VALID) r |= F_HDR;
    if (f & RADIOLIB_SX126X_IRQ_RX_DONE) r |= F_DONE;
    if (f & (RADIOLIB_SX126X_IRQ_TIMEOUT | RADIOLIB_SX126X_IRQ_HEADER_ERR)) r |= F_ERR;
    return r;
  }
  bool read(int net) {
    static Pkt p;
    size_t n = radio.getPacketLength();
    if (n == 0 || n > sizeof(p.d)) return false;
    float rssi = radio.getRSSI(), snr = radio.getSNR();
    if (radio.readData(p.d, n) != RADIOLIB_ERR_NONE) return false;
    p.ms = millis(); p.id = nextId++; p.net = net; p.len = n;
    p.rssi = (int8_t)constrain(rssi, -128.0f, 0.0f); p.snr4 = (int8_t)constrain(snr * 4, -127.0f, 127.0f);
    xQueueSend(pktQ, &p, 0);
    return true;
  }
  void stop() { radio.standby(); }
  uint32_t ms() { return millis(); }
  void nap() { vTaskDelay(1); }
};
static RadioHal hal;
static Scanner<RadioHal> scan(hal);
static volatile float cycleMs = 0;

static void saveCfg() {
  prefs.putBytes("net", scan.net, sizeof(scan.net));
  prefs.putUChar("mode", scan.mode);
}

// Laeuft nur in der Funk-Task, damit nie zwei Stellen gleichzeitig am Chip arbeiten
static void radioCommand(const char *s) {
  float f, b; int sf, v; char w[8] = {0};
  if (!strcmp(s, "mode both")) scan.mode = 3;
  else if (!strcmp(s, "mode mc")) scan.mode = 1;
  else if (!strcmp(s, "mode mt")) scan.mode = 2;
  else if (!strcmp(s, "reset")) { scan.st[0] = Stat(); scan.st[1] = Stat(); scan.errors = 0; return; }
  else if (!strcmp(s, "defaults")) { scan.net[0] = DEF_MC; scan.net[1] = DEF_MT; scan.mode = 3; }
  else if (sscanf(s, "peak %2s %d", w, &v) == 2 && v >= 15 && v <= 40 && (!strcmp(w, "mc") || !strcmp(w, "mt"))) scan.net[w[1] == 't'].peak = v;
  else if (sscanf(s, "net %2s %f %f %d", w, &f, &b, &sf) == 4 && (!strcmp(w, "mc") || !strcmp(w, "mt")) &&
           f >= 863 && f <= 870 && (b == 62.5f || b == 125.0f || b == 250.0f) && sf >= 7 && sf <= 12) {
    Net &n = scan.net[w[1] == 't'];
    n.freq = f; n.bw = b; n.sf = sf; n.peak = sf + 14;
    if (w[1] == 'c') n.pre = sf <= 8 ? 32 : 16;
  } else return;
  scan.retune(); saveCfg();
}

static void radioTask(void *) {
  loraSpi.begin(PIN_SCK, PIN_MISO, PIN_MOSI, PIN_NSS);
  const Net &n = scan.net[0];
  int16_t e = radio.begin(n.freq, n.bw, n.sf, n.cr, n.sync, 0, n.pre, 1.8f, false);
  if (e != RADIOLIB_ERR_NONE) { radioErr = e; vTaskDelete(NULL); return; }
  radio.setDio2AsRfSwitch(true);
  radio.setCRC(1);
  radio.setRxBoostedGainMode(true);
  radio.setDio1Action(onDio1);
  radioOk = true;
  Cmd c; uint32_t t0 = millis(), n0 = 0;
  for (;;) {
    while (xQueueReceive(radioCmdQ, &c, 0) == pdTRUE) radioCommand(c.s);
    scan.step();
    uint32_t t = millis();
    if (t - t0 >= 2000) {
      uint32_t k = scan.st[0].cad + scan.st[1].cad;
      int nets = scan.mode == 3 ? 2 : 1;
      if (k > n0) cycleMs = (float)(t - t0) * nets / (k - n0);
      t0 = t; n0 = k;
    }
  }
}

// ---------- Bluetooth ----------
static BLEServer *srv; static BLECharacteristic *tx;
static volatile bool connected = false, wantHist = false, restartAdv = false;
static volatile uint16_t mtu = 23;
static uint8_t seq = 0;

class SrvCb : public BLEServerCallbacks {
  void onConnect(BLEServer *) override { mtu = 23; connected = true; }
  void onDisconnect(BLEServer *) override { connected = false; restartAdv = true; }
  void onMtuChanged(BLEServer *, esp_ble_gatts_cb_param_t *p) override { mtu = p->mtu.mtu; }
};
static void queueCmd(const char *s, size_t n) {
  Cmd c; if (n > sizeof(c.s) - 1) return;
  memcpy(c.s, s, n); c.s[n] = 0;
  while (n && (c.s[n - 1] == '\n' || c.s[n - 1] == '\r' || c.s[n - 1] == ' ')) c.s[--n] = 0;
  if (n) xQueueSend(cmdQ, &c, 0);
}
class RxCb : public BLECharacteristicCallbacks {
  void onWrite(BLECharacteristic *c) override { std::string v = c->getValue(); queueCmd(v.data(), v.size()); }
};
static void bleSend(const uint8_t *d, size_t n) {
  if (!connected) return;
  sendFramed(seq++, d, n, mtu, [](uint8_t *b, size_t k) {
    if (!connected) return;
    tx->setValue(b, k); tx->notify(); delay(12);
  });
}

// ---------- Verlauf ----------
#define HIST 64
static Pkt hist[HIST]; static uint16_t hCount = 0, hNext = 0;

static void sendPkt(const Pkt &p) {
  uint8_t b[12 + 255]; uint32_t age = millis() - p.ms;
  b[0] = 'P'; b[1] = p.net; b[2] = (uint8_t)p.rssi; b[3] = (uint8_t)p.snr4;
  memcpy(b + 4, &age, 4); memcpy(b + 8, &bootId, 2); memcpy(b + 10, &p.id, 2);
  memcpy(b + 12, p.d, p.len);
  bleSend(b, 12 + p.len);
}
static size_t statusJson(char *o, size_t n) {
  size_t k = snprintf(o, n, "S{\"v\":\"" VERSION "\",\"up\":%lu,\"mode\":%u,\"cyc\":%.1f,\"radio\":%d,\"err\":%lu,\"n\":[",
                      (unsigned long)(millis() / 1000), scan.mode, cycleMs, radioOk ? 1 : radioErr, (unsigned long)scan.errors);
  for (int i = 0; i < 2 && k < n; i++) {
    const Stat &s = scan.st[i]; const Net &q = scan.net[i];
    k += snprintf(o + k, n - k, "%s{\"f\":%.3f,\"bw\":%.1f,\"sf\":%u,\"pk\":%u,\"cad\":%lu,\"det\":%lu,\"fa\":%lu,\"ok\":%lu,\"crc\":%lu}",
                  i ? "," : "", q.freq, q.bw, q.sf, q.peak, (unsigned long)s.cad, (unsigned long)s.det,
                  (unsigned long)s.fals, (unsigned long)s.ok, (unsigned long)s.crc);
  }
  if (k < n) k += snprintf(o + k, n - k, "]}");
  return k < n ? k : n - 1;
}

static char lastLine[28] = "Noch nichts gehoert";
static void draw() {
  char b[32];
  oled.clearBuffer();
  oled.setFont(u8g2_font_6x12_tf);
  oled.drawStr(0, 9, "Coretastic Test");
  oled.drawStr(104, 9, connected ? "BT*" : "BT-");
  oled.drawHLine(0, 12, 128);
  if (!radioOk) {
    snprintf(b, sizeof b, radioErr ? "Funkfehler %d" : "Funk startet...", radioErr);
    oled.drawStr(0, 34, b);
  } else {
    const char *m[4] = {"", "nur MC", "nur MT", "beide"};
    snprintf(b, sizeof b, "MeshCore   %6lu", (unsigned long)scan.st[0].ok); oled.drawStr(0, 25, b);
    snprintf(b, sizeof b, "Meshtastic %6lu", (unsigned long)scan.st[1].ok); oled.drawStr(0, 37, b);
    oled.drawStr(0, 49, lastLine);
    snprintf(b, sizeof b, "%s  Takt %.0f ms", m[scan.mode & 3], cycleMs); oled.drawStr(0, 62, b);
  }
  oled.sendBuffer();
}

void setup() {
  Serial.begin(115200);
  pinMode(PIN_BTN, INPUT_PULLUP);
  pinMode(PIN_VEXT, OUTPUT); digitalWrite(PIN_VEXT, LOW); delay(50);
  oled.begin();
  bootId = (uint16_t)esp_random();
  scan.net[0] = DEF_MC; scan.net[1] = DEF_MT;
  prefs.begin("coretastic", false);
  if (prefs.getBytesLength("net") == sizeof(scan.net)) prefs.getBytes("net", scan.net, sizeof(scan.net));
  scan.mode = prefs.getUChar("mode", 3); if (scan.mode < 1 || scan.mode > 3) scan.mode = 3;
  irqSem = xSemaphoreCreateBinary();
  pktQ = xQueueCreate(12, sizeof(Pkt));
  radioCmdQ = xQueueCreate(4, sizeof(Cmd));
  cmdQ = xQueueCreate(8, sizeof(Cmd));

  char name[20]; uint64_t mac = ESP.getEfuseMac();
  snprintf(name, sizeof name, "Coretastic-%02X%02X", (uint8_t)(mac >> 32), (uint8_t)(mac >> 40));
  BLEDevice::init(name);
  BLEDevice::setMTU(517);
  srv = BLEDevice::createServer(); srv->setCallbacks(new SrvCb());
  BLEService *s = srv->createService(UUID_SVC);
  tx = s->createCharacteristic(UUID_TX, BLECharacteristic::PROPERTY_NOTIFY); tx->addDescriptor(new BLE2902());
  BLECharacteristic *rx = s->createCharacteristic(UUID_RX, BLECharacteristic::PROPERTY_WRITE | BLECharacteristic::PROPERTY_WRITE_NR);
  rx->setCallbacks(new RxCb());
  s->start();
  BLEAdvertising *a = BLEDevice::getAdvertising();
  a->addServiceUUID(UUID_SVC); a->setScanResponse(true);
  BLEDevice::startAdvertising();
  Serial.printf("Coretastic Testfirmware %s, Bluetooth: %s\n", VERSION, name);
  xTaskCreatePinnedToCore(radioTask, "funk", 8192, NULL, 10, NULL, 1);
}

void loop() {
  static uint32_t tStat = 0, tDraw = 0, tBtn = 0; static bool btn = false;
  static Pkt p; Cmd c;
  while (xQueueReceive(pktQ, &p, 0) == pdTRUE) {
    hist[hNext] = p; hNext = (hNext + 1) % HIST; if (hCount < HIST) hCount++;
    snprintf(lastLine, sizeof lastLine, "%s %d dBm %uB", p.net ? "MT" : "MC", p.rssi, p.len);
    Serial.printf("%s;%u;%d;%.2f;", p.net ? "MT" : "MC", p.id, p.rssi, p.snr4 / 4.0f);
    for (int i = 0; i < p.len; i++) Serial.printf("%02x", p.d[i]);
    Serial.println();
    sendPkt(p);
  }
  while (xQueueReceive(cmdQ, &c, 0) == pdTRUE) {
    if (!strcmp(c.s, "hist")) wantHist = true;
    else if (!strcmp(c.s, "status")) tStat = 0;
    else xQueueSend(radioCmdQ, &c, 0);
  }
  if (Serial.available()) {
    static char l[64]; static size_t n = 0;
    while (Serial.available()) {
      char ch = Serial.read();
      if (ch == '\n' || ch == '\r') { if (n) queueCmd(l, n); n = 0; }
      else if (n < sizeof(l) - 1) l[n++] = ch;
    }
  }
  if (wantHist) {
    wantHist = false;
    uint16_t cnt = hCount, st = (hNext + HIST - hCount) % HIST;
    for (uint16_t i = 0; i < cnt && connected; i++) sendPkt(hist[(st + i) % HIST]);
  }
  if (restartAdv) { restartAdv = false; delay(200); BLEDevice::startAdvertising(); }
  // Taste PRG: kurz = Betriebsart wechseln, lang = Zaehler auf null
  bool d = digitalRead(PIN_BTN) == LOW;
  if (d && !btn) tBtn = millis();
  if (!d && btn) {
    uint32_t t = millis() - tBtn;
    if (t > 1500) queueCmd("reset", 5);
    else if (t > 30) { const char *m = scan.mode == 3 ? "mode mc" : scan.mode == 1 ? "mode mt" : "mode both"; queueCmd(m, strlen(m)); }
  }
  btn = d;
  if (millis() - tStat > 2000 || tStat == 0) {
    tStat = millis() | 1; char j[420]; size_t n = statusJson(j, sizeof j);
    if (connected) bleSend((uint8_t *)j, n);
    static uint8_t k = 0; if (++k % 5 == 0) Serial.println(j + 1);
  }
  if (millis() - tDraw > 500) { tDraw = millis(); draw(); }
  delay(10);
}
