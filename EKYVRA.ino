#include <Wire.h>
#include <Adafruit_GFX.h>
#include <Adafruit_SSD1306.h>

// Buffer RX de SoftwareSerial: por defecto son 64 bytes y el perfil completo
// que manda la app (Comandos.guardarPerfil) llega a ~90 bytes. Con 64 se
// truncaba el JSON, se perdia el final del comando y el "\n", con lo que
// ademas se contaminaban las lineas siguientes. DEBE ir antes del include.
#ifndef _SS_MAX_RX_BUFF
#define _SS_MAX_RX_BUFF 128
#endif
#include <SoftwareSerial.h>

// ===========================================================================
//  EKYVRA - Medicion de pulso (30 s) + OLED + LEDs + HC-05
//  Fuentes de referencia: guia "Frecuencia cardiaca: valores y factores"
//    Seccion 1 : clasificacion general adulto (60-100 normal)
//    Seccion 2 : rangos por edad de ninos y adolescentes
//    Seccion 3 : condicion fisica por sexo y edad (NO diagnostica)
//    Seccion 7 : IMC (solo tendencia; la referencia clinica sigue 60-100)
// ===========================================================================
//
//  ARQUITECTURA (4 capas, una sola responsabilidad cada una)
//    [1] DATOS     : tablas en PROGMEM  -> 0 bytes de RAM, sin if encadenados
//    [2] EVALUACION: funciones puras (clasificar / nivel / imc)
//    [3] PROTOCOLO : serializacion JSON por Print (no conoce el hardware)
//    [4] APP       : setup + loop orquestan, no contienen logica medica
//
//  ---- PROTOCOLO  app -> Arduino (UNA LINEA terminada en \n) ----
//    "R"                                    toma la muestra (arranca 30 s)
//    "S"                                    consulta estado
//    "Q"                                    consulta el perfil vigente
//                                           (la app lo manda al conectar y
//                                           el Arduino responde con "param")
//    {"cmd":"reset"}                        restaura el perfil por defecto
//    {"cmd":"param","edad":25}              perfil basico (compatibilidad)
//    {"cmd":"perfil","edad":25,"peso":70.5,"altura":175.0,"sexo":"f",
//            "imc":22.5,"fit":2}
//         edad    : anios (0-120). Alternativa "edadMeses" para bebes
//         peso    : kg, informativo (la app calcula el IMC)
//         altura  : cm, informativa
//         sexo    : 0 hombre / 1 mujer, o "m"/"f"
//         imc     : indice de masa corporal con decimal (lo calcula la app)
//         fit     : condicion fisica declarada 0..5 (5 = baja) [registro]
//    {"cmd":"onda","on":1}                  activa transmision de la onda
//
//  ---- PROTOCOLO  Arduino -> app (UNA LINEA JSON terminada en \n) ----
//    {"evento":"ready",...}                 al arrancar o reiniciarse
//    {"evento":"param",...}                 acuse del perfil aplicado
//                                           ("edad":0 = Predeterminado)
//    {"evento":"inicio",...}                comienza la medicion (calibrando)
//    {"evento":"muestra",...}               1 Hz: bpm, latidos, restantes
//    {"e":"o","t":..,"v":[..]}              onda (ENVIAR_ONDA = 1; viaja 1 de
//                                           cada DECIMACION_ONDA muestras)
//    {"evento":"resultado",...}             fin: estado + nivel + imc
//
//  ---- FLUJO COMPLETO app <-> Arduino ----
//    1. Conectar          -> la app manda "Q" y "{\"cmd\":\"onda\",\"on\":1}"
//    2. Sincronizar       -> Arduino responde "param" = estado real
//    3. Configurar        -> "Aplicar" manda el perfil, "Reset" manda "reset"
//    4. Notificar         -> acuse "param" -> aviso "Arduino confirmo la recepcion"
//    5. Tomar muestra     -> boton "Tomar muestra" -> "R" -> "inicio"
//    6. Medir 30 s        -> "muestra" (1 Hz) + lotes de onda (11 Hz)
//    7. Resultado         -> "resultado": la app pinta BPM, estado y la onda
//    8. Guardar (opcional) -> boton "Guardar" -> historico FIFO de 15
// ===========================================================================

// ---- Compatibilidad de tablas en flash para no-AVR (ESP32, SAMD, RP2040) ----
#ifndef __AVR__
  #define PROGMEM
  #define PSTR(s) (s)
  #define pgm_read_byte(p) (*(const uint8_t*)(p))
  #define pgm_read_word(p) (*(const uint16_t*)(p))
  #define pgm_read_ptr(p)  (*(const char* const*)(p))
  #define snprintf_P       snprintf
#endif

// ---------------- Ajustes de comunicacion ----------------
#define BT_BAUD      9600    // baud de fabrica del HC-05 (sin reconfigurar)
#define ENVIAR_ONDA  1       // 1 = transmite la onda JSON a la app

