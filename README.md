# EKYVRA

App Android (Java) que mide el pulso a través de un Arduino con sensor, display OLED
y módulo Bluetooth **HC-05**, siguiendo el patrón **MVC**, con **SOLID** y patrones
de diseño donde aportan.

```
EKYVRA/                     ← sketch de Arduino (se abre con el IDE de Arduino)
├── EKYVRA.ino              ← firmware: medición 30 s + OLED + LEDs + HC-05
└── app/                    ← proyecto Android (abrir esta carpeta en Android Studio)
    ├── build.gradle
    └── src/main/java/com/ekyvra/app/
        ├── model/          ← Modelo: datos y reglas (sin Android)
        ├── protocol/       ← comandos y eventos del enlace Bluetooth
        ├── bluetooth/      ← acceso real al HC-05 (puerto SPP)
        ├── controller/     ← Controlador: une modelo, protocolo y vista
        └── view/           ← Vista: Activity, layout XML y widgets propios
```

## Pantalla (estética pedida)

Debajo del título **`EKYVRA`** hay dos pestañas con indicador, como una carpeta:

**Pestaña Medición**
1. **Dispositivo**: spinner con los equipos emparejados + botón Conectar/Desconectar.
2. **Onda y medición en proceso**: lienzo `OndaView` con la señal, BPM actuales,
   barra de los 30 s, badge de estado y botones **Tomar muestra** /
   **Guardar medición** (el primero solo se habilita al conectar).
3. Botón **Ir a configurar** (salta a la otra pestaña).
4. **Histórico**: filas FIFO con fecha, **qué BPM se midió** y **cómo afectó**
   (Normal / Bradicardia / Taquicardia / Bajo o Alto para la edad / Sin señal
   + umbral). Máximo **15**
   muestras en memoria; al llegar la 16 se descarta la más antigua.

**Pestaña Configurar**
1. **Edad** + etiqueta **`Predeterminado`** (refleja el estado real del Arduino),
   **Peso (kg)** y **Altura (cm)**.
2. **Sexo** (Masculino / Femenino) y **Condición física** con los 6 niveles
   establecidos en la guía (Excelente, Muy buena, Buena, Promedio, Por debajo
   del promedio, Baja condición) + *Sin declarar*.
3. **IMC calculado por la app** (`peso / altura²`), redondeado a 1 decimal, con
   su categoría y colores: **Bajo peso** < 18.5 · **Normopeso** 18.5-24.9 ·
   **Sobrepeso** 25-29.9 · **Obesidad** ≥ 30 (los mismos límites que el firmware).
4. Rangos admitidos a la vista: edad 1-120 años, peso 1-300 kg, altura 30-250 cm,
   IMC 5.0-80.0.
5. Botones **Aplicar** (manda el perfil con el IMC) y **Reset**.

## Regla de "Predeterminado"

La app **no envía el perfil** mientras la configuración esté en `Predeterminado`:
el Arduino sigue con sus valores de fábrica. Solo se transmite cuando el usuario
pulsa **Aplicar** o **Reset**. Los comandos de sincronización (`Q`, `onda`) sí se
mandan siempre, porque no cambian el perfil: solo lo consultan.

| Botón / momento | Comando enviado | Efecto en el Arduino |
|---|---|---|
| Al conectar y al recibir `ready` | `Q` | `acusarPerfil()` devuelve el perfil realmente cargado (`{"evento":"param",...}`) |
| Al conectar | `{"cmd":"onda","on":1}` | pide la onda; responde `on` (`ENVIAR_ONDA = 1`, decimado 1 de 3 a 9600 baud) |
| **Aplicar** | `{"cmd":"perfil","edad":N,"peso":P,"altura":A,"sexo":"m","imc":I,"fit":F}` | `aplicarPerfil()` guarda edad/sexo/IMC/condición y responde `{"evento":"param",...}` |
| **Reset** | `{"cmd":"reset"}` | `restaurarPredeterminados()` borra el perfil (`"edad":0` en el acuse = Predeterminado) |
| **Tomar muestra** | `R` | arranca la prueba de 30 s (`{"evento":"inicio",...}`) |

