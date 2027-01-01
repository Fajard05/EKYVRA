#include <Wire.h>
#include <Adafruit_GFX.h>
#include <Adafruit_SSD1306.h>
#include <SoftwareSerial.h>

// EKYVRA (Firmware 2 - Umbral dinamico mejorado):
// Android selecciona el rango. La placa calibra 5 s y mide con umbral adaptativo anti-ruido.
#define BT_BAUD 9600
#define ENVIAR_ONDA 1
#define DECIMACION_ONDA 3
// #define DEBUG_SERIAL  // Serial Plotter opcional a 115200

Adafruit_SSD1306 oled(128, 64, &Wire, -1);
SoftwareSerial BT(2, 3); // RX <- HC-05 TX, TX -> divisor de tension -> HC-05 RX
const uint8_t pinSensor = A0;
const uint8_t ledVerde = 8, ledAmarillo = 9, ledRojo = 10;
const unsigned long DURACION_PRUEBA = 30000UL;
const unsigned long INTERVALO_MUESTRA = 20UL;
const unsigned long INTERVALO_OLED = 200UL;
const unsigned long ANTI_REBOTE = 300UL;
const unsigned long CALIB_ASENTAMIENTO_MS = 2000UL;
const uint8_t CALIB_VENTANAS = 3;
const unsigned long CALIB_VENTANA_MS = 1000UL;
const int AMPLITUD_MINIMA = 32;
const int ZONA_GRAFICA_Y = 15;

const uint8_t MIN_PREDETERMINADO = 60, MAX_PREDETERMINADO = 100;
uint8_t bpmMin = MIN_PREDETERMINADO, bpmMax = MAX_PREDETERMINADO;
bool menor = false;
enum Est : uint8_t {
  EST_SIN_SENAL, EST_NORMAL, EST_BRADICARDIA, EST_TAQUICARDIA, EST_BAJO_EDAD, EST_ALTO_EDAD
};

bool pruebaActiva = false, latidoDetectado = false, ledsAlertaActivos = false;
unsigned long tiempoInicio, ultimaMuestra, ultimaContada;
unsigned long ultimaDecaimiento, ultimaOled, tiempoAlerta;
int contadorLatidos = 0;
int m0, m1, m2, medAnt, valorPulso, valorPulsoAnt, jitter;
int maxReciente, minReciente, amplitudRef;
uint8_t muestrasSobreUmbral = 0;
int xPos, yPosAnt;

// Una linea compacta de la app cabe en los 63 bytes utiles de SoftwareSerial.
char bufEntrada[64];
uint8_t lenBuf = 0;
bool bufSucio = false;
bool ondaActiva = false;
const uint8_t ONDA_LOTE = 5;
int ondaBuf[ONDA_LOTE];
uint8_t nOnda = 0, divOnda = 0;
unsigned long ondaTiempo;

uint8_t clasificar(int bpm) {
  if (bpm <= 0) return EST_SIN_SENAL;
  if (bpm < bpmMin) return menor ? EST_BAJO_EDAD : EST_BRADICARDIA;
  if (bpm > bpmMax) return menor ? EST_ALTO_EDAD : EST_TAQUICARDIA;
  return EST_NORMAL;
}

void imprimirEstado(Print &destino, uint8_t estado) {
  switch (estado) {
    case EST_NORMAL: destino.print(F("Normal")); break;
    case EST_BRADICARDIA: destino.print(F("Bradicardia")); break;
    case EST_TAQUICARDIA: destino.print(F("Taquicardia")); break;
    case EST_BAJO_EDAD: destino.print(F("Bajo para la edad")); break;
    case EST_ALTO_EDAD: destino.print(F("Alto para la edad")); break;
    default: destino.print(F("Sin senal"));
  }
}

void cerrarConRango() {
  BT.print(F(",\"bpmMin\":")); BT.print(bpmMin);
  BT.print(F(",\"bpmMax\":")); BT.print(bpmMax);
  BT.print(F(",\"menor\":")); BT.print(menor ? 1 : 0);
  BT.println('}');
}

void acusarPerfil() {
  BT.print(F("{\"evento\":\"param\""));
  cerrarConRango();
}

void mostrarRango() {
  oled.print(F("Rango: "));
  oled.print(bpmMin);
  oled.print('-');
  oled.print(bpmMax);
  oled.println(F(" BPM"));
}