// Muestras que se saltan al transmitir la onda. SoftwareSerial envia de forma
// bloqueante: a 9600 un lote de 10 muestras (~80 bytes) cuesta ~83 ms de
// muestreo. Con DECIMACION_ONDA 3 se emite 1 de cada 3 -> ~11 Hz en la app
// (5-7 puntos por latido, suficiente para leer el pulso) y solo ~9 % del
// bucle bloqueado, con el BPM intacto. Sube el HC-05 a 115200
// (hc05_config.ino -> AT+UART=115200,0,0) y pon 1 para la onda completa.
#ifndef DECIMACION_ONDA
  #if BT_BAUD < 38400
    #define DECIMACION_ONDA 3
  #else
    #define DECIMACION_ONDA 1
  #endif
#endif

// ---------------- OLED 128x64 I2C ----------------
#define SCREEN_WIDTH 128
#define SCREEN_HEIGHT 64
#define OLED_ADDR    0x3C
Adafruit_SSD1306 oled(SCREEN_WIDTH, SCREEN_HEIGHT, &Wire, -1);

// ---------------- Bluetooth HC-05 ----------------
// Arduino D2 (RX) <- HC-05 TX     |  Arduino D3 (TX) -> HC-05 RX por divisor 1k/2k
SoftwareSerial BT(2, 3);

// ---------------- Pines de hardware ----------------
const uint8_t pinSensor   = A0;
const uint8_t ledVerde    = 8;
const uint8_t ledAmarillo = 9;
const uint8_t ledRojo     = 10;

// ---------------- Parámetros de medición (TOLERANCIAS FIJAS) ----------------
#define DEBUG_SERIAL   // Serial Plotter (115200). Comenta para ahorrar CPU.

const unsigned long DURACION_PRUEBA    = 30000UL;  // 30 s
const unsigned long INTERVALO_MUESTRA  = 20UL;     // 50 muestras/s (no bloqueante)
const unsigned long ANTI_REBOTE        = 275UL;    // máx. ~218 BPM
const int  AMPLITUD_MINIMA             = 20;       // amplitud mínima para latidos
const int  N_FILTRO                    = 2;        // muestras del promedio móvil
const int  ZONA_GRAFICA_Y              = 15;       // filas 0..14 = encabezado
const unsigned long INTERVALO_TELEMETRIA = 1000UL;

// ---------------- Clasificacion clinica (Seccion 1 del PDF) ----------------
const uint8_t UMBRAL_BRADICARDIA = 60;    // BPM <  60 -> Bradicardia
const uint8_t UMBRAL_TAQUICARDIA = 100;   // BPM > 100 -> Taquicardia (AHA)

// ===========================================================================
//  [1] CAPA DE DATOS - tablas en FLASH, ocupan 0 bytes de RAM
// ===========================================================================

// -- [1a] Seccion 2: rango normal por edad (ninos y adolescentes) --
//  m0 = edad minima en MESES, min/max = rango de FC normal
struct RangoEdad { uint8_t m0; uint8_t min; uint8_t max; };

const uint8_t MESES_ADULTO = 18 * 12;     // a partir de 18 anios manda la seccion 1

const RangoEdad RANGOS_EDAD[] PROGMEM = {
  {  0, 123, 164 },   // 0-3 meses
  {  3, 120, 159 },   // 3-6 meses
  {  6, 114, 152 },   // 6-9 meses
  {  9, 109, 145 },   // 9-12 meses
 { 12, 103, 140 },   // 12-18 meses
  { 18,  98, 135 },   // 18-24 meses
  { 24,  92, 128 },   // 2-3 anos
  { 36,  86, 123 },   // 3-4 anos
  { 48,  81, 117 },   // 4-6 anos
  { 72,  74, 111 },   // 6-8 anos
  { 96,  67, 103 },   // 8-12 anos
  {144,  62,  96 },   // 12-15 anos
  {180,  58,  92 }    // 15-18 anos
};
const uint8_t N_RANGOS_EDAD = sizeof(RANGOS_EDAD) / sizeof(RANGOS_EDAD[0]);

