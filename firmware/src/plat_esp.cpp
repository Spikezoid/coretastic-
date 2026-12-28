#include "plat.h"
#if IS_ESP
#include <Wire.h>
#include <Preferences.h>
#include <U8g2lib.h>
#include <BLEDevice.h>
#include <BLEServer.h>
#include <BLEUtils.h>
#include <BLE2902.h>
#include <BLESecurity.h>

static SPIClass loraSpi(HSPI);
static U8G2_SSD1306_128X64_NONAME_F_HW_I2C oled(U8G2_R0, 21, 18, 17);
static Preferences prefs;

#ifdef BOARD_V4
// Funkverstaerker: V4.2 hat den GC1109, V4.3 den KCT8103L. Unterscheidung am Ruhepegel von GPIO2 (wie MeshCore).
static bool kct = false;
static void femBegin() {
  pinMode(7, OUTPUT); digitalWrite(7, HIGH); delay(2);
  pinMode(2, INPUT); delay(2); kct = digitalRead(2) == HIGH;
  pinMode(2, OUTPUT); digitalWrite(2, HIGH);
  if (kct) { pinMode(5, OUTPUT); digitalWrite(5, LOW); } else { pinMode(46, OUTPUT); digitalWrite(46, LOW); }
}
#endif

void platEarly() {
#ifdef BOARD_V4
  Serial.setTxTimeoutMs(0);                          // ohne PC am USB nicht haengen bleiben
  femBegin();
#endif
  pinMode(35, OUTPUT); digitalWrite(35, LOW);
  pinMode(36, OUTPUT); digitalWrite(36, LOW); delay(50);
  oled.begin();
  prefs.begin("coretastic", false);
}
SPIClass &platRadioSpi() { loraSpi.begin(9, 11, 10, PIN_NSS); return loraSpi; }
void platStartRadioTask(void (*fn)(void *)) { xTaskCreatePinnedToCore(fn, "funk", 8192, NULL, 10, NULL, 1); }
void platTx(bool on) {
#ifdef BOARD_V4
  digitalWrite(kct ? 5 : 46, on ? HIGH : LOW);
#endif
  digitalWrite(35, on ? HIGH : LOW);
}
uint32_t platRandom() { return esp_random(); }
uint64_t platMac() { return ESP.getEfuseMac(); }
bool platLoad(const char *k, void *d, size_t n) { return prefs.getBytesLength(k) == n && prefs.getBytes(k, d, n) == n; }
void platSave(const char *k, const void *d, size_t n) { prefs.putBytes(k, d, n); }
void platDisplay(const char *const *line, int n) {
  static const uint8_t y[5] = {9, 25, 37, 49, 62};
  oled.clearBuffer(); oled.setFont(u8g2_font_6x12_tf); oled.drawHLine(0, 12, 128);
  for (int i = 0; i < n && i < 5; i++) oled.drawStr(0, y[i], line[i]);
  oled.sendBuffer();
}

static BLEServer *srv; static BLECharacteristic *tx;
static volatile bool ready = false; static volatile uint32_t advAt = 0;
static uint32_t pinCode; static void (*dataCb)(const uint8_t *, size_t);

class Sec : public BLESecurityCallbacks {
  uint32_t onPassKeyRequest() override { return pinCode; }
  void onPassKeyNotify(uint32_t) override {}
  bool onConfirmPIN(uint32_t) override { return true; }
  bool onSecurityRequest() override { return true; }
  void onAuthenticationComplete(esp_ble_auth_cmpl_t c) override { if (c.success) ready = true; else srv->disconnect(srv->getConnId()); }
};
class SrvCb : public BLEServerCallbacks {
  void onConnect(BLEServer *) override { ready = false; }
  void onDisconnect(BLEServer *) override { ready = false; advAt = millis() + 500; }
};
class RxCb : public BLECharacteristicCallbacks {
  void onWrite(BLECharacteristic *c) override { if (ready) dataCb(c->getData(), c->getLength()); }
};
void bleBegin(const char *name, uint32_t pin, void (*cb)(const uint8_t *, size_t)) {
  pinCode = pin; dataCb = cb;
  BLEDevice::init(name);
  BLEDevice::setSecurityCallbacks(new Sec());
  BLEDevice::setEncryptionLevel(ESP_BLE_SEC_ENCRYPT_MITM);
  BLEDevice::setMTU(517);
  BLESecurity sec; sec.setStaticPIN(pin); sec.setAuthenticationMode(ESP_LE_AUTH_REQ_SC_MITM_BOND);
  srv = BLEDevice::createServer(); srv->setCallbacks(new SrvCb());
  BLEService *s = srv->createService(UUID_SVC);
  tx = s->createCharacteristic(UUID_TX, BLECharacteristic::PROPERTY_READ | BLECharacteristic::PROPERTY_NOTIFY);
  tx->setAccessPermissions(ESP_GATT_PERM_READ_ENC_MITM); tx->addDescriptor(new BLE2902());
  BLECharacteristic *rx = s->createCharacteristic(UUID_RX, BLECharacteristic::PROPERTY_WRITE);
  rx->setAccessPermissions(ESP_GATT_PERM_WRITE_ENC_MITM); rx->setCallbacks(new RxCb());
  s->start();
  BLEAdvertising *a = BLEDevice::getAdvertising(); a->addServiceUUID(UUID_SVC); a->setScanResponse(true);
  BLEDevice::startAdvertising();
}
bool bleReady() { return ready; }
size_t bleMtu() { return ready ? srv->getPeerMTU(srv->getConnId()) : 23; }
void bleNotify(uint8_t *d, size_t n) { tx->setValue(d, n); tx->notify(); delay(12); }
void blePoll() { if (advAt && (int32_t)(millis() - advAt) >= 0) { advAt = 0; BLEDevice::startAdvertising(); } }
#endif
