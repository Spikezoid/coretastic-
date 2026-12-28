#include "plat.h"
#if !IS_ESP
#include <bluefruit.h>
#include <Adafruit_LittleFS.h>
#include <InternalFileSystem.h>
#include <Adafruit_GFX.h>
#include <Adafruit_ST7789.h>
using namespace Adafruit_LittleFS_Namespace;

static Adafruit_ST7789 tft(&SPI1, PIN_TFT_CS, PIN_TFT_DC, PIN_TFT_RST);

void platEarly() {
  pinMode(35, OUTPUT); digitalWrite(35, HIGH);        // LED aus
  pinMode(37, OUTPUT); digitalWrite(37, HIGH); delay(10);
  pinMode(PIN_TFT_VDD_CTL, OUTPUT); digitalWrite(PIN_TFT_VDD_CTL, LOW);
  pinMode(PIN_TFT_LEDA_CTL, OUTPUT); digitalWrite(PIN_TFT_LEDA_CTL, LOW); delay(20);
  tft.init(135, 240); tft.setRotation(1); tft.fillScreen(0);
  InternalFS.begin();
}
SPIClass &platRadioSpi() { SPI.begin(); return SPI; }
void platStartRadioTask(void (*fn)(void *)) { xTaskCreate(fn, "funk", 2048, NULL, TASK_PRIO_NORMAL, NULL); }
void platTx(bool on) { digitalWrite(35, on ? LOW : HIGH); }
uint32_t platRandom() {
  uint32_t v = 0; uint8_t sd = 0; sd_softdevice_is_enabled(&sd);
  if (sd) { for (int i = 0; i < 50 && sd_rand_application_vector_get((uint8_t *)&v, 4) != NRF_SUCCESS; i++) delay(1); return v; }
  NRF_RNG->CONFIG = 1; NRF_RNG->TASKS_START = 1;
  for (int i = 0; i < 4; i++) { NRF_RNG->EVENTS_VALRDY = 0; while (!NRF_RNG->EVENTS_VALRDY) {} v = v << 8 | (NRF_RNG->VALUE & 255); }
  NRF_RNG->TASKS_STOP = 1; return v;
}
uint64_t platMac() { return (uint64_t)NRF_FICR->DEVICEADDR[1] << 32 | NRF_FICR->DEVICEADDR[0]; }
static void path(char *o, size_t n, const char *k) { snprintf(o, n, "/coretastic_%s", k); }
bool platLoad(const char *k, void *d, size_t n) {
  char p[32]; path(p, sizeof p, k); File f(InternalFS);
  if (!f.open(p, FILE_O_READ)) return false;
  bool ok = f.size() == n && f.read(d, n) == (int)n; f.close(); return ok;
}
void platSave(const char *k, const void *d, size_t n) {
  char p[32]; path(p, sizeof p, k); InternalFS.remove(p); File f(InternalFS);
  if (f.open(p, FILE_O_WRITE)) { f.write((const uint8_t *)d, n); f.close(); }
}
void platDisplay(const char *const *line, int n) {
  static char old[5][22]; static const uint8_t y[5] = {4, 34, 58, 82, 112};
  tft.setTextSize(2); tft.setTextWrap(false);
  for (int i = 0; i < n && i < 5; i++) {
    char b[21]; snprintf(b, sizeof b, "%-20s", line[i]);
    if (!strcmp(old[i], b)) continue;
    strcpy(old[i], b); tft.setTextColor(i ? 0xFFFF : 0x4E16, 0); tft.setCursor(0, y[i]); tft.print(b);
  }
}

static BLEService svc(UUID_SVC); static BLECharacteristic tx(UUID_TX), rx(UUID_RX);
static volatile bool ready = false; static volatile uint16_t conn = BLE_CONN_HANDLE_INVALID;
static void (*dataCb)(const uint8_t *, size_t);
static void onRx(uint16_t, BLECharacteristic *, uint8_t *d, uint16_t n) { if (ready) dataCb(d, n); }
static void onConn(uint16_t h) { conn = h; ready = false; Bluefruit.Connection(h)->requestPairing(); }
static void onDis(uint16_t, uint8_t) { ready = false; conn = BLE_CONN_HANDLE_INVALID; }
static void onSec(uint16_t h) { if (Bluefruit.Connection(h)->secured()) ready = true; }
static void onPair(uint16_t h, uint8_t st) { if (st != BLE_GAP_SEC_STATUS_SUCCESS) Bluefruit.disconnect(h); }

void bleBegin(const char *name, uint32_t pin, void (*cb)(const uint8_t *, size_t)) {
  dataCb = cb; char p[7]; snprintf(p, sizeof p, "%06lu", (unsigned long)(pin % 1000000));
  Bluefruit.configPrphBandwidth(BANDWIDTH_MAX);
  Bluefruit.begin(); Bluefruit.setTxPower(4); Bluefruit.setName(name);
  Bluefruit.Security.setMITM(true); Bluefruit.Security.setPIN(p); Bluefruit.Security.setIOCaps(true, false, false);
  Bluefruit.Security.setPairCompleteCallback(onPair); Bluefruit.Security.setSecuredCallback(onSec);
  Bluefruit.Periph.setConnectCallback(onConn); Bluefruit.Periph.setDisconnectCallback(onDis);
  svc.begin();
  tx.setProperties(CHR_PROPS_READ | CHR_PROPS_NOTIFY); tx.setPermission(SECMODE_ENC_WITH_MITM, SECMODE_NO_ACCESS); tx.setMaxLen(244); tx.begin();
  rx.setProperties(CHR_PROPS_WRITE); rx.setPermission(SECMODE_NO_ACCESS, SECMODE_ENC_WITH_MITM); rx.setMaxLen(244); rx.setWriteCallback(onRx); rx.begin();
  Bluefruit.Advertising.addFlags(BLE_GAP_ADV_FLAGS_LE_ONLY_GENERAL_DISC_MODE); Bluefruit.Advertising.addService(svc);
  Bluefruit.ScanResponse.addName(); Bluefruit.Advertising.restartOnDisconnect(true); Bluefruit.Advertising.setInterval(32, 244);
  Bluefruit.Advertising.start(0);
}
bool bleReady() { return ready; }
size_t bleMtu() { BLEConnection *c = ready ? Bluefruit.Connection(conn) : NULL; size_t m = c ? c->getMtu() : 23; return m > 247 ? 247 : m; }
void bleNotify(uint8_t *d, size_t n) { for (int i = 0; i < 40 && ready; i++) { if (tx.notify(conn, d, n)) return; delay(5); } }
void blePoll() {}
#endif
