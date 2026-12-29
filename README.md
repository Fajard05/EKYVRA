# EKYVRA

Monitor educativo del pulso óptico con Android, Arduino Uno, OLED y Bluetooth HC-05.
La onda representa la señal óptica filtrada del sensor. No es un electrocardiograma.

## Primera prueba con el equipo real

**Si ya mides con BLE 05**, instala la variante `diagnostico` de EKYVRA 1.1.1
como actualización, sin desinstalar la anterior, para conservar el historial.
La corrección del contador solo afecta a Android y funciona con el firmware 1.1.

Para un montaje nuevo, usa un firmware compatible con el protocolo de la app:
el teléfono selecciona el intervalo de BPM y comprueba el acuse de la placa.

1. Abre `EKYVRA/EKYVRA.ino` en el IDE de Arduino. Si partes del repositorio, copia
   `EKYVRA.ino` a una carpeta llamada `EKYVRA` si el IDE lo solicita. Selecciona
   Arduino Uno e instala **Adafruit SSD1306**, **Adafruit GFX** y **Adafruit BusIO**.
2. Comprueba el montaje: sensor en A0, OLED I²C 128×64 en `0x3C`, LED verde en
   D8, amarillo en D9 y rojo en D10. HC-05 TX → D2; D3 → divisor de tensión
   → HC-05 RX. Masa común. El sketch del repositorio usa **9600 baudios**;
   comprueba que `BT_BAUD` coincida con la UART del módulo antes de cargarlo.
3. Instala la APK en el teléfono. Empareja el HC-05 en los ajustes de
   Bluetooth y concede los permisos al abrir la app. Elige el módulo y pulsa **Conectar**.
4. En **Configurar**, introduce edad, peso en kg, altura en cm y sexo. La condición
   declarada es opcional. Para menores de dos años usa meses cumplidos. Pulsa **Aplicar**.
   Sin perfil, **Reset** usa la referencia adulta predeterminada de 60–100 BPM.
5. Comprueba que aparece **Rango confirmado · Onda activada**. Si falta la confirmación
   o aparece **Onda no disponible**, la app bloquea el inicio de la toma. Verifica
   la versión del firmware, el enlace y la velocidad; usa **Reintentar sincronización**
   cuando la placa esté libre. El botón **Tomar muestra** espera la confirmación.
6. Apoya el dedo en el sensor antes de pulsar **Tomar muestra**. Mantenlo quieto
   durante **Calibrando** (5 s) y **Midiendo** (30 s), hasta recibir el resultado.
   La barra corresponde a los 30 s de toma. Al girar el teléfono o interrumpirse
   los lotes de onda, el contador continúa. Si el enlace se desconecta, se cancela la toma.
   Por defecto los BPM aparecen al final. Para ver lecturas provisionales en el móvil,
   marca **Mostrar BPM parciales** antes de empezar. La OLED de 1.1 muestra solo el valor final.
7. Compara BPM y estado final en ambas pantallas. El LED indica bajo (amarillo),
   normal (verde) o alto (rojo). Si no se contó ningún latido, se indica **Sin señal**,
   se encienden los tres LED durante 2 s y no se guarda un pulso de cero.
8. Pulsa **Guardar medición** antes de comenzar otra. Cambia el perfil y comprueba
   que la entrada anterior conserva su referencia. El historial conserva las últimas
   15 mediciones guardadas en este dispositivo, incluso después de cerrar y volver
   a abrir la app. La más reciente aparece arriba. Al guardar la número 16 se elimina
   la primera, con independencia del perfil. **Reset** solo restablece el perfil.
   Los resultados pendientes de guardar se pierden al cerrar la aplicación.

## Reglas y responsabilidades