// -- [1b] Seccion 3: condicion fisica (NO diagnostica) --
//  FC_FIT[sexo][rangoEdad][nivel] = cota MINIMA de cada nivel en lpm.
//  El nivel superior se deduce (siguiente cota - 1), por eso solo se guardan
//  72 bytes en lugar de las 144 celdas completas de la tabla del PDF.
//  sexo: 0 = hombre, 1 = mujer   |   rango: 18-25, 26-35, 36-45, 46-55, 56-65, 66+
//  nivel: 0 Excelente, 1 Muy buena, 2 Buena, 3 Promedio, 4 Debajo prom., 5 Baja
const uint8_t FC_FIT[2][6][6] PROGMEM = {
  {   // ---- HOMBRES ----
    { 56, 62, 66, 70, 74, 82 },   // 18-25
    { 55, 62, 66, 71, 75, 82 },   // 26-35
    { 57, 63, 67, 71, 76, 83 },   // 36-45
    { 58, 64, 68, 72, 77, 84 },   // 46-55
    { 57, 62, 68, 72, 76, 82 },   // 56-65
    { 56, 62, 66, 70, 74, 80 }    // 66+
  },
  {   // ---- MUJERES ----
    { 61, 66, 70, 74, 79, 85 },   // 18-25
    { 60, 65, 69, 73, 77, 83 },   // 26-35
    { 60, 65, 70, 74, 79, 85 },   // 36-45
    { 61, 66, 70, 74, 78, 84 },   // 46-55
    { 60, 65, 69, 74, 78, 84 },   // 56-65
    { 60, 65, 69, 73, 77, 84 }    // 66+
  }
};
const uint8_t FIN_RANGO_FIT[] PROGMEM = { 26, 36, 46, 56, 66 };  // inicio rango
const uint8_t N_RANGOS_FIT = 6;

// -- [1c] Seccion 7: IMC (solo tendencia, jamas cambia 60-100) --
const uint16_t IMC_LIMITE[] PROGMEM = { 185, 250, 300 };   // x10: 18.5 / 25 / 30

// -- [1d] Cadenas de salida (cada una en FLASH; el puntero tambien en FLASH) --
//  NOTA: no se usa PSTR() aqui porque es una expresion de sentencia y solo
//  es valida dentro de una funcion.
enum Est : uint8_t {
  EST_SIN_SENAL = 0, EST_NORMAL, EST_BRADICARDIA,
  EST_TAQUICARDIA, EST_BAJO_EDAD, EST_ALTO_EDAD, EST_TOTAL
};
const char E_SIN_SENAL[] PROGMEM = "Sin senal";
const char E_NORMAL[]    PROGMEM = "Normal";
const char E_BRADIC[]    PROGMEM = "Bradicardia";
const char E_TAQUI[]     PROGMEM = "Taquicardia";
const char E_BAJO_EDAD[] PROGMEM = "Bajo para la edad";
const char E_ALTO_EDAD[] PROGMEM = "Alto para la edad";
const char* const ESTADOS[EST_TOTAL] PROGMEM = {
  E_SIN_SENAL, E_NORMAL, E_BRADIC, E_TAQUI, E_BAJO_EDAD, E_ALTO_EDAD
};
// 0xFF = encender los 3 LEDs (alerta de fallo)
const uint8_t LED_ESTADO[EST_TOTAL] PROGMEM =
  { 0xFF, ledVerde, ledAmarillo, ledRojo, ledAmarillo, ledRojo };

enum Niv : uint8_t {
  NIV_EXCELENTE = 0, NIV_MUY_BUENA, NIV_BUENA,
  NIV_PROMEDIO, NIV_DEBAJO, NIV_BAJA, NIV_TOTAL
};
const uint8_t NIV_NINGUNO = 255;          // no aplica (menor de 18 anios)
const char N_EXCELENTE[] PROGMEM = "Excelente";
const char N_MUY_BUENA[] PROGMEM = "Muy buena";
const char N_BUENA[]     PROGMEM = "Buena";
const char N_PROMEDIO[]  PROGMEM = "Promedio";
const char N_DEBAJO[]    PROGMEM = "Por debajo del promedio";
const char N_BAJA[]      PROGMEM = "Baja condicion";
const char* const NIVELES[NIV_TOTAL] PROGMEM = {
  N_EXCELENTE, N_MUY_BUENA, N_BUENA, N_PROMEDIO, N_DEBAJO, N_BAJA
};

const uint8_t IMC_NINGUNO = 255;
const char I_BAJO_PESO[]    PROGMEM = "Bajo peso";
const char I_NORMOPESO[]    PROGMEM = "Normopeso";
const char I_SOBREPESO[]    PROGMEM = "Sobrepeso";
const char I_OBESIDAD[]     PROGMEM = "Obesidad";
const char* const IMC_ETIQUETA[] PROGMEM = {
  I_BAJO_PESO, I_NORMOPESO, I_SOBREPESO, I_OBESIDAD
};
const char I_FC_7477[]  PROGMEM = "FC esperada 74-77";
const char I_FC_7982[]  PROGMEM = "FC esperada 79-82";
const char I_FC_8090[]  PROGMEM = "FC esperada 80-90";
const char* const IMC_ESPERADO[] PROGMEM = {
  I_FC_7477, I_FC_7477, I_FC_7982, I_FC_8090
};

// ===========================================================================
//  Estado de la medicion
// ===========================================================================
bool perfilListo = false;
uint16_t edadMeses  = MESES_ADULTO;   // por defecto: adulto
uint8_t  sexo       = 0;              // 0 hombre / 1 mujer
int16_t  imcX10     = -1;             // -1 = sin dato. 225 = 22.5
uint8_t  fitDeclarado = NIV_NINGUNO;  // condicion fisica que declara la app