void apagarLEDs() {
  digitalWrite(ledVerde, LOW);
  digitalWrite(ledAmarillo, LOW);
  digitalWrite(ledRojo, LOW);
}

int mediana3(int a, int b, int c) {
  if (a > b) { int t = a; a = b; b = t; }
  if (b > c) { int t = b; b = c; c = t; }
  if (a > b) { int t = a; a = b; b = t; }
  return b;
}

int filtrarLectura() {
  int raw = analogRead(pinSensor);
  m0 = m1;
  m1 = m2;
  m2 = raw;
  int med = mediana3(m0, m1, m2);
  int valor = (medAnt + med) / 2;
  medAnt = med;
  return valor;
}

void actualizarPulso(int valor) {
  valorPulso = (valorPulso + valor) / 2;
  int delta = valorPulso >= valorPulsoAnt ? valorPulso - valorPulsoAnt : valorPulsoAnt - valorPulso;
  jitter = (jitter * 15 + delta) / 16;
  valorPulsoAnt = valorPulso;
}

void mostrarPantallaCalibracion(uint8_t segRestantes) {
  oled.clearDisplay();
  oled.setTextSize(1);
  oled.setCursor(0, 0);
  mostrarRango();
  oled.println(F("Coloca el dedo..."));
  oled.print(F("Calibrando: "));
  oled.print(segRestantes);
  oled.println('s');
  oled.display();
}

void iniciarPrueba() {
  apagarLEDs();
  ledsAlertaActivos = false;
  contadorLatidos = 0;
  latidoDetectado = false;
  muestrasSobreUmbral = 0;
  amplitudRef = 0;
  jitter = 0;
  xPos = 0;
  nOnda = divOnda = 0;
  mostrarPantallaCalibracion(5);
  BT.println(F("{\"evento\":\"inicio\",\"estado\":\"calibrando\"}"));

  // Sembrar el filtro con lecturas reales y descartar los primeros 2 s
  // para que el sensor y el dedo se estabilicen antes de medir el umbral.
  m0 = m1 = m2 = medAnt = valorPulso = valorPulsoAnt = analogRead(pinSensor);
  unsigned long t0 = millis();
  bool mostro4s = false;
  while (millis() - t0 < CALIB_ASENTAMIENTO_MS) {
    actualizarPulso(filtrarLectura());
    if (!mostro4s && millis() - t0 >= 1000UL) {
      mostro4s = true;
      mostrarPantallaCalibracion(4);
    }
    delay(INTERVALO_MUESTRA);
  }

  // Medir 3 ventanas de 1 s sobre la senal suavizada y tomar la mediana de amplitud.
  int ampVentana[CALIB_VENTANAS];
  int ultMin = 1023, ultMax = 0, ultValor = valorPulso;
  for (uint8_t w = 0; w < CALIB_VENTANAS; ++w) {
    mostrarPantallaCalibracion(CALIB_VENTANAS - w);
    int wMin = 1023, wMax = 0;
    unsigned long tv = millis();
    while (millis() - tv < CALIB_VENTANA_MS) {
      actualizarPulso(filtrarLectura());
      wMin = min(wMin, valorPulso);
      wMax = max(wMax, valorPulso);
      ultValor = valorPulso;
      delay(INTERVALO_MUESTRA);
    }
    ampVentana[w] = wMax - wMin;
    ultMin = wMin;
    ultMax = wMax;
  }

  int ampMed = mediana3(ampVentana[0], ampVentana[1], ampVentana[2]);
  int umbralRuido = max(AMPLITUD_MINIMA, jitter * 4);
  bool enRango = ultValor >= 80 && ultValor <= 940;
  if (enRango && ampMed >= umbralRuido) {
    amplitudRef = min(ampMed, 300);
    int ampUlt = ultMax - ultMin;
    if (ampUlt >= umbralRuido && ampUlt <= (amplitudRef * 3) / 2) {
      minReciente = ultMin;
      maxReciente = ultMax;
    } else {
      minReciente = ultValor - amplitudRef / 2;
      maxReciente = ultValor + amplitudRef / 2;
    }
  } else {
    minReciente = ultValor;
    maxReciente = ultValor;
  }

  oled.clearDisplay();
  tiempoInicio = millis();
  ultimaContada = tiempoInicio - ANTI_REBOTE;
  ultimaMuestra = ultimaDecaimiento = ultimaOled = tiempoInicio;
  pruebaActiva = true;
}

