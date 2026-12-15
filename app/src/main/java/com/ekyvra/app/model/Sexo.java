package com.ekyvra.app.model;

/**
 * Sexo declarado en la configuracion.
 *
 * Se usa localmente en la tabla de condición física.
 */
public enum Sexo {

    HOMBRE("m", "Masculino"),
    MUJER("f", "Femenino");

    private final String codigo;
    private final String etiqueta;

    Sexo(String codigo, String etiqueta) {
        this.codigo = codigo;
        this.etiqueta = etiqueta;
    }

    /** Literal corto del perfil. */
    public String getCodigo() {
        return codigo;
    }

    /** Texto para la interfaz. */
    public String getEtiqueta() {
        return etiqueta;
    }
}