bool pruebaActiva          = false;
unsigned long tiempoInicio = 0;
unsigned long ultimaMuestra = 0;
unsigned long ultimaTelemetria = 0;

int  muestrasFiltro[N_FILTRO];
long sumaFiltro = 0;
int  idxFiltro  = 0;

int  maxReciente = 0;
int  minReciente = 1023;
unsigned long ultimoDecay = 0;
bool latidoDetectado   = false;
unsigned long ultimaContada = 0;
int  contadorLatidos   = 0;

int xPos = 0;
int yPosAnt = 32;
int ultimoSegundo = -1;
int ultimoBpmMostrado = -1;

const unsigned long DURACION_ALERTA = 2000UL;   // 3 LEDs 2 s si no hay senal
bool ledsAlertaActivos = false;
unsigned long tiempoAlerta = 0;

char bufEntrada[112];
int  lenBuf   = 0;
bool bufSucio = false;

#if ENVIAR_ONDA
const int ONDA_LOTE = 10;
int  ondaBuf[ONDA_LOTE];
int  nOnda = 0;
int  divOnda = 0;                   // contador de DECIMACION_ONDA
unsigned long ondaTiempo = 0;
#endif

// ===========================================================================
//  [2] CAPA DE EVALUACION - funciones puras sobre las tablas (sin estado)
// ===========================================================================

// Imprime una cadena que vive en FLASH usando cualquier destino tipo Print
void printFlash(Print& destino, const char* const* tabla, uint8_t i) {
  destino.print((const __FlashStringHelper*)pgm_read_ptr(&tabla[i]));
}

// Seccion 1 + Seccion 2: ¿es normal, alta o baja la FC para esa edad?
uint8_t clasificar(int bpm) {
  if (edadMeses >= MESES_ADULTO) {                 // adulto -> tabla general
    if (bpm <  UMBRAL_BRADICARDIA) return EST_BRADICARDIA;
    if (bpm >  UMBRAL_TAQUICARDIA) return EST_TAQUICARDIA;
    return EST_NORMAL;
  }
  uint8_t idx = 0;                                 // menor -> rango por edad
  for (uint8_t i = 0; i < N_RANGOS_EDAD; i++) {
    if (edadMeses >= pgm_read_byte(&RANGOS_EDAD[i].m0)) idx = i;
  }
  if (bpm < pgm_read_byte(&RANGOS_EDAD[idx].min)) return EST_BAJO_EDAD;
  if (bpm > pgm_read_byte(&RANGOS_EDAD[idx].max)) return EST_ALTO_EDAD;
  return EST_NORMAL;
}

// Seccion 3: nivel de condicion fisica medido (NO diagnostico)
uint8_t nivelCondicion(int bpm) {
  if (edadMeses < MESES_ADULTO) return NIV_NINGUNO;   // tabla solo desde 18 anios
  uint8_t anios = edadMeses / 12;
  uint8_t rango = N_RANGOS_FIT - 1;                 // 66+ por defecto
  for (uint8_t i = 0; i < N_RANGOS_FIT - 1; i++) {
    if (anios < pgm_read_byte(&FIN_RANGO_FIT[i])) { rango = i; break; }
  }
  // Busca la cota mas alta que el BPM alcanza (recorre de abajo hacia arriba)
  for (int8_t n = (int8_t)NIV_BAJA; n >= 0; n--) {
    if (bpm >= (int)pgm_read_byte(&FC_FIT[sexo][rango][n])) return (uint8_t)n;
  }
  return NIV_EXCELENTE;                             // mas bajo que la cota minima
}

// Seccion 7: categoria de IMC (la calcula la app, aqui solo se clasifica)
uint8_t categoriaIMC() {
  if (edadMeses < MESES_ADULTO || imcX10 < 0) return IMC_NINGUNO;
  for (uint8_t i = 0; i < 3; i++) {
    if (imcX10 < (int)pgm_read_word(&IMC_LIMITE[i])) return i;
  }
  return 3;
}

// ===========================================================================
//  [3] CAPA DE PROTOCOLO - serializacion JSON (no conoce el hardware)
// ===========================================================================

// ---- lectura de campos JSON en la linea recibida ----
// Devuelve el puntero al comienzo del valor (salta "clave" : y una comilla
// opcional) o 0 si la clave no existe. No valida el tipo: eso hace cada caller.
const char* buscarClave(const char* txt, const char* clave) {
  char patron[20];
  snprintf(patron, sizeof(patron), "\"%s\"", clave);
  const char* p = strstr(txt, patron);
  if (p == 0) return 0;
  p += strlen(patron);
  while (*p == ' ' || *p == ':') p++;
  if (*p == '"') p++;
  return *p ? p : 0;
}

int buscarNumero(const char* txt, const char* clave) {
  const char* p = buscarClave(txt, clave);
  if (!p || !((*p >= '0' && *p <= '9') || *p == '-')) return -1;
  return atoi(p);
}