| Componente | Función |
|---|---|
| Android · `model/` | `Configuracion`, `RangoFrecuenciaCardiaca`, `ClasificadorCondicionFisica`, IMC, estados e historial. |
| Android · `controller/` | Conexión, sincronización, perfil de cada medición y comprobación del resultado. |
| Android · `view/` | Pestañas, gráfica `OndaView`, resultado e historial. |
| Android · `data/HistorialLocal` | Guarda fecha, BPM, latidos, estado y límites originales. El historial queda fuera de las copias de seguridad y de la transferencia entre dispositivos. |
| Android · `protocol/` y `bluetooth/` | Comandos, eventos, Bluetooth clásico SPP y UART sobre BLE. |
| Arduino · `EKYVRA.ino` | Lectura A0, filtro de mediana de 3 muestras y media móvil, detección de flancos, conteo, OLED, LED y telemetría. |

Las tablas proceden de *Frecuencia cardíaca: valores y factores*, secciones 1, 2, 3 y 7.
Se usan meses cumplidos, con cambio de fila al alcanzar la edad inicial de la siguiente.
Los dos extremos del rango de BPM son inclusivos. Por ejemplo, 102 BPM está dentro
de 67–103 a los 10 años y por encima de 60–100 a partir de los 18.

El IMC se calcula como kg/m², redondeado a un decimal. Solo se aplican las categorías
adultas (cortes 18,5 / 25 / 30) a partir de 18 años. La condición física estimada es una
comparación orientativa para adultos con perfil y valores cubiertos por la tabla.
Se muestra aparte de la declarada. Ninguna modifica los límites de BPM. En los
solapamientos de la guía se mantiene la convención del proyecto: 65 años pertenece a
56–65, el último grupo empieza a los 66 y 84 BPM en mujeres de ese grupo entra en «Baja».

Consulta [Cómo interpreta EKYVRA los BPM y la condición física](docs/Tablas-y-condicion-fisica.md)
para ver las tablas completas y ejemplos de perfiles con el mismo pulso.

## Diagnóstico oculto en EKYVRA

En la variante `diagnostico`, pulsa **Conectar** una vez. La prueba se inicia
sola y registra los eventos aunque el panel esté oculto. Mantén pulsado el
título **EKYVRA** para abrir **Diagnóstico**. Vuelve a mantener pulsado el
título, usa **Atrás** o selecciona otra pestaña para ocultarlo de nuevo.
Al terminar, **Copiar registro** incluye el resumen
de las modalidades probadas, los UUID activos y los últimos 120 eventos.

En BLE se espera a la suscripción y se consulta `Q`. Para FFE0 con recepción
en FFE1 se prueban las escrituras anunciadas en FFE1 y, si existe y permite
escritura, FFE2. Se prueban en orden con y sin respuesta GATT, hasta recibir
un `param` válido o agotar las opciones (5 s por consulta). Una escritura local
correcta solo confirma el paso por Bluetooth. Tras `Q`, el móvil aplica el
perfil, exige el acuse correspondiente y espera `onda` con estado `on` antes
de habilitar la medición. Las consultas manuales `Q` y `S` son independientes.

## Protocolo de enlace

Una línea por mensaje, terminada en `\n`. Android reenvía el rango al conectar, al
recibir `ready` tras un reinicio y al aplicar el perfil. Si no hay perfil, envía `reset`.
El perfil permanece en la memoria de la app. Si se interrumpe la medición, se descarta
la toma incompleta. El firmware rechaza cambios de rango mientras mide.

Ejemplo de intercambio para un perfil de 10 años (se omiten lotes intermedios):

```text
Android → {"cmd":"perfil","bpmMin":67,"bpmMax":103,"menor":1}
Arduino → {"evento":"param","bpmMin":67,"bpmMax":103,"menor":1}
Android → {"cmd":"onda","on":1}
Arduino → {"evento":"onda","estado":"on"}
Android → R
Arduino → {"evento":"inicio","estado":"calibrando"}
Arduino → {"e":"o","t":410,"v":[510,515,528,520,512]}
Arduino → {"evento":"resultado","bpm":102,"latidos":51,"estado":"Normal","bpmMin":67,"bpmMax":103,"menor":1}
```

