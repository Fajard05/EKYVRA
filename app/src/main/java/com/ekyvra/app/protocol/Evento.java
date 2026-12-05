package com.ekyvra.app.protocol;

import com.ekyvra.app.model.EstadoMedicion;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Evento recibido desde el Arduino. Objeto inmutable resultado de parsear una
 * linea JSON (patron Factory: {@link #parse(String)} decide el tipo y rellena
 * los campos; la vista/controlador solo leen getters).
 *
 * Lineas soportadas (ver cabecera de EKYVRA.ino):
 *   {"evento":"ready|inicio|param|muestra|onda|resultado|error", ...}
 *   {"e":"o","t":123,"v":[512,520,...]}   lote de la onda (ENVIAR_ONDA = 1)
 */
public final class Evento {

    public enum Tipo {
        READY, INICIO, PARAM, MUESTRA, ONDA, RESULTADO, ERROR, ONDA_MUESTREO, DESCONOCIDO
    }

    private final Tipo tipo;
    private final int bpm;
    private final int latidos;
    private final int restantes;
    private final int edad;
    private final int taquicardia;
    private final long tiempo;
    private final int[] muestras;
    private final EstadoMedicion estado;
    private final String estadoCrudo;
    private final String nivel;     // condicion fisica medida (Seccion 3 del .ino)
    private final String nota;      // aviso del firmware (bradicardia fisiologica)
    private final String imc;       // categoria de IMC + FC esperada (Seccion 7)

    private Evento(Tipo tipo, int bpm, int latidos, int restantes, int edad,
                   int taquicardia, long tiempo, int[] muestras,
                   EstadoMedicion estado, String estadoCrudo,
                   String nivel, String nota, String imc) {
        this.tipo = tipo;
        this.bpm = bpm;
        this.latidos = latidos;
        this.restantes = restantes;
        this.edad = edad;
        this.taquicardia = taquicardia;
        this.tiempo = tiempo;
        this.muestras = muestras;
        this.estado = estado;
        this.estadoCrudo = estadoCrudo;
        this.nivel = nivel;
        this.nota = nota;
        this.imc = imc;
    }

    /**
     * Parsea una linea. Devuelve null si la linea no es JSON valido: el llamante
     * la ignora en silencio (nunca debe tumbar la app por basura del enlace).
     */
    public static Evento parse(String linea) {
        if (linea == null || linea.trim().isEmpty()) {
            return null;
        }
        try {
            JSONObject json = new JSONObject(linea.trim());

            // Lote de onda: {"e":"o","t":...,"v":[...]}
            if (json.has("v")) {
                JSONArray valores = json.getJSONArray("v");
                int[] muestras = new int[valores.length()];
                for (int i = 0; i < muestras.length; i++) {
                    muestras[i] = valores.getInt(i);
                }
                return new Evento(Tipo.ONDA_MUESTREO, 0, 0, 0, 0, 0,
                        json.optLong("t"), muestras, null, "",
                        null, null, null);
            }

            String nombre = json.optString("evento", "");
            Tipo tipo = tipoDe(nombre);
            String estadoCrudo = json.optString("estado", "");
            EstadoMedicion estado = EstadoMedicion.desdeArduino(estadoCrudo);

            // Umbral de taquicardia: lo manda el acuse "param" como
            // "taquicardia" y el resultado como "umbralTaq".
            int umbral = json.optInt("taquicardia", -1);
            if (umbral < 0) {
                umbral = json.optInt("umbralTaq", -1);
            }

            return new Evento(tipo,
                    json.optInt("bpm", 0),
                    json.optInt("latidos", 0),
                    json.optInt("restantes", -1),
                    json.optInt("edad", -1),
                    umbral,
                    0,
                    null,
                    estado,
                    estadoCrudo,
                    texto(json, "nivel"),
                    texto(json, "nota"),
                    texto(json, "imc"));
        } catch (JSONException e) {
            return null;
        }
    }

    /** Lee un campo de texto; null si no existe o viene vacio. */
    private static String texto(JSONObject json, String clave) {
        if (!json.has(clave)) {
            return null;
        }
        String valor = json.optString(clave, "");
        return valor.isEmpty() ? null : valor;
    }

    private static Tipo tipoDe(String nombre) {
        switch (nombre) {
            case "ready":
                return Tipo.READY;
            case "inicio":
                return Tipo.INICIO;
            case "param":
                return Tipo.PARAM;
            case "muestra":
                return Tipo.MUESTRA;
            case "onda":
                return Tipo.ONDA;
            case "resultado":
                return Tipo.RESULTADO;
            case "error":
                return Tipo.ERROR;
            default:
                return Tipo.DESCONOCIDO;
        }
    }

    public Tipo getTipo() {
        return tipo;
    }

    public int getBpm() {
        return bpm;
    }

    public int getLatidos() {
        return latidos;
    }

    /** Segundos restantes de la prueba; -1 si la linea no lo trae. */
    public int getRestantes() {
        return restantes;
    }

    /** Edad devuelta por el acuse "param"; -1 si no viene. */
    public int getEdad() {
        return edad;
    }

    /** Umbral de taquicardia que el Arduino declara al responder "param". */
    public int getTaquicardia() {
        return taquicardia;
    }

    public long getTiempo() {
        return tiempo;
    }

    public int[] getMuestras() {
        return (muestras == null) ? null : muestras.clone();
    }

    public EstadoMedicion getEstado() {
        return estado;
    }

    public String getEstadoCrudo() {
        return estadoCrudo;
    }

    /** Nivel de condicion fisica que calcula el firmware; null si no aplica. */
    public String getNivel() {
        return nivel;
    }

    /** Aviso extra del firmware (p. ej. bradicardia fisiologica); null si no hay. */
    public String getNota() {
        return nota;
    }

    /** Categoria de IMC con la FC esperada; null si no aplica. */
    public String getImc() {
        return imc;
    }

    public boolean esOndaDisponible() {
        return "on".equals(estadoCrudo);
    }
}