// JSON plano y acotado. Solo se aceptan las claves de cada comando, una vez,
// y enteros sin signo. No se cambia el rango hasta validar la linea completa.
void espacios(const char *&p) {
  while (*p == ' ' || *p == '\t') ++p;
}

bool consumir(const char *&p, const char *literal) {
  espacios(p);
  size_t n = strlen(literal);
  if (strncmp(p, literal, n) != 0) return false;
  p += n;
  return true;
}

int numero(const char *&p) {
  espacios(p);
  if (*p < '0' || *p > '9') return -1;
  if (*p == '0' && p[1] >= '0' && p[1] <= '9') return -1;
  int valor = 0;
  do {
    valor = valor * 10 + (*p++ - '0');
    if (valor > 255) return -1;
  } while (*p >= '0' && *p <= '9');
  return valor;
}

bool procesarJSON(const char *p) {
  enum { NINGUNO, PERFIL, RESET, ONDA };
  uint8_t cmd = NINGUNO;
  int bajo = -1, alto = -1, infantil = -1, on = -1;
  if (!consumir(p, "{")) return false;
  do {
    if (consumir(p, "\"cmd\"")) {
      if (cmd != NINGUNO || !consumir(p, ":")) return false;
      if (consumir(p, "\"perfil\"")) cmd = PERFIL;
      else if (consumir(p, "\"reset\"")) cmd = RESET;
      else if (consumir(p, "\"onda\"")) cmd = ONDA;
      else return false;
    } else {
      int *campo;
      if (consumir(p, "\"bpmMin\"")) campo = &bajo;
      else if (consumir(p, "\"bpmMax\"")) campo = &alto;
      else if (consumir(p, "\"menor\"")) campo = &infantil;
      else if (consumir(p, "\"on\"")) campo = &on;
      else return false;
      if (*campo != -1 || !consumir(p, ":")) return false;
      *campo = numero(p);
      if (*campo < 0) return false;
    }
  } while (consumir(p, ","));
  if (!consumir(p, "}")) return false;
  espacios(p);
  if (*p) return false;
  bool sinRango = bajo == -1 && alto == -1 && infantil == -1;
  if (cmd == ONDA && sinRango && (on == 0 || on == 1)) {
    ondaActiva = ENVIAR_ONDA && on == 1;
    nOnda = divOnda = 0;
    if (ondaActiva) BT.println(F("{\"evento\":\"onda\",\"estado\":\"on\"}"));
    else BT.println(F("{\"evento\":\"onda\",\"estado\":\"off\"}"));
    return true;
  }
  if (pruebaActiva || on != -1) return false;
  if (cmd == RESET && sinRango) {
    bpmMin = MIN_PREDETERMINADO;
    bpmMax = MAX_PREDETERMINADO;
    menor = false;
  } else if (cmd == PERFIL && bajo > 0 && bajo < alto && alto <= (int)(60000UL / ANTI_REBOTE)
             && (infantil == 0 || infantil == 1)) {
    bpmMin = bajo;
    bpmMax = alto;
    menor = infantil;
  } else return false;
  acusarPerfil();
  return true;
}

int calcularBpm(unsigned long transcurrido) {
  return transcurrido ? (contadorLatidos * 60000UL) / transcurrido : 0;
}

void procesarComando(const char *cmd) {
  if (!strcmp(cmd, "Q") || !strcmp(cmd, "q")) {
    acusarPerfil();
  } else if (!strcmp(cmd, "S") || !strcmp(cmd, "s")) {
    BT.print(F("{\"evento\":\"estado\",\"bpm\":"));
    BT.print(calcularBpm(pruebaActiva ? millis() - tiempoInicio : DURACION_PRUEBA));
    BT.print(F(",\"latidos\":")); BT.print(contadorLatidos);
    BT.println('}');
  } else if (!pruebaActiva && (!strcmp(cmd, "R") || !strcmp(cmd, "r"))) {
    iniciarPrueba();
  } else if (!procesarJSON(cmd)) {
    BT.println(F("{\"evento\":\"error\",\"estado\":\"comando\"}"));
  }
}

void procesarBT() {
  while (BT.available() > 0) {
    char c = (char)BT.read();
    if (c == '\r') continue;
    if (c == '\n') {
      if (bufSucio) BT.println(F("{\"evento\":\"error\",\"estado\":\"linea\"}"));
      else if (lenBuf) {
        bufEntrada[lenBuf] = '\0';
        procesarComando(bufEntrada);
      }
      lenBuf = 0;
      bufSucio = false;
    } else if (c && lenBuf < sizeof(bufEntrada) - 1) {
      bufEntrada[lenBuf++] = c;
    } else bufSucio = true;
  }
}

