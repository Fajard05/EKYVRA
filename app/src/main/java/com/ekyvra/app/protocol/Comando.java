package com.ekyvra.app.protocol;

/**
 * Comando que la app envia al Arduino (patron Command).
 *
 * Cada accion del usuario se convierte en un objeto con un unico metodo,
 * {@link #aCadena()}: la logica de montaje queda encapsulada y el resto de la
 * app solo decide *que* enviar, no *como* se serializa.
 */
public interface Comando {

    /** Linea de texto terminada en \n que espera el Arduino. */
    String aCadena();
}
