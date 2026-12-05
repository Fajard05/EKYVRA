package com.ekyvra.app.controller;

import com.ekyvra.app.bluetooth.BluetoothService;
import com.ekyvra.app.bluetooth.Dispositivo;
import com.ekyvra.app.protocol.Comando;

import java.util.ArrayList;
import java.util.List;

/**
 * Controlador de la conexion Bluetooth (capa Controller del patron MVC).
 *
 * Traduce las operaciones de la vista (conectar, desconectar, enviar) en
 * llamadas al servicio y reparte los avisos de estado hacia la interfaz.
 * No conoce ni la Activity ni los widgets: solo su interfaz {@link Observador}.
 */
public final class ControladorConexion implements BluetoothService.Observador {

    /** Lo que la vista debe pintar cuando cambia el enlace. */
    public interface Observador {
        void onEstadoConexion(String texto, boolean conectado);
    }

    private final BluetoothService servicio;
    private final List<Observador> observadores = new ArrayList<>();

    public ControladorConexion(BluetoothService servicio) {
        this.servicio = servicio;
        servicio.agregarObservador(this);
    }

    public List<Dispositivo> dispositivosEmparejados() {
        return servicio.dispositivosEmparejados();
    }

    public void conectar(String direccion) {
        servicio.conectar(direccion);
    }

    public void desconectar() {
        servicio.desconectar();
    }

    public boolean conectado() {
        return servicio.conectado();
    }

    /** Envio generico (lo usan los demas controladores). */
    public void enviar(Comando comando) {
        servicio.enviar(comando);
    }

    /** Permite a otros controladores escuchar el enlace sin depender del servicio. */
    public BluetoothService servicio() {
        return servicio;
    }

    public void agregarObservador(Observador observador) {
        if (observador != null && !observadores.contains(observador)) {
            observadores.add(observador);
        }
    }

    public void eliminarObservador(Observador observador) {
        observadores.remove(observador);
    }

    @Override
    public void onConexionCambiada(boolean conectado, String detalle) {
        for (Observador observador : new ArrayList<>(observadores)) {
            observador.onEstadoConexion(detalle, conectado);
        }
    }

    @Override
    public void onLineaRecibida(String linea) {
        // Las lineas las consumen ControladorMedicion y ControladorConfiguracion,
        // que se suscriben solos al mismo servicio (patron Observer con varios
        // suscriptores): aqui no hacemos nada para no duplicar el trabajo.
    }
}