void enviarOnda() {
  if (!ondaActiva || !nOnda) return;
  BT.print(F("{\"e\":\"o\",\"t\":")); BT.print(ondaTiempo);
  BT.print(F(",\"v\":["));
  for (uint8_t i = 0; i < nOnda; ++i) {
    if (i) BT.print(',');
    BT.print(ondaBuf[i]);
  }
  BT.println(F("]}"));
  nOnda = 0;
}

void muestrear(unsigned long ahora) {
  int valor = filtrarLectura();
  actualizarPulso(valor);

  int limitePaso = (amplitudRef >= AMPLITUD_MINIMA) ? max(4, amplitudRef / 2) : 1023;
  if (valorPulso > maxReciente) {
    maxReciente += min(valorPulso - maxReciente, limitePaso);
    if (amplitudRef >= AMPLITUD_MINIMA) {
      int techoAmp = max(AMPLITUD_MINIMA * 2, (amplitudRef * 8) / 5);
      if (maxReciente - minReciente > techoAmp) {
        minReciente = maxReciente - techoAmp;
      }
    }
  }
  if (valorPulso < minReciente) {
    minReciente -= min(minReciente - valorPulso, limitePaso);
    if (amplitudRef >= AMPLITUD_MINIMA) {
      int techoAmp = max(AMPLITUD_MINIMA * 2, (amplitudRef * 8) / 5);
      if (maxReciente - minReciente > techoAmp) {
        maxReciente = minReciente + techoAmp;
      }
    }
  }

  if (ahora - ultimaDecaimiento >= 100UL) {
    unsigned long ticks = (ahora - ultimaDecaimiento) / 100UL;
    ultimaDecaimiento += ticks * 100UL;
    int ampActual = maxReciente - minReciente;
    int dec = (int)ticks;
    if (amplitudRef >= AMPLITUD_MINIMA && ampActual > amplitudRef) {
      dec += (ampActual - amplitudRef) / 6;
    }
    int piso = (amplitudRef >= AMPLITUD_MINIMA && (ahora - ultimaContada) < 2500UL)
               ? max(AMPLITUD_MINIMA, (amplitudRef * 3) / 5)
               : AMPLITUD_MINIMA;
    if (ampActual > piso) {
      int recorte = min(dec, (ampActual - piso) / 2);
      maxReciente -= recorte;
      minReciente += recorte;
    }
  }
  ultimaMuestra = ahora;

  int amplitud = maxReciente - minReciente;
  int umbralAlto = minReciente + (amplitud * 13) / 20;
  int umbralBajo = minReciente + (amplitud * 7) / 20;
#ifdef DEBUG_SERIAL
  Serial.print(valorPulso);
  Serial.print(' ');
  Serial.println(umbralAlto);
#endif
  bool senalValida = (valorPulso >= 80 && valorPulso <= 940)
                     && (amplitud >= max(AMPLITUD_MINIMA, jitter * 4));
  if (!latidoDetectado && senalValida && valorPulso >= umbralAlto) {
    if (++muestrasSobreUmbral >= 2) {
      latidoDetectado = true;
      if (ahora - ultimaContada >= ANTI_REBOTE) {
        contadorLatidos++;
        ultimaContada = ahora;
      }
    }
  } else {
    if (valorPulso < umbralAlto) muestrasSobreUmbral = 0;
    if (latidoDetectado && valorPulso <= umbralBajo) {
      latidoDetectado = false;
      if (senalValida) {
        if (amplitudRef == 0) amplitudRef = min(amplitud, 300);
        else amplitudRef = (amplitudRef * 3 + min(amplitud, 300)) / 4;
      }
    }
  }

  unsigned long transcurrido = ahora - tiempoInicio;
  if (ondaActiva && ++divOnda >= DECIMACION_ONDA) {
    divOnda = 0;
    ondaBuf[nOnda++] = valor;
    ondaTiempo = transcurrido;
  }

  int centro = (maxReciente + minReciente) / 2;
  int media = max(25, amplitud / 2 + 10);
  int yPos = map(valor, centro - media, centro + media, 63, ZONA_GRAFICA_Y);
  yPos = constrain(yPos, ZONA_GRAFICA_Y, 63);
  // Borrar solo unas columnas por delante: la onda anterior sigue visible en cada barrido.
  oled.fillRect(xPos, ZONA_GRAFICA_Y, 8, 64 - ZONA_GRAFICA_Y, SSD1306_BLACK);
  if (xPos) oled.drawLine(xPos - 1, yPosAnt, xPos, yPos, SSD1306_WHITE);
  yPosAnt = yPos;
  xPos = (xPos + 1) % 128;
  oled.fillRect(0, 0, 128, ZONA_GRAFICA_Y, SSD1306_BLACK);
  oled.setCursor(0, 0);
  oled.print(F("Midiendo "));
  oled.print((DURACION_PRUEBA - transcurrido + 999) / 1000);
  oled.print('s');
  // Los BPM solo se muestran en mostrarResultado(), al completar los 30 s.
}

