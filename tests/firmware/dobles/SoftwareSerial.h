#pragma once
#include "Wire.h"
struct SoftwareSerial : Print {
  const char *rx = "";
  SoftwareSerial(int, int) {}
  void begin(int) {}
  int available() { return *rx != 0; }
  char read() { return *rx++; }
};
