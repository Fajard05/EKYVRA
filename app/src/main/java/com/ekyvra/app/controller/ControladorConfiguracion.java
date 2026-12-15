package com.ekyvra.app.controller;

import com.ekyvra.app.bluetooth.BluetoothService;
import com.ekyvra.app.model.Configuracion;
import com.ekyvra.app.protocol.Comandos;
import com.ekyvra.app.protocol.Evento;

import java.util.ArrayList;
import java.util.List;

/** Android conserva el perfil. El acuse solo verifica que la placa usa los mismos límites. */
public final class ControladorConfiguracion implements BluetoothService.Observador {
    public interface Observador {
        void onConfiguracionActualizada(Configuracion configuracion);
        void onMensaje(String mensaje);
    }

    private enum Estado { SIN_CONFIRMAR, ESPERANDO_PARAM, ESPERANDO_ONDA, LISTO }
    private Estado estado = Estado.SIN_CONFIRMAR;
    private final BluetoothService servicio;
    private final List<Observador> observadores = new ArrayList<>();
    private Configuracion configuracion = Configuracion.predeterminada();

    public ControladorConfiguracion(BluetoothService servicio) {
        this.servicio = servicio;
        servicio.agregarObservador(this);
    }

    public Configuracion getConfiguracion() { return configuracion; }
    public boolean confirmada() { return estado == Estado.LISTO && servicio.conectado(); }

    public void aplicarPerfil(Configuracion nueva) {
        configuracion = nueva;
        sincronizar();
        if (!servicio.conectado()) avisar("Perfil local. Se enviará el rango al conectar.");
    }

    public void restablecerPredeterminado() {
        aplicarPerfil(Configuracion.predeterminada());
    }

    public void sincronizar() {
        if (servicio.conectado()) {
            estado = Estado.ESPERANDO_PARAM;
            servicio.enviar(configuracion.esPredeterminado()
                    ? Comandos.restablecerPredeterminado() : Comandos.guardarPerfil(configuracion));
        } else {
            estado = Estado.SIN_CONFIRMAR;
        }
        avisarConfiguracion();
    }

    @Override
    public void onConexionCambiada(boolean conectado, String detalle) {
        sincronizar();
    }

    @Override
    public void onLineaRecibida(String linea) {
        Evento evento = Evento.parse(linea);
        if (evento == null || !servicio.conectado()) return;
        switch (evento.getTipo()) {
            case READY:
                sincronizar();
                break;
            case PARAM:
                if (!evento.coincideCon(configuracion)) {
                    estado = Estado.SIN_CONFIRMAR;
                    avisar("Rango no confirmado. Revisa el firmware y vuelve a aplicar el perfil.");
                } else {
                    // SoftwareSerial no puede recibir otro comando mientras escribe el acuse.
                    estado = Estado.ESPERANDO_ONDA;
                    servicio.enviar(Comandos.activarOnda(true));
                }
                avisarConfiguracion();
                break;
            case ONDA:
                if (estado == Estado.ESPERANDO_ONDA) {
                    estado = Estado.LISTO;
                    avisarConfiguracion();
                }
                break;
            case ERROR:
                estado = Estado.SIN_CONFIRMAR;
                avisarConfiguracion();
                break;
            default:
                break;
        }
    }

    public void agregarObservador(Observador observador) {
        if (!observadores.contains(observador)) observadores.add(observador);
    }

    public void eliminarObservador(Observador observador) {
        observadores.remove(observador);
    }

    private void avisarConfiguracion() {
        for (Observador o : observadores) o.onConfiguracionActualizada(configuracion);
    }

    private void avisar(String mensaje) {
        for (Observador o : observadores) o.onMensaje(mensaje);
    }
}
