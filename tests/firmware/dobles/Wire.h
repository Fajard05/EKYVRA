#pragma once
#include <stdint.h>
#include <stdio.h>
#include <string.h>

// Solo el compilador de escritorio incluye este directorio.
#define F(s) s
const int A0 = 14, HIGH = 1, LOW = 0, OUTPUT = 1;
int Wire;
int pines[20];
unsigned long reloj;
int entrada;
unsigned long millis() { return reloj; }
void delay(unsigned long demora) { reloj += demora; }
int analogRead(int) { return entrada; }
void pinMode(int, int) {}
void digitalWrite(int pin, int valor) { pines[pin] = valor; }
int min(int a, int b) { return a < b ? a : b; }
int max(int a, int b) { return a > b ? a : b; }
int constrain(int n, int a, int b) { return min(b, max(a, n)); }
long map(long n, long a, long b, long c, long d) { return (n-a)*(d-c)/(b-a)+c; }

struct Print {
  char texto[32768] = {};
  void print(const char *s) { strncat(texto, s, sizeof(texto) - strlen(texto) - 1); }
  void print(char c) { const char s[] = {c, 0}; print(s); }
  template<class T> void print(T valor) {
    char s[32];
    snprintf(s, sizeof s, "%ld", (long)valor);
    print(static_cast<const char *>(s));
  }
  void println() { print('\n'); }
  template<class T> void println(T valor) { print(valor); println(); }
};
