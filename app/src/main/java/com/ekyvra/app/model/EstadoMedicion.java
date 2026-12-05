package com.ekyvra.app.model;

/**
 * Clasificacion clinica de una medicion.
 *
 * Los textos que llegan desde el Arduino ("Normal", "Bradicardia",
 * "Taquicardia", "Bajo/Alto para la edad", "Sin senal") se traducen aqui con
 * {@link #desdeArduino(String)}: el modelo no depende de los literales del
 * dispositivo, solo de este enum
 * (patron Value Object + traduccion en la frontera del protocolo).
 */
public enum EstadoMedicion {

    EN_PROCESO("En proceso", "Medicion en curso: todavia no hay resultado"),

    NORMAL("Normal", "Sin afectacion: el ritmo quedo dentro del rango normal"),

    BRADICARDIA("Bradicardia", "Corazon lento: por debajo del umbral bajo"),

    TAQUICARDIA("Taquicardia", "Corazon acelerado: por encima del umbral alto"),

    BAJO_EDAD("Bajo para la edad",
            "Por debajo del rango normal para la edad declarada"),

    ALTO_EDAD("Alto para la edad",
            "Por encima del rango normal para la edad declarada"),

    SIN_SENAL("Sin senal", "Sin datos: el sensor no detecto latidos en los 30 s");

    private final String etiqueta;
    private final String efecto;

    EstadoMedicion(String etiqueta, String efecto) {
        this.etiqueta = etiqueta;
        this.efecto = efecto;
    }

    /** Texto corto para la interfaz. */
    public String getEtiqueta() {
        return etiqueta;
    }

    /** Como afecto al usuario esta medicion (texto del historico). */
    public String getEfecto() {
        return efecto;
    }

    /** Convierte el literal que manda el Arduino. Devuelve null si no se reconoce. */
    public static EstadoMedicion desdeArduino(String texto) {
        if (texto == null) {
            return null;
        }
        switch (texto.trim().toLowerCase()) {
            case "normal":
                return NORMAL;
            case "bradicardia":
                return BRADICARDIA;
            case "taquicardia":
                return TAQUICARDIA;
            case "sin senal":
            case "sin señal":
                return SIN_SENAL;
            case "bajo para la edad":
                return BAJO_EDAD;
            case "alto para la edad":
                return ALTO_EDAD;
            case "calibrando":
                return EN_PROCESO;
            default:
                return null;
        }
    }
}
