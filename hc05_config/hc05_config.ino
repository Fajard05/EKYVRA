// ===========================================================================
//  EKYVRA - hc05_config.ino
//  PUENTE PARA CONFIGURAR EL MODULO BLUETOOTH HC-05 POR AT
//
//  NOTA: Este sketch es SOLO para configurar. Subelo, manda los comandos AT,
//        y despues vuelve a subir EKYVRA.ino (el programa normal).
//
//  CONEXIONES (las MISMAS de EKYVRA.ino, no cambies nada):
//     D2  -> HC-05 TX
//     D3  -> HC-05 RX  (por divisor 1k/2k)
//     5V  -> HC-05 VCC
//     GND -> HC-05 GND
// ===========================================================================

#include <SoftwareSerial.h>

SoftwareSerial BT(2, 3);

const long BAUD_AT = 38400;   // velocidad AT del HC-05 de fabrica

void setup() {
  Serial.begin(38400);        // Monitor Serie
  BT.begin(BAUD_AT);          // Velocidad AT del modulo
  Serial.println(F("=== Puente HC-05 listo (38400) ==="));
  Serial.println(F("1. Manten presionado el boton KEY del HC-05"));
  Serial.println(F("2. Desconecta y vuelve a conectar el USB (corte de luz)"));
  Serial.println(F("3. El LED debe parpadear LENTO (1 vez cada 2 s) = modo AT"));
  Serial.println(F("4. Pon el Monitor Serie en 'Ambos NL y CR' (38400)"));
  Serial.println(F("5. Escribe AT y pulsa Enviar"));
}

void loop() {
  if (BT.available())   Serial.write(BT.read());   // modulo -> PC
  if (Serial.available()) BT.write(Serial.read()); // PC -> modulo
}