`peso` y `altura` viajan como dato informativo: el IMC lo calcula la app y el
Arduino solo lo clasifica. `fit` se omite si el usuario no declaró condición física.

## Flujo completo (app ↔ Arduino)

| # | Paso | App | Arduino |
|---|---|---|---|
| 1 | Conectar | botón **Conectar** → manda `Q` y `{"cmd":"onda","on":1}` | contesta `param` + `onda` |
| 2 | Datos o predeterminado | rellena el perfil (**Aplicar**) o lo deja en **Predeterminado** | — |
| 3 | Recibir datos | envía `{"cmd":"perfil",...}` o `{"cmd":"reset"}` | `aplicarPerfil()` / `restaurarPredeterminados()` |
| 4 | Notificar recepción | aviso **"Arduino confirmo la recepcion (…)"** | acuse `{"evento":"param",...}` |
| 5 | Tomar muestra | botón **Tomar muestra** → `R` (solo habilitado conectado) | pantalla *"Pulsa 'Tomar muestra'"* → `{"evento":"inicio",...}` |
| 6 | Muestra en curso | barra 30 s, BPM en vivo y lotes de onda en `OndaView` (11 Hz) | muestrea ~30 Hz y manda `muestra` (1 Hz) + onda |
| 7 | Resultado | pinta BPM, estado, nivel de condición, IMC y la forma de la onda | `{"evento":"resultado",...}` + LEDs + OLED |
| 8 | Guardar (opcional) | botón **Guardar** → fila del histórico FIFO (15) | — |

> El firmware **no arranca la medición solo**: en `setup()` queda en reposo
> (`mostrarEsperando()`) esperando el `R` de la app.

## Protocolo Bluetooth

Una línea por trama, terminada en `\n`, JSON. Ver cabecera de `EKYVRA.ino`.

**App → Arduino:** `R`, `S`, `Q`, `{"cmd":"perfil",...}`, `{"cmd":"reset"}`,
`{"cmd":"onda","on":N}` (también se acepta `{"cmd":"param","edad":N}` por
compatibilidad).

**Arduino → App:** `ready`, `inicio`, `param` (acuse; `"edad":0` = Predeterminado),
`muestra` (1 Hz con `restantes`), `onda`, `resultado`, `error` y el lote de onda
`{"e":"o","t":..,"v":[..]}`.

> **Tamaño de trama:** el perfil completo llega a ~90 bytes y el buffer por
> defecto de `SoftwareSerial` es de 64: el sketch lo sube a
> `_SS_MAX_RX_BUFF 128` **antes** del `#include`. `ComandosTest` comprueba que
> ningún comando de la app supera los 127 bytes.

## Velocidad de enlace: 9600 vs 115200

El sketch sale a **9600 baud** (velocidad de fábrica del HC-05) y manda la onda
con `ENVIAR_ONDA 1` **decimando 1 de cada 3** muestras. Hace falta porque
`SoftwareSerial` **envía de forma bloqueante**: mientras transmite no hay
`analogRead`, y a 9600 un lote de 10 puntos (~80 bytes) cuesta ~83 ms.

| Magnitud | Valor |
|---|---|
| `oled.display()` (1024 B por I2C a 400 kHz) | 23-30 ms → el muestreo sin onda es **~33 Hz**, no 50 (lo limita la OLED, no el baud) |
| Enlace a 9600 | 960 B/s |
| Enlace a 115200 | 11 520 B/s |
| Lote de onda de 10 puntos (`{"e":"o",...}`) | ~80 bytes → **83 ms** bloqueados a 9600 / **7 ms** a 115200 |

| Opción | Muestreo | Bloqueo | BPM | Onda en la app |
|---|---|---|---|---|
| **C · implementada**: 9600 + `ENVIAR_ONDA 1` + `DECIMACION_ONDA 3` | **~30 Hz (−9 %)** | **~9 %** | sin cambio | **~11 Hz**: 5-7 puntos por latido, se lee bien el pulso |
| A. 9600 + `ENVIAR_ONDA 0` | ~33 Hz | 0 % | sin cambio | no disponible (la propia `OndaView` lo indica); la onda solo se ve en la OLED |
| B. 9600 + `DECIMACION_ONDA 1` | ~26 Hz (**−22 %**) | **~22 %** | **±1-2 lpm** (ventanas ciegas de 80 ms; el pulso se mantiene > umbral ~250-350 ms) | completa, con saltos de 80 ms |
| D. 115200 + `DECIMACION_ONDA 1` | ~33 Hz | **~2-3 %** | sin cambio | completa y fluida |

