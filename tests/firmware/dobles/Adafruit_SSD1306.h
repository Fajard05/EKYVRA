#pragma once
#include "Wire.h"
struct Adafruit_SSD1306 : Print {
  Adafruit_SSD1306(int, int, int*, int) {}
  void begin(int, int) {}
  void clearDisplay() { texto[0] = 0; }
  void setTextColor(int) {}
  void setTextSize(int) {}
  void setCursor(int, int) {}
  void display() {}
  void drawLine(int, int, int, int, int) {}
  void fillRect(int, int, int, int, int) {}
};
