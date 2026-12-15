package com.ekyvra.app.model;

/**
 * Escala local de condición física declarada o estimada según la guía.
 */
public enum CondicionFisica {

    EXCELENTE(0, "Excelente"),
    MUY_BUENA(1, "Muy buena"),
    BUENA(2, "Buena"),
    PROMEDIO(3, "Promedio"),
    DEBAJO_PROMEDIO(4, "Por debajo del promedio"),
    BAJA(5, "Baja condicion");

    private final int nivel;
    private final String etiqueta;

    CondicionFisica(int nivel, String etiqueta) {
        this.nivel = nivel;
        this.etiqueta = etiqueta;
    }

    /** Índice en la tabla de referencia. */
    public int getNivel() {
        return nivel;
    }

    /** Texto para la interfaz. */
    public String getEtiqueta() {
        return etiqueta;
    }
}
