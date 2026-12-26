# Cómo interpreta EKYVRA los BPM y la condición física

**¿Por qué aparece «Normal» al elegir «Excelente»?** La pantalla muestra dos
comparaciones distintas. «Normal» indica que el pulso está dentro del rango de
referencia por edad. «Excelente» puede ser la condición que eligió la persona
o la que estima otra tabla a partir del pulso medido, la edad y el sexo.

## Ejemplo: un hombre de 20 años que eligió «Excelente»

| Latidos en 30 s | BPM | Estado según el rango de edad | Condición estimada |
|---:|---:|---|---|
| 25 | 50 | Bradicardia | Sin estimación |
| 29 | 58 | Bradicardia | Excelente |
| 30 | 60 | Normal | Excelente |
| 36 | 72 | Normal | Promedio |

En las cuatro tomas, la condición **declarada** sigue siendo «Excelente».
Cambiar esa selección no modifica el conteo ni los límites. Con los mismos
72 BPM, una mujer de 20 años obtiene «Normal» y una estimación de «Buena».

Las etiquetas son orientativas. Algunas personas entrenadas tienen un pulso
en reposo inferior a 60 BPM. Una sola lectura no permite diagnosticar una
enfermedad ni determinar el nivel de entrenamiento de la persona.

## 1. Pulso medido y rango en reposo

Arduino cuenta los latidos durante 30 segundos y multiplica el resultado por
dos. Android elige el rango con la edad en meses cumplidos y envía el límite
inferior, el superior y si la persona es menor de edad. Cada límite se incluye
en el intervalo. El perfil predeterminado usa la referencia adulta.

| Edad | Referencia de la app (BPM) |
|---|---:|
| 0–2 meses | 123–164 |
| 3–5 meses | 120–159 |
| 6–8 meses | 114–152 |
| 9–11 meses | 109–145 |
| 12–17 meses | 103–140 |
| 18–23 meses | 98–135 |
| 2 años | 92–128 |
| 3 años | 86–123 |
| 4–5 años | 81–117 |
| 6–7 años | 74–111 |
| 8–11 años | 67–103 |
| 12–14 años | 62–96 |
| 15–17 años | 58–92 |
| Desde los 18 años | 60–100 |

En adultos, la app etiqueta los valores positivos inferiores al mínimo como
«Bradicardia» y los superiores al máximo como «Taquicardia». En menores usa
«Bajo para la edad» y «Alto para la edad». Si no se cuentan latidos, indica
«Sin señal» y no permite guardar la toma.

Por ejemplo, **102 BPM** está dentro de 67–103 a los 10 años y supera los
100 BPM del límite adulto. El mismo pulso se etiqueta como «Normal» en el
primer caso y «Taquicardia» en el segundo.

## 2. Condición física estimada

En un perfil adulto personalizado, Android busca la fila por edad y sexo.
Cada columna contiene el **mínimo de BPM** de esa categoría. Dentro de la
fila se elige el número más alto que sea menor o igual al pulso medido.
Por ejemplo, para hombres de 18–25 años, «Excelente» abarca 56–61 BPM y
«Muy buena» abarca 62–65 BPM.
El último nivel de cada fila incluye todos los valores desde su mínimo.

| Sexo | Años | Excelente | Muy buena | Buena | Promedio | Por debajo del promedio | Baja |
|---|---|---:|---:|---:|---:|---:|---:|
| Hombre | 18–25 | 56 | 62 | 66 | 70 | 74 | 82 |
| Hombre | 26–35 | 55 | 62 | 66 | 71 | 75 | 82 |
| Hombre | 36–45 | 57 | 63 | 67 | 71 | 76 | 83 |
| Hombre | 46–55 | 58 | 64 | 68 | 72 | 77 | 84 |
| Hombre | 56–65 | 57 | 62 | 68 | 72 | 76 | 82 |
| Hombre | 66 o más | 56 | 62 | 66 | 70 | 74 | 80 |
| Mujer | 18–25 | 61 | 66 | 70 | 74 | 79 | 85 |
| Mujer | 26–35 | 60 | 65 | 69 | 73 | 77 | 83 |
| Mujer | 36–45 | 60 | 65 | 70 | 74 | 79 | 85 |
| Mujer | 46–55 | 61 | 66 | 70 | 74 | 78 | 84 |
| Mujer | 56–65 | 60 | 65 | 69 | 74 | 78 | 84 |
| Mujer | 66 o más | 60 | 65 | 69 | 73 | 77 | 84 |

Por debajo del primer valor de la fila, la aplicación omite la estimación.
También la omite en menores y en el perfil predeterminado. La escala actual
tiene seis niveles y carece de una categoría específica para atletas.

## 3. Peso, altura e IMC

Android calcula `peso en kg / (altura en metros)²` y redondea a un decimal.
Desde los 18 años muestra la categoría de IMC: bajo peso por debajo de 18,5;
normopeso desde 18,5; sobrepeso desde 25 y obesidad desde 30. Ni el IMC ni
la condición declarada intervienen en las dos tablas anteriores.

Las reglas de esta versión están en
[RangoFrecuenciaCardiaca](../app/src/main/java/com/ekyvra/app/model/RangoFrecuenciaCardiaca.java),
[ClasificadorCondicionFisica](../app/src/main/java/com/ekyvra/app/model/ClasificadorCondicionFisica.java)
y [Configuracion](../app/src/main/java/com/ekyvra/app/model/Configuracion.java).