- `Q` consulta el intervalo; `S` consulta el estado; `{"cmd":"reset"}` restaura
  60–100 y `menor:0`. El acuse `param` debe coincidir en los tres campos.
- El móvil espera cada respuesta antes del siguiente comando de sincronización porque
  `SoftwareSerial` bloquea la recepción mientras transmite. Los comandos compactos
  caben en el búfer de 64 bytes. Se rechazan perfiles parciales, invertidos o duplicados.
- La señal calibra 5 s (2 s de asentamiento y 3 ventanas de 1 s por mediana) y usa
  umbrales adaptativos acotados del 65 % y 35 % de la amplitud, independientes
  de los límites de BPM. Se transmite una de cada tres lecturas filtradas, en lotes de
  hasta cinco puntos ADC (0–1023). `t` es el instante del último punto en ms desde
  el inicio de la toma. `{"cmd":"onda","on":0}` detiene esos lotes, no el sensor.
- Tras `R`, Android espera `inicio` hasta 8 s. Desde ese acuse, usa un reloj monotónico
  para separar la calibración de la toma y ajusta el tiempo con `t` o con `restantes`
  del firmware anterior. Los paquetes atrasados no hacen retroceder la cuenta.
  A los 0 s indica **Esperando resultado**. Si pasan 43 s desde `inicio` (5 + 30 + 8
  de margen) sin `resultado`, descarta la toma y vuelve a sincronizar.
- El firmware 1.1 envía la onda y el resultado final automáticamente. Con los parciales
  activados, Android pide `S` tras un lote reciente, como máximo una vez cada 5 s
  y hasta 2 s antes del final. Si falta una respuesta, deja de preguntar en esa toma.
  Las consultas añaden trabajo a `SoftwareSerial` y pueden interrumpir brevemente
  el muestreo. Con BLE 05, Android aprovecha los mensajes `muestra` que ya envía
  la placa. Ningún valor provisional se clasifica ni se guarda.
- El resultado de 30 s es `latidos × 2`. La aplicación comprueba que coincidan
  conteo, BPM, clasificación y rango antes de permitir el guardado.

## Compilar y probar en el PC

Abre en Android Studio la raíz que contiene `settings.gradle`. Usa JDK 17+, SDK
37.0 y Build Tools 36.0.0. En Windows:

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug
.\gradlew.bat testDiagnosticoUnitTest assembleDiagnostico
```

- APK de depuración: `app/build/outputs/apk/debug/app-debug.apk`.
- APK con Diagnóstico oculto: `app/build/outputs/apk/diagnostico/app-diagnostico.apk`.
  Actualiza las instalaciones BLE 04 y 05 con la misma firma. El historial
  persistente está disponible desde BLE 05.
- Informe: `app/build/reports/tests/testDebugUnitTest/index.html`.
- `app/src/test/` contiene las pruebas JUnit y el enlace en memoria. Las dependencias
  `testImplementation` solo se usan en el PC. El APK utiliza `Hc05BluetoothService`.

Para verificar el sketch sin cargarlo en una placa, desde la carpeta que contiene
el subdirectorio `EKYVRA` con el sketch y las librerías instaladas:

```text
arduino-cli compile --fqbn arduino:avr:uno EKYVRA
```

Para ejecutar las pruebas de firmware desde la raíz del repositorio en Windows
con un compilador C++ de escritorio:

```powershell
g++ -std=c++14 -Itests/firmware/dobles tests/firmware/medicion.cpp -o "$env:TEMP\ekyvra-test.exe"
& "$env:TEMP\ekyvra-test.exe"
```

Solo este ejecutable de PC proporciona reloj, ADC, OLED y puerto serie de prueba.
El sketch no incluye `tests/firmware/`. Las pruebas comprueban la lógica; la calidad
de la señal y la fluidez del enlace se verifican con el montaje real.