// Devuelve el valor x10 (22.5 -> 225) para no usar float
int buscarDecimal(const char* txt, const char* clave) {
  const char* p = buscarClave(txt, clave);
  if (!p || !(*p >= '0' && *p <= '9')) return -1;
  long e = 0;
  while (*p >= '0' && *p <= '9') { e = e * 10 + (*p - '0'); p++; }
  int d = 0;
  if (*p == '.') { p++; if (*p >= '0' && *p <= '9') d = *p - '0'; }
  return (int)(e * 10 + d);
}

// Acepta "sexo":1 / "sexo":0 / "sexo":"f" / "sexo":"m"
int buscarSexo(const char* txt) {
  const char* p = buscarClave(txt, "sexo");
  if (!p) return -1;
  if (*p >= '0' && *p <= '9') return (*p == '1') ? 1 : 0;
  return (*p == 'f' || *p == 'F') ? 1 : 0;
}

// ---- salida ----
void btJSON(const char* evento, int bpm, int latidos, const char* estadoFlash) {
  BT.print(F("{\"evento\":\""));   BT.print(evento);
  BT.print(F("\",\"bpm\":"));      BT.print(bpm);
  BT.print(F(",\"latidos\":"));    BT.print(latidos);
  BT.print(F(",\"estado\":\""));   BT.print(estadoFlash);
  BT.println(F("\"}"));
}

void acusarPerfil() {
  BT.print(F("{\"evento\":\"param\",\"edad\":"));
  // 0 = Predeterminado: la app vuelve al modo por defecto al recibirlo
  BT.print(perfilListo ? (int)(edadMeses / 12) : 0);
  BT.print(F(",\"sexo\":"));      BT.print(sexo);
  if (imcX10 >= 0) {
    BT.print(F(",\"imc\":"));     BT.print(imcX10 / 10);
    BT.print('.');                BT.print(imcX10 % 10);
  }
  if (fitDeclarado != NIV_NINGUNO) {
    BT.print(F(",\"fit\":"));     BT.print(fitDeclarado);
  }
  BT.print(F(",\"taquicardia\":"));
  BT.print(UMBRAL_TAQUICARDIA);
  BT.println('}');
}

// Resultado completo: estado (clinico) + nivel (condicion) + imc (tendencia)
void enviarResultado(int bpm, uint8_t est, uint8_t nivel, uint8_t imcCat) {
  BT.print(F("{\"evento\":\"resultado\",\"bpm\":"));
  BT.print(bpm);
  BT.print(F(",\"latidos\":"));        BT.print(contadorLatidos);
  BT.print(F(",\"estado\":\""));       printFlash(BT, ESTADOS, est);
  BT.print(F("\",\"umbralTaq\":"));    BT.print(UMBRAL_TAQUICARDIA);

  if (nivel != NIV_NINGUNO) {
    BT.print(F(",\"nivel\":\""));      printFlash(BT, NIVELES, nivel);
    BT.print('"');
    // Bradicardia en una persona entrenada es fisiologica (Seccion 4 del PDF)
    if (est == EST_BRADICARDIA && nivel <= NIV_MUY_BUENA) {
      BT.print(F(",\"nota\":\"Bradicardia fisiologica (deportista)\""));
    }
  }
  if (imcCat != IMC_NINGUNO) {
    BT.print(F(",\"imc\":\""));        printFlash(BT, IMC_ETIQUETA, imcCat);
    BT.print(F("; "));                 printFlash(BT, IMC_ESPERADO, imcCat);
    BT.print('"');
  }
  BT.println('}');
}

#if ENVIAR_ONDA
void enviarOnda() {
  char linea[128];
  int n = snprintf(linea, sizeof(linea),
                   "{\"e\":\"o\",\"t\":%lu,\"v\":[", (unsigned long)ondaTiempo);
  for (int i = 0; i < nOnda; i++) {
    n += snprintf(linea + n, sizeof(linea) - n, (i == 0) ? "%d" : ",%d", ondaBuf[i]);
  }
  snprintf(linea + n, sizeof(linea) - n, "]}\n");
  BT.print(linea);
}
#endif

// ---- comandos ----
// {"cmd":"reset"}: vuelve al perfil de fabrica (sin edad, sexo, imc ni fit)
void restaurarPredeterminados() {
  perfilListo  = false;
  edadMeses    = MESES_ADULTO;    // adulto por defecto
  sexo         = 0;
  imcX10       = -1;              // sin dato
  fitDeclarado = NIV_NINGUNO;     // sin condicion declarada
  acusarPerfil();
}

