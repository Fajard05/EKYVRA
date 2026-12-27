#include <assert.h>
#include "../../EKYVRA.ino"

void enviar(const char *linea) {
  BT.texto[0] = 0;
  BT.rx = linea;
  loop();
}

void verificarPerfil() {
  enviar("{\"cmd\":\"perfil\",\"bpmMin\":67,\"bpmMax\":103,\"menor\":1}\n");
  assert(!strcmp(BT.texto, "{\"evento\":\"param\",\"bpmMin\":67,\"bpmMax\":103,\"menor\":1}\n"));
  assert(clasificar(66) == EST_BAJO_EDAD && clasificar(104) == EST_ALTO_EDAD);
  assert(clasificar(67) == EST_NORMAL && clasificar(103) == EST_NORMAL);
  const char *invalidos[] = {
    "{\"cmd\":\"perfil\",\"bpmMin\":110,\"bpmMax\":100,\"menor\":0}\n",
    "{\"cmd\":\"perfil\",\"bpmMin\":60,\"menor\":0}\n",
    "{\"cmd\":\"perfil\",\"bpmMin\":60,\"bpmMax\":100,\"menor\":2}\n",
    "{\"cmd\":\"perfil\",\"bpmMin\":60,\"bpmMax\":100,\"menor\":0\n",
    "{\"cmd\":\"perfil\",\"bpmMin\":60.5,\"bpmMax\":100,\"menor\":0}\n",
    "{\"cmd\":\"perfil\",\"bpmMin\":60,\"bpmMax\":65537,\"menor\":0}\n",
    "{\"cmd\":\"perfil\",\"bpmMin\":60,\"bpmMax\":100,\"menor\":0,\"menor\":0}\n",
    "{\"cmd\":\"reset\"}                                                     \n"
  };
  for (const char *s : invalidos) {
    enviar(s);
    assert(strstr(BT.texto, "\"error\""));
    assert(bpmMin == 67 && bpmMax == 103 && menor);
  }
}

void verificarSinSenal() {
  entrada = 512;
  enviar("R\r\n");
  assert(pruebaActiva && strstr(BT.texto, "\"inicio\""));
  enviar("{\"cmd\":\"reset\"}\n");
  assert(strstr(BT.texto, "\"error\"") && menor);
  for (int i = 1; i < 1500; ++i) {
    delay(20);
    loop();
  }
  assert(pruebaActiva && !strstr(BT.texto, "\"resultado\""));
  delay(20);
  loop();
  assert(!pruebaActiva && strstr(BT.texto, "\"bpm\":0,\"latidos\":0,\"estado\":\"Sin senal\""));
  assert(pines[8] && pines[9] && pines[10]);
  delay(2000);
  loop();
  assert(!pines[8] && !pines[9] && !pines[10]);
}

void verificarPulsoYOnda() {
  enviar("{\"cmd\":\"onda\",\"on\":1}\n");
  enviar("R\n");
  BT.texto[0] = 0;
  for (int i = 1; i <= 1500; ++i) {
    // Un flanco por segundo en el ADC del PC. No se tocan los contadores del sketch.
    entrada = (i % 50 >= 10 && i % 50 < 20) ? 620 : 512;
    delay(20);
    loop();
    // Los BPM solo aparecen al completar la toma, en el enlace y en la OLED.
    if (i < 1500) {
      assert(!strstr(BT.texto, "bpm"));
      assert(strstr(oled.texto, "Midiendo ") && !strstr(oled.texto, "bpm")
             && !strstr(oled.texto, "BPM"));
    }
    if (i == 20) {
      assert(strstr(BT.texto, "{\"e\":\"o\",\"t\":300,\"v\":[512,512,512,620,620]}"));
      enviar("{\"cmd\":\"onda\",\"on\":0}\n");
    }
  }
  assert(!strstr(BT.texto, "\"v\":"));
  assert(strstr(BT.texto, "\"bpm\":60,\"latidos\":30,\"estado\":\"Bajo para la edad\""));
  assert(strstr(oled.texto, "60 BPM"));
  assert(strstr(oled.texto, "Bajo para la edad") && pines[9] && !pines[8] && !pines[10]);
  enviar("{\"cmd\":\"reset\"}\n");
  assert(!menor && bpmMin == 60 && bpmMax == 100);
  assert(clasificar(59) == EST_BRADICARDIA && clasificar(101) == EST_TAQUICARDIA);
  assert(clasificar(60) == EST_NORMAL && clasificar(100) == EST_NORMAL);
}

int main() {
  setup();
  verificarPerfil();
  verificarSinSenal();
  verificarPulsoYOnda();
  puts("OK: perfil, calibracion, ventana de 30 s, ausencia de senal, pulsos, OLED, LED y onda");
}
