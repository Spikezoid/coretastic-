// Unterschiede der Geraete: Pins, Bluetooth, Speicher, Display.
#pragma once
#include <Arduino.h>
#include <SPI.h>
#if defined(BOARD_V3) || defined(BOARD_V4)
  #define IS_ESP 1
  #define PIN_NSS 8
  #define PIN_RST 12
  #define PIN_BUSY 13
  #define PIN_DIO1 14
  #define PIN_BTN 0
  #ifdef BOARD_V4
    #define BOARD_NAME "Heltec V4"
    #define HW_MODEL 110
    #define TX_POWER 10          // der Verstaerker macht daraus rund 22 dBm
  #else
    #define BOARD_NAME "Heltec V3"
    #define HW_MODEL 43
    #define TX_POWER 22
  #endif
#elif defined(BOARD_T114)
  #define IS_ESP 0
  #define BOARD_NAME "Heltec T114"
  #define HW_MODEL 69
  #define TX_POWER 22
  #define PIN_NSS 24
  #define PIN_RST 25
  #define PIN_BUSY 17
  #define PIN_DIO1 20
  #define PIN_BTN 42
#else
  #error "Unbekanntes Geraet"
#endif
#if !IS_ESP
  #include <rtos.h>
#endif

void platEarly();                                   // Stromversorgung, Speicher
SPIClass &platRadioSpi();
void platStartRadioTask(void (*fn)(void *));
void platTx(bool on);                               // Verstaerker und LED umschalten
uint32_t platRandom();
uint64_t platMac();
bool platLoad(const char *key, void *d, size_t n);  // false = nicht vorhanden
void platSave(const char *key, const void *d, size_t n);
void platDisplay(const char *const *line, int n);   // n Zeilen, je max. 21 Zeichen (Latin-1)
int platBattery(int &usb);                          // Millivolt; usb: 1 = Strom ueber USB, 0 = nein, -1 = nicht messbar
void platOff();                                     // Tiefschlaf, nur die Taste weckt. Kehrt nicht zurueck

#define UUID_SVC "c07e7a57-1c00-4b1e-9e5d-c0de00000001"
#define UUID_TX  "c07e7a57-1c00-4b1e-9e5d-c0de00000002"
#define UUID_RX  "c07e7a57-1c00-4b1e-9e5d-c0de00000003"
void bleBegin(const char *name, uint32_t pin, void (*onData)(const uint8_t *, size_t));
bool bleReady();                                    // verbunden und mit PIN gekoppelt
size_t bleMtu();
void bleNotify(uint8_t *d, size_t n);
void blePoll();
