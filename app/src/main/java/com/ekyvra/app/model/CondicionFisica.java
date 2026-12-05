package com.ekyvra.app.model;

/**
 * Condicion fisica que declara el usuario.
 *
 * Los 6 niveles y su orden coinciden exactamente con la tabla FC_FIT de
 * EKYVRA.ino: 0 = Excelente ... 5 = Baja condicion. Es un registro declarado,
 * NO un diagnostico (igual que en el firmware).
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

    /** Valor de "fit" en el JSON (0..5), el que espera el Arduino. */
    public int getNivel() {
        return nivel;
    }

    /** Texto para la interfaz. */
    public String getEtiqueta() {
        return etiqueta;
    }
}