void aplicarPerfil(const char* txt) {
  int meses = buscarNumero(txt, "edadMeses");
  if (meses < 0) {
    int anios = buscarNumero(txt, "edad");
    if (anios >= 0) meses = anios * 12;
  }
  if (meses >= 0 && meses <= 1440) edadMeses = (uint16_t)meses;

  int sx = buscarSexo(txt);
  if (sx >= 0) sexo = (uint8_t)sx;

  int imc = buscarDecimal(txt, "imc");
  if (imc >= 50 && imc <= 800) imcX10 = (int16_t)imc;   // 5.0 .. 80.0

  int ft = buscarNumero(txt, "fit");
  if (ft >= 0 && ft <= 5) fitDeclarado = (uint8_t)ft;

  perfilListo = true;
  acusarPerfil();
}

void procesarComando(const char* cmd) {
  if (strcmp(cmd, "R") == 0 || strcmp(cmd, "r") == 0) { iniciarPrueba(); return; }
  if (strstr(cmd, "\"reset\"")) { restaurarPredeterminados(); return; }   // app Android

  if (strcmp(cmd, "S") == 0 || strcmp(cmd, "s") == 0) {
    unsigned long transcurrido = millis() - tiempoInicio;
    int bpm = (pruebaActiva && transcurrido > 0)
                ? (int)((contadorLatidos * 60000UL) / transcurrido) : 0;
    btJSON(pruebaActiva ? "estado" : "resultado", bpm, contadorLatidos, "");
    return;
  }

  // "Q": la app pregunta el perfil que tiene cargado este Arduino. Se manda
  // al conectar y cada vez que llega "ready" (reinicio del modulo), de forma
  // que ambos lados nunca se quedan con visiones distintas del perfil.
  if (strcmp(cmd, "Q") == 0 || strcmp(cmd, "q") == 0) {
    acusarPerfil();
    return;
  }

  if (strstr(cmd, "\"perfil\"") || strstr(cmd, "\"param\"") || strstr(cmd, "\"edad\"")) {
    aplicarPerfil(cmd);
    return;
  }

  if (strstr(cmd, "\"onda\"")) {
    int on = buscarNumero(cmd, "on");
#if ENVIAR_ONDA
    nOnda = 0; divOnda = 0;
    if (on == 1) { btJSON("onda", 0, 0, "on"); return; }
#endif
    btJSON("onda", 0, 0, "off");
    return;
  }

  btJSON("error", 0, 0, "comando");
}

void procesarBT() {                 // arma lineas terminadas en '\n'
  while (BT.available() > 0) {
    char c = (char)BT.read();
    if (c == '\r') continue;
    if (c == '\n') {
      if (!bufSucio && lenBuf > 0) {
        bufEntrada[lenBuf] = '\0';
        procesarComando(bufEntrada);
      }
      lenBuf = 0;
      bufSucio = false;
    } else if (lenBuf < (int)sizeof(bufEntrada) - 1) {
      bufEntrada[lenBuf++] = c;
    } else {
      bufSucio = true;
    }
  }
}

// ===========================================================================
//  [4] CAPA DE APLICACION - orquestacion, sin logica medica
// ===========================================================================
void encenderTodosLEDs() {
  digitalWrite(ledVerde, HIGH);
  digitalWrite(ledAmarillo, HIGH);
  digitalWrite(ledRojo, HIGH);
}

void apagarLEDs() {
  digitalWrite(ledVerde, LOW);
  digitalWrite(ledAmarillo, LOW);
  digitalWrite(ledRojo, LOW);
}

void setup() {
  pinMode(ledVerde, OUTPUT);
  pinMode(ledAmarillo, OUTPUT);
  pinMode(ledRojo, OUTPUT);
  apagarLEDs();

  BT.begin(BT_BAUD);            // DEBE coincidir con la baudrate del HC-05
  Wire.setClock(400000);        // I2C a 400 kHz: display ~4x mas rapido

#ifdef DEBUG_SERIAL
  Serial.begin(115200);
#endif

  // Si la OLED no responde, el sistema sigue funcionando (LEDs)
  oled.begin(SSD1306_SWITCHCAPVCC, OLED_ADDR);

  btJSON("ready", 0, 0, "iniciando");
  // La prueba NO arranca sola: espera a que la app pulse "Tomar muestra" ("R")
  mostrarEsperando();
}

// Reposo del firmware: el ciclo de medicion solo lo dispara la app ("R")
void mostrarEsperando() {
  oled.clearDisplay();
  oled.setTextSize(1);
  oled.setTextColor(SSD1306_WHITE);
  oled.setCursor(0, 0);
  oled.println(F("EKYVRA listo"));
  oled.println();
  oled.println(F("Pulsa 'Tomar muestra'"));
  oled.println(F("en la app (o envia R)"));
  oled.println();
  oled.println(F("Medicion: 30 segundos"));
  oled.display();
}

