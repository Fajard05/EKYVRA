package com.ekyvra.app.bluetooth;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Reúne fragmentos de ambos transportes antes de decodificar UTF-8. */
final class LineasSerie {
    private final byte[] buffer = new byte[1024];
    private int longitud;

    void reiniciar() { longitud = 0; }

    List<String> recibir(byte[] bytes) {
        List<String> lineas = new ArrayList<>();
        for (byte b : bytes) {
            if (b == '\n') {
                if (longitud > 0) {
                    String linea = new String(buffer, 0, longitud, StandardCharsets.UTF_8);
                    // Algunos módulos dejan bytes sueltos antes del objeto. No modificar
                    // el contenido del JSON ni unir tramas sin su terminador.
                    int inicio = linea.indexOf('{');
                    if (inicio > 0 && linea.indexOf('}') == linea.length() - 1
                            && linea.lastIndexOf('[', inicio) < 0) linea = linea.substring(inicio);
                    lineas.add(linea);
                }
                longitud = 0;
            } else if (b != '\r' && longitud >= 0) {
                // Descartar la línea entera hasta el siguiente LF si se supera el límite.
                if (longitud == buffer.length) longitud = -1;
                else buffer[longitud++] = b;
            }
        }
        return lineas;
    }
}