`DECIMACION_ONDA` se deduce solo de `BT_BAUD` (`3` por debajo de 38400, `1` por
encima) y se puede forzar a mano. Para pasar a **D** hay que subir el módulo con
`hc05_config/hc05_config.ino` → `AT+UART=115200,0,0` y poner `DECIMACION_ONDA 1`.

> En **B** no se pierden datos del lote: se transmite entero, pero durante
> esos 80 ms el firmware no muestrea. El BPM apenas se resiente porque el
> detector de latidos funciona por umbrales, no por muestreo fino.

## Diseño (MVC + SOLID + patrones)

| Capa / patrón | Dónde | Por qué |
|---|---|---|
| **Modelo** | `model/*` | `Medicion`, `Configuracion`, `EstadoMedicion`, `HistorialFifo`, `Sexo`, `CondicionFisica`, `CategoriaImc`. Inmutables y sin dependencias de Android. |
| **Vista** | `view/*` | Solo pinta y traduce eventos en widgets; no contiene lógica de negocio. |
| **Controlador** | `controller/*` | `ControladorConexion`, `ControladorMedicion`, `ControladorConfiguracion`. |
| **Observer** | `BluetoothService.Observador`, `HistorialFifo.Observador` | El hilo de lectura avisa a los suscriptores sin conocer la Activity. |
| **Command** | `protocol/Comando` + `Comandos` | Cada acción del usuario es un objeto serializable: el protocolo queda encapsulado. |
| **Factory** | `Evento.parse(...)` | Convierte una línea JSON en un evento tipado; lo no entendido se ignora. |
| **Bounded buffer (FIFO)** | `HistorialFifo` | Cola acotada a 15 con expulsión de la más antigua. |
| **DIP / puerto** | `BluetoothService` | Los controladores dependen de la interfaz; los tests usan un doble falso. |
| **Value Object** | `Medicion`, `Configuracion`, `EstadoMedicion` | Inmutables, con igualdad por valor y validación en el constructor. |

## Compilar y probar

- **Ruta**: Android Studio avisa si la carpeta contiene caracteres no ASCII (`ñ`,
  tildes) porque en Windows puede romper la compilación. En este equipo hay una
  copia exacta para compilar en `C:\Users\anmif\AndroidStudioProjects\EKYVRA`
  (el original en el escritorio es la fuente; ambos deben mantenerse iguales).
- **Toolchain**: Gradle **9.9.3** (wrapper), Android Gradle Plugin **9.5.3**,
  `compileSdk 37` (Android 17), `minSdk 21`, `targetSdk 34`, JDK 17+.
- Abrir la carpeta en **Android Studio → File → Open** y ejecutar en un móvil.
- Pruebas de lógica: `./gradlew testDebugUnitTest` (24 tests JUnit sobre modelo,
  protocolo y FIFO) o `./gradlew assembleDebug` para el APK en
  `app/build/outputs/apk/debug/app-debug.apk`.
- **Bauds:** `EKYVRA.ino` sale con `BT_BAUD 9600`, `ENVIAR_ONDA 1` y
  `DECIMACION_ONDA 3` (deducido del baud): la onda funciona en la app **sin
  tocar el módulo**. Para la onda completa hay que subir el HC-05 a 115200 con
  `hc05_config/hc05_config.ino` → `AT+UART=115200,0,0` y poner
  `DECIMACION_ONDA 1` (opción **D** de la sección *Velocidad de enlace*).
- Permisos: en Android 12+ la app pide `BLUETOOTH_CONNECT` y `BLUETOOTH_SCAN` al
  arrancar; en anteriores basta con emparejar el HC-05 en los ajustes.