void loop() {
  unsigned long ahora = millis();

  procesarBT();

  if (ledsAlertaActivos && ahora - tiempoAlerta >= DURACION_ALERTA) {
    ledsAlertaActivos = false;
    apagarLEDs();
  }

  if (pruebaActiva) {
    if (ahora - tiempoInicio >= DURACION_PRUEBA) {
      mostrarResultado();
      return;
    }
    if (ahora - ultimaMuestra >= INTERVALO_MUESTRA) {
      ultimaMuestra = ahora;
      muestrear(ahora);
      oled.display();
    }
    if (ahora - ultimaTelemetria >= INTERVALO_TELEMETRIA) {
      ultimaTelemetria = ahora;
      int transcurrido = (int)(ahora - tiempoInicio);
      int bpm = (transcurrido > 0) ? (int)((contadorLatidos * 60000UL) / transcurrido) : 0;
      int restantes = (int)((DURACION_PRUEBA - transcurrido) / 1000);
      BT.print(F("{\"evento\":\"muestra\",\"bpm\":"));
      BT.print(bpm);
      BT.print(F(",\"latidos\":"));  BT.print(contadorLatidos);
      BT.print(F(",\"restantes\":")); BT.print(restantes);
      BT.println('}');
    }
  }
}

void muestrear(unsigned long ahora) {
  // -- Filtro de promedio móvil --
  sumaFiltro -= muestrasFiltro[idxFiltro];
  muestrasFiltro[idxFiltro] = analogRead(pinSensor);
  sumaFiltro += muestrasFiltro[idxFiltro];
  idxFiltro++;
  if (idxFiltro >= N_FILTRO) idxFiltro = 0;
  int valor = (int)(sumaFiltro / N_FILTRO);

  // -- Umbral adaptativo con decaimiento --
  unsigned long dt = ahora - ultimoDecay;
  ultimoDecay = ahora;
  int paso = 1 + (int)((dt * 20UL) / 1000UL);   // ~20 cuentas/s

  if (valor > maxReciente) maxReciente = valor;
  else                     maxReciente = max(maxReciente - paso, valor);

  if (valor < minReciente) minReciente = valor;
  else                     minReciente = min(minReciente + paso, valor);

  int amplitud   = maxReciente - minReciente;
  int umbralAlto = minReciente + (amplitud * 7) / 10;   // 70%
  int umbralBajo = minReciente + (amplitud * 3) / 10;   // 30%

#ifdef DEBUG_SERIAL
  Serial.print(valor);
  Serial.print(" ");
  Serial.println(umbralAlto);
#endif

  // -- Histéresis + periodo refractario --
  if (!latidoDetectado && amplitud >= AMPLITUD_MINIMA && valor >= umbralAlto) {
    latidoDetectado = true;
    if (ahora - ultimaContada >= ANTI_REBOTE) {
      contadorLatidos++;
      ultimaContada = ahora;
    }
  } else if (latidoDetectado && valor <= umbralBajo) {
    latidoDetectado = false;
  }

#if ENVIAR_ONDA
  if (++divOnda >= DECIMACION_ONDA) {        // 1 de cada N muestras viaja
    divOnda = 0;
    if (nOnda < ONDA_LOTE) { ondaBuf[nOnda++] = valor; ondaTiempo = ahora; }
    if (nOnda >= ONDA_LOTE) { enviarOnda(); nOnda = 0; }
  }
#endif

  // -- Grafica auto-escalada --
  int centro = (maxReciente + minReciente) / 2;
  int media  = max(25, amplitud / 2 + 10);
  int yPos = map(valor, centro - media, centro + media, 63, ZONA_GRAFICA_Y);
  yPos = constrain(yPos, ZONA_GRAFICA_Y, 63);

  if (xPos > 0) oled.drawLine(xPos - 1, yPosAnt, xPos, yPos, SSD1306_WHITE);
  yPosAnt = yPos;
  xPos++;

  if (xPos >= SCREEN_WIDTH) {
    xPos = 0;
    oled.fillRect(0, ZONA_GRAFICA_Y, SCREEN_WIDTH,
                  SCREEN_HEIGHT - ZONA_GRAFICA_Y, SSD1306_BLACK);
  }

  // -- Encabezado --
  unsigned long transcurrido = ahora - tiempoInicio;
  int segundosRestantes = (int)((DURACION_PRUEBA - transcurrido) / 1000);
  int bpmActual = (transcurrido > 0)
                    ? (int)((contadorLatidos * 60000UL) / transcurrido) : 0;

  if (segundosRestantes != ultimoSegundo || bpmActual != ultimoBpmMostrado) {
    oled.fillRect(0, 0, SCREEN_WIDTH, ZONA_GRAFICA_Y, SSD1306_BLACK);
    oled.setCursor(0, 0);
    oled.print(F("Midiendo "));
    oled.print(segundosRestantes);
    oled.print(F("s  "));
    oled.print(bpmActual);
    oled.print(F("bpm"));
    ultimoSegundo = segundosRestantes;
    ultimoBpmMostrado = bpmActual;
  }
}

