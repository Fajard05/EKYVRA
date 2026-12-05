package com.ekyvra.app.model;

/**
 * Sexo declarado en la configuracion.
 *
 * El codigo es el literal que viaja en el JSON y lo que entiende el Arduino
 * (ver buscarSexo() en EKYVRA.ino): acepta "m"/"f" o 0/1.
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

    /** Literal corto que se envia al modulo Bluetooth. */
    public String getCodigo() {
        return codigo;
    }

    /** Texto para la interfaz. */
    public String getEtiqueta() {
        return etiqueta;
    }
}
