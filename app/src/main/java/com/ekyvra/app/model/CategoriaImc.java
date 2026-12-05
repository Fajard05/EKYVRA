package com.ekyvra.app.model;

/**
 * Categoria de IMC con los limites de la Seccion 7 de la guia clinica:
 * 18.5 / 25 / 30, los mismos que la tabla IMC_LIMITE de EKYVRA.ino.
 */
public enum CategoriaImc {

    BAJO_PESO("Bajo peso"),
    NORMOPESO("Normopeso"),
    SOBREPESO("Sobrepeso"),
    OBESIDAD("Obesidad");

    private final String etiqueta;

    CategoriaImc(String etiqueta) {
        this.etiqueta = etiqueta;
    }

    /** Clasifica un IMC ya redondeado a 1 decimal (mismos limites que el .ino). */
    public static CategoriaImc de(double imc) {
        if (imc < Configuracion.IMC_LIMITE_BAJO_PESO) {
            return BAJO_PESO;
        }
        if (imc < Configuracion.IMC_LIMITE_SOBREPESO) {
            return NORMOPESO;
        }
        if (imc < Configuracion.IMC_LIMITE_OBESIDAD) {
            return SOBREPESO;
        }
        return OBESIDAD;
    }

    /** Texto para la interfaz. */
    public String getEtiqueta() {
        return etiqueta;
    }
}