void mostrarResultado() {
  enviarOnda();
  int bpm = calcularBpm(DURACION_PRUEBA);
  uint8_t estado = clasificar(bpm);
  apagarLEDs();
  oled.clearDisplay();
  oled.setTextSize(1);
  oled.setCursor(0, 0);
  if (estado == EST_SIN_SENAL) {
    digitalWrite(ledVerde, HIGH);
    digitalWrite(ledAmarillo, HIGH);
    digitalWrite(ledRojo, HIGH);
    ledsAlertaActivos = true;
    tiempoAlerta = millis();
    oled.println(F("SIN SENAL (30s)"));
    oled.println(F("Coloca bien el dedo"));
    oled.println(F("y repite la prueba."));
  } else {
    digitalWrite(bpm < bpmMin ? ledAmarillo : bpm > bpmMax ? ledRojo : ledVerde, HIGH);
    oled.println(F("RESULTADO FINAL (30s)"));
    oled.setTextSize(2);
    oled.print(bpm);
    oled.println(F(" BPM"));
    oled.setTextSize(1);
    imprimirEstado(oled, estado);
    oled.println();
    mostrarRango();
  }
  oled.display();
  BT.print(F("{\"evento\":\"resultado\",\"bpm\":")); BT.print(bpm);
  BT.print(F(",\"latidos\":")); BT.print(contadorLatidos);
  BT.print(F(",\"estado\":\"")); imprimirEstado(BT, estado);
  BT.print('"');
  cerrarConRango();
  pruebaActiva = false;
}

void setup() {
  pinMode(ledVerde, OUTPUT);
  pinMode(ledAmarillo, OUTPUT);
  pinMode(ledRojo, OUTPUT);
  apagarLEDs();
  BT.begin(BT_BAUD);
#ifdef DEBUG_SERIAL
  Serial.begin(115200);
#endif
  oled.begin(SSD1306_SWITCHCAPVCC, 0x3C);
#ifdef ARDUINO
  Wire.setClock(400000UL);
#endif
  oled.clearDisplay();
  oled.setTextColor(SSD1306_WHITE);
  oled.setTextSize(1);
  oled.setCursor(0, 0);
  oled.println(F("EKYVRA listo"));
  oled.println(F("Pulsa 'Tomar muestra'"));
  oled.println(F("en la app (o envia R)"));
  oled.println(F("Medicion: 30 segundos"));
  oled.display();
  BT.println(F("{\"evento\":\"ready\"}"));
}

void loop() {
  procesarBT();
  // R calibra durante 5 s. Tomar la hora DESPUES evita la resta sin signo negativa.
  unsigned long ahora = millis();
  if (ledsAlertaActivos && ahora - tiempoAlerta >= 2000UL) {
    ledsAlertaActivos = false;
    apagarLEDs();
  }
  if (!pruebaActiva) return;
  unsigned long transcurrido = ahora - tiempoInicio;
  if (transcurrido >= DURACION_PRUEBA) {
    mostrarResultado();
    return;
  }
  if (ahora - ultimaMuestra < INTERVALO_MUESTRA) return;
  muestrear(ahora);
  // Durante la toma solo se transmite la onda; los BPM viajan una vez, en el resultado.
  // No coincidir envio y OLED (ambos bloquean) y limitar el refresco OLED a 5 Hz.
  if (nOnda == ONDA_LOTE) {
    enviarOnda();
  } else if (ahora - ultimaOled >= INTERVALO_OLED) {
    ultimaOled = ahora;
    oled.display();
  }
}
