package com.ekyvra.app.controller;

import com.ekyvra.app.bluetooth.BluetoothService;
import com.ekyvra.app.model.Configuracion;
import com.ekyvra.app.model.CondicionFisica;
import com.ekyvra.app.model.Sexo;
import com.ekyvra.app.protocol.Comandos;
import com.ekyvra.app.protocol.Evento;

import java.util.ArrayList;
import java.util.List;

/**
 * Controlador de la pestana "Configurar" (perfil completo + boton Reset).
 *
 * Regla acordada: mientras la configuracion esta en "Predeterminado" la app NO
 * envia el perfil al dispositivo; el Arduino arranca con sus valores de fabrica
 * (PRED_* en el .ino). Solo se envia cuando el usuario pulsa "Aplicar"
 * ({"cmd":"perfil",...} con el IMC ya calculado por el modelo) o "Reset"
 * ({"cmd":"reset"}). Los comandos de sincronizacion ("Q", onda) si se mandan
 * siempre porque no alteran el perfil.
 *
 * Sincronizacion: al conectar (y cada vez que el Arduino avisa "ready" tras un
 * reinicio) se le pregunta el perfil con "Q"; su acuse "param" reajusta la
 * configuracion de la app y avisa al usuario de que el dispositivo recibio los
 * datos. Asi ninguno de los dos lados se queda con una vision antigua.
 */
public final class ControladorConfiguracion implements BluetoothService.Observador {

    /** Lo que la vista pinta en la etiqueta de estado. */
    public interface Observador {
        void onConfiguracionActualizada(Configuracion configuracion);

        void onMensaje(String mensaje);
    }

    private final BluetoothService servicio;
    private final List<Observador> observadores = new ArrayList<>();

    private Configuracion configuracion = Configuracion.predeterminada();

    public ControladorConfiguracion(BluetoothService servicio) {
        this.servicio = servicio;
        servicio.agregarObservador(this);
    }

    public Configuracion getConfiguracion() {
        return configuracion;
    }

    /**
     * "Aplicar": valida el perfil completo en el modelo y lo manda al Arduino
     * con el IMC ya calculado. El aviso definitivo llega con el acuse "param"
     * ({@link #onLineaRecibida(String)}), que notifica la recepcion real.
     *
     * @throws IllegalArgumentException con el motivo si algun dato esta fuera
     *         de rango (edad, peso, altura o IMC resultante)
     */
    public void aplicarPerfil(int edad, double peso, double altura,
                              Sexo sexo, CondicionFisica condicion) {
        Configuracion nueva = configuracion.conPerfil(edad, peso, altura, sexo, condicion);
        configuracion = nueva;
        boolean hayEnlace = servicio.conectado();
        servicio.enviar(Comandos.guardarPerfil(nueva));
        avisarConfiguracion();
        avisar(hayEnlace
                ? "Perfil enviado al Arduino, esperando el acuse"
                : "Sin conexion: perfil guardado solo en la app");
    }

    /** "Reset": vuelve a Predeterminado en la app y lo pide al Arduino. */
    public void restablecerPredeterminado() {
        configuracion = configuracion.predeterminadaDeNuevo();
        boolean hayEnlace = servicio.conectado();
        servicio.enviar(Comandos.restablecerPredeterminado());
        avisarConfiguracion();
        avisar(hayEnlace
                ? "Reset enviado al Arduino, esperando el acuse"
                : "Sin conexion: Reset guardado solo en la app");
    }

    public void agregarObservador(Observador observador) {
        if (observador != null && !observadores.contains(observador)) {
            observadores.add(observador);
        }
    }

    public void eliminarObservador(Observador observador) {
        observadores.remove(observador);
    }

    // ---------------------------------------------------------------
    //  BluetoothService.Observador (sincronizacion + acuse del Arduino)
    // ---------------------------------------------------------------

    @Override
    public void onConexionCambiada(boolean conectado, String detalle) {
        if (conectado) {
            // El Arduino es quien manda: al conectar se le pregunta su perfil
            // ("Q") y su acuse "param" deja a la app reflejando el estado real.
            servicio.enviar(Comandos.consultarPerfil());
        }
        // sin conexion: la configuracion sobrevive a los reinicios del enlace
    }

    @Override
    public void onLineaRecibida(String linea) {
        Evento evento = Evento.parse(linea);
        if (evento == null) {
            return;
        }
        if (evento.getTipo() == Evento.Tipo.READY) {
            // El Arduino se ha (re)iniciado: su RAM ha vuelto a Predeterminado.
            // Se vuelve a preguntar para no quedarnos con un perfil obsoleto.
            servicio.enviar(Comandos.consultarPerfil());
            return;
        }
        if (evento.getTipo() != Evento.Tipo.PARAM) {
            return;
        }
        // El Arduino responde con la edad realmente aplicada: 0 = Predeterminado.
        int edad = evento.getEdad();
        int alto = evento.getTaquicardia() > 0 ? evento.getTaquicardia()
                : configuracion.getUmbralAlto();

        if (edad == Configuracion.EDAD_PREDETERMINADA) {
            configuracion = Configuracion.predeterminada().conUmbrales(
                    Configuracion.UMBRAL_BAJO_PREDETERMINADO, alto);
        } else if (edad >= Configuracion.EDAD_MINIMA
                && edad <= Configuracion.EDAD_MAXIMA) {
            configuracion = configuracion.conEdad(edad)
                    .conUmbrales(configuracion.getUmbralBajo(), alto);
        } else {
            configuracion = configuracion.conUmbrales(configuracion.getUmbralBajo(), alto);
        }
        avisarConfiguracion();
        // Paso 4 del flujo: notifica que el Arduino recibio (o confirmo) los datos
        avisar("Arduino confirmo la recepcion (" + configuracion.getEtiqueta() + ")");
    }

    private void avisarConfiguracion() {
        for (Observador observador : new ArrayList<>(observadores)) {
            observador.onConfiguracionActualizada(configuracion);
        }
    }

    private void avisar(String mensaje) {
        for (Observador observador : new ArrayList<>(observadores)) {
            observador.onMensaje(mensaje);
        }
    }
}
