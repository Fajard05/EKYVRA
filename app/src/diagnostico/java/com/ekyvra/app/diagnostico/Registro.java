package com.ekyvra.app.diagnostico;

import com.ekyvra.app.protocol.Evento;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;

/** Historial acotado en memoria. Una escritura local no acredita respuesta de la placa. */
final class Registro {
    private final ArrayDeque<String> historial = new ArrayDeque<>();
    private final ArrayDeque<String> pruebas = new ArrayDeque<>();
    private String esperado;
    private long inicio;
    private int rxInicial;
    int tx, rx;
    String respuesta = "Sin consultas";

    void agregar(String texto) {
        if (historial.size() == 120) historial.removeFirst();
        historial.addLast(String.format(Locale.ROOT, "%1$tT.%1$tL  %2$s", new Date(), texto));
    }

    void limpiar() { historial.clear(); }

    // Conservar el resultado aunque las muestras de onda desplacen las líneas iniciales.
    void prueba(String texto) {
        if (texto.startsWith("Opciones BLE:")) pruebas.clear();
        if (texto.startsWith("5 s sin param")) texto += " · RX " + (rx - rxInicial) + " B";
        if (pruebas.size() == 10) pruebas.removeFirst();
        pruebas.addLast(texto);
        agregar(texto);
    }

    String resumenBle() {
        if (pruebas.isEmpty()) return "La prueba se inicia al conectar por BLE.";
        StringBuilder b = new StringBuilder();
        for (String texto : pruebas) b.append(texto).append('\n');
        return b.toString().trim();
    }

    String texto() {
        StringBuilder b = new StringBuilder();
        for (String linea : historial) b.append(linea).append('\n');
        return b.toString();
    }

    void reiniciar() {
        pruebas.clear();
        tx = rx = 0;
        esperado = null;
        respuesta = "Sin consultas";
    }

    boolean pendiente() { return esperado != null; }

    void enviar(String comando, long ahora) {
        agregar("TX solicitado: " + comando + "\\n");
        if ("S".equals(comando)) esperado = "estado";
        else if ("Q".equals(comando)) esperado = "param";
        else if ("R".equals(comando)) esperado = "inicio";
        else if (comando.contains("\"onda\"")) esperado = "onda";
        else esperado = "param";
        respuesta = "Esperando «" + esperado + "»…";
        inicio = ahora;
        rxInicial = rx;
    }

    void cancelar() {
        if (pendiente()) respuesta = "Consulta interrumpida: " + esperado;
        esperado = null;
    }

    void rechazar(String motivo) {
        esperado = null;
        respuesta = motivo;
        agregar(motivo);
    }

    void vencer() {
        if (!pendiente()) return;
        respuesta = "5 s sin «" + esperado + "» · " + (rx - rxInicial) + " bytes recibidos";
        agregar(respuesta);
        esperado = null;
    }

    void recibir(byte[] datos) {
        rx += datos.length;
        StringBuilder b = new StringBuilder("RX: ");
        for (byte valor : datos) {
            int c = valor & 255;
            if (c == 10) b.append("\\n");
            else if (c == 13) b.append("\\r");
            else if (c >= 32 && c < 127) b.append((char)c);
            else b.append(String.format(Locale.ROOT, "\\x%02X", c));
        }
        agregar(b.toString());
    }

    void linea(String texto, long ahora) {
        try {
            JSONObject j = new JSONObject(texto);
            String tipo = j.optString("evento");
            if (Evento.parse(texto) == null) {
                agregar("Evento no reconocido o inválido: " + texto);
                return;
            }
            if ("error".equals(tipo) || tipo.equals(esperado)) {
                respuesta = "Recibido «" + tipo + "»";
                if (pendiente()) respuesta += " en " + (ahora - inicio) + " ms";
                esperado = null;
                agregar(respuesta + ": " + texto);
            }
        } catch (JSONException e) {
            agregar("JSON inválido o incompleto: " + texto);
        }
    }
}
