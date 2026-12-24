package com.ekyvra.app.bluetooth;

import com.ekyvra.app.protocol.Comando;

import java.util.Collections;
import java.util.List;

/**
 * Puerto serie Bluetooth visto desde la app.
 *
 * Interfaz (patron Dependency Inversion): los controladores dependen de esta
 * abstraccion, no de la implementacion concreta, de modo que se puede sustituir
 * por un doble de prueba en las unit tests.
 */
public interface BluetoothService {

    /** Avisos de conexion y de cada linea recibida del Arduino. */
    interface Observador {
        /** true cuando el enlace esta arriba; false al perderlo, con el motivo. */
        void onConexionCambiada(boolean conectado, String detalle);

        /** Una linea completa terminada en \n (JSON o comando suelto). */
        void onLineaRecibida(String linea);

        /** GATT rechazó la consulta Q; el enlace sigue abierto para otra modalidad. */
        default void onConsultaRechazada(String detalle) { }
    }

    boolean conectado();

    /** Alternativas anunciadas por el puerto BLE actual. SPP no necesita selección. */
    default List<String> rutasBle() { return Collections.emptyList(); }

    default boolean seleccionarRutaBle(int indice) { return false; }

    /** Abre el socket en un hilo propio; el resultado llega por observador. */
    void conectar(String direccion);

    /** Cierra el enlace (seguro llamar varias veces). */
    void desconectar();

    /** Envia un comando al Arduino; si no hay enlace, lo avisa por observador. */
    void enviar(Comando comando);

    /** Dispositivos ya emparejados con el telefono (HC-05 normalmente). */
    List<Dispositivo> dispositivosEmparejados();

    void agregarObservador(Observador observador);

    void eliminarObservador(Observador observador);
}