// ---------------------------------------------------------------------------
// Fin de la medicion: evalua con las 3 tablas y decide LEDs + JSON + pantalla
// ---------------------------------------------------------------------------
void mostrarResultado() {
#if ENVIAR_ONDA
  if (nOnda > 0) { enviarOnda(); nOnda = 0; }   // cierra el ultimo lote de la onda
#endif
  int  bpmFinal = (contadorLatidos > 0)
                    ? (int)((contadorLatidos * 60000UL) / DURACION_PRUEBA) : 0;
  uint8_t est    = (contadorLatidos == 0) ? EST_SIN_SENAL : clasificar(bpmFinal);
  uint8_t nivel  = (est == EST_SIN_SENAL) ? NIV_NINGUNO  : nivelCondicion(bpmFinal);
  uint8_t imcCat = (est == EST_SIN_SENAL) ? IMC_NINGUNO  : categoriaIMC();

  // ---- LEDs desde la tabla (sin if encadenado) ----
  apagarLEDs();
  if (est == EST_SIN_SENAL) {
    encenderTodosLEDs();                  // alerta: 3 LEDs 2 segundos
    ledsAlertaActivos = true;
    tiempoAlerta = millis();
  } else {
    uint8_t pin = pgm_read_byte(&LED_ESTADO[est]);
    if (pin != 0xFF) digitalWrite(pin, HIGH);
  }

  // ---- Pantalla ----
  oled.clearDisplay();
  oled.setTextSize(1);
  oled.setTextColor(SSD1306_WHITE);

  if (est == EST_SIN_SENAL) {
    oled.setCursor(0, 0);
    oled.println(F("SIN SENAL (30s)"));
    oled.setTextSize(2);
    oled.setCursor(0, 18);
    oled.print(F("-- BPM"));
    oled.setTextSize(1);
    oled.setCursor(0, 37);
    oled.println(F("Coloca el dedo bien"));
    oled.setCursor(0, 47);
    oled.println(F("en el sensor."));
    oled.setCursor(0, 57);
    oled.println(F("Envia R para repetir"));
  } else {
    oled.setCursor(0, 0);
    oled.println(F("RESULTADO FINAL (30s)"));
    oled.setTextSize(2);
    oled.setCursor(0, 11);
    oled.print(bpmFinal);
    oled.println(F(" BPM"));
    oled.setTextSize(1);
    oled.setCursor(0, 27);
    oled.print(F("Estado: "));
    printFlash(oled, ESTADOS, est);
    if (nivel != NIV_NINGUNO) {
      oled.setCursor(0, 37);
      oled.print(F("Nivel: "));
      printFlash(oled, NIVELES, nivel);
    }
    if (imcCat != IMC_NINGUNO) {
      oled.setCursor(0, 56);
      printFlash(oled, IMC_ESPERADO, imcCat);   // ej. "FC esperada 79-82"
    }
  }
  oled.display();

  enviarResultado(bpmFinal, est, nivel, imcCat);
  pruebaActiva = false;
}

void iniciarPrueba() {
  contadorLatidos   = 0;
  latidoDetectado   = false;
  maxReciente       = 0;
  minReciente       = 1023;
  xPos              = 0;
  yPosAnt           = 32;
  ultimoSegundo     = -1;
  ultimoBpmMostrado = -1;
  sumaFiltro        = 0;
  idxFiltro         = 0;
  for (int i = 0; i < N_FILTRO; i++) muestrasFiltro[i] = 0;
#if ENVIAR_ONDA
  nOnda  = 0;
  divOnda = 0;
#endif
  ledsAlertaActivos = false;
  apagarLEDs();

  oled.clearDisplay();
  oled.setTextSize(1);
  oled.setTextColor(SSD1306_WHITE);
  oled.setCursor(0, 0);
  if (edadMeses >= MESES_ADULTO && perfilListo) {
    oled.println(F("Perfil cargado"));
    oled.print(F("Edad: "));
    oled.print(edadMeses / 12);
    oled.println(F(" anios"));
    oled.print(F("Taq: >"));
    oled.print(UMBRAL_TAQUICARDIA);
    oled.println(F(" lpm"));
    oled.println();
    oled.println(F("Coloca el dedo..."));
  } else {
    oled.println(F("Coloca el dedo en"));
    oled.println(F("el sensor..."));
    oled.println();
    oled.println(F("Medicion: 30 segundos"));
  }
  oled.display();

  btJSON("inicio", 0, 0, "calibrando");

  // Calentamiento: inicializa min/max del umbral adaptativo
  unsigned long t0 = millis();
  while (millis() - t0 < 1500) {
    int v = analogRead(pinSensor);
    if (v > maxReciente) maxReciente = v;
    if (v < minReciente) minReciente = v;
    delay(20);
  }
  ultimaContada = millis() - ANTI_REBOTE;

  oled.clearDisplay();
  oled.setCursor(0, 0);
  oled.print(F("Midiendo 30s"));
  oled.display();

  tiempoInicio     = millis();
  ultimaMuestra    = tiempoInicio;
  ultimoDecay      = tiempoInicio;
  ultimaTelemetria = tiempoInicio;
  pruebaActiva     = true;
}
