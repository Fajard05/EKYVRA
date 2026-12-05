package com.ekyvra.app.controller;

import com.ekyvra.app.bluetooth.BluetoothService;
import com.ekyvra.app.model.Configuracion;
import com.ekyvra.app.model.EstadoMedicion;
import com.ekyvra.app.model.HistorialFifo;
import com.ekyvra.app.model.Medicion;
import com.ekyvra.app.protocol.Comandos;
import com.ekyvra.app.protocol.Evento;

import java.util.ArrayList;
import java.util.List;

/**
 * Controlador de la medicion: mantiene el estado de la prueba en curso, el
 * resultado pendiente de guardar y el historico FIFO de 15 muestras.
 *
 * Se suscribe al servicio Bluetooth (patron Observer) y traduce cada evento del
 * Arduino en cambios de modelo + avisos a la vista, sin saber nada de widgets.
 */
public final class ControladorMedicion implements BluetoothService.Observador {

    /** Todo lo que la vista necesita pintar de la seccion de medicion. */
    public interface Observador {
        /** Progreso 1 Hz de la prueba (o su fin). */
        void onProgreso(int bpm, int latidos, int restantes,
                        EstadoMedicion estado, boolean enProceso);

        /** Lote de muestras de la onda (solo si el Arduino tiene ENVIAR_ONDA = 1). */
        void onOnda(int[] muestras);

        /** true si el modulo confirmo que envia la onda. */
        void onDisponibilidadOnda(boolean disponible);

        /**
         * Resultado listo para guardar; null al guardarlo o descartarlo.
         *
         * @param detalle todo lo que el firmware calculo ademas del BPM y el
         *        estado (nivel de condicion fisica, categoria de IMC, nota);
         *        null si no aporto nada extra
         */
        void onResultadoPendiente(Medicion medicion, String detalle);

        /** Aviso corto para el usuario (errores, cambios de enlace...). */
        void onMensaje(String mensaje);
    }

    private final BluetoothService servicio;
    private final HistorialFifo historial = new HistorialFifo();
    private final List<Observador> observadores = new ArrayList<>();

    private boolean enProceso = false;
    private boolean ondaDisponible = false;

    /** Umbrales vigentes en el Arduino; el acuse "param" actualiza el alto. */
    private int umbralBajo = Configuracion.UMBRAL_BAJO_PREDETERMINADO;
    private int umbralAlto = Configuracion.UMBRAL_ALTO_PREDETERMINADO;

    /** Ultimo resultado recibido y aun no guardado por el usuario. */
    private Medicion pendiente;

    public ControladorMedicion(BluetoothService servicio) {
        this.servicio = servicio;
        servicio.agregarObservador(this);
    }

    public HistorialFifo getHistorial() {
        return historial;
    }

    public Medicion getPendiente() {
        return pendiente;
    }

    public boolean hayResultadoPendiente() {
        return pendiente != null;
    }

    /** Boton "Guardar medicion": pasa el resultado al historico FIFO. */
    public void guardarPendiente() {
        if (pendiente == null) {
            avisar("No hay ninguna medicion para guardar");
            return;
        }
        historial.agregar(pendiente);
        pendiente = null;
        avisarResultado(null, null);
        avisar("Medicion guardada en el historico");
    }

    /** Boton "Reiniciar medicion": manda "R" al Arduino. */
    public void reiniciarMedicion() {
        servicio.enviar(Comandos.reiniciarMedicion());
    }

    /** Pide o corta la transmision de la onda. */
    public void solicitarOnda(boolean activa) {
        servicio.enviar(Comandos.activarOnda(activa));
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
    //  BluetoothService.Observador
    // ---------------------------------------------------------------

    @Override
    public void onConexionCambiada(boolean conectado, String detalle) {
        if (!conectado && enProceso) {
            enProceso = false;
            avisarProgreso(0, 0, -1, EstadoMedicion.EN_PROCESO, false);
        }
    }

    @Override
    public void onLineaRecibida(String linea) {
        Evento evento = Evento.parse(linea);
        if (evento == null) {
            return;                       // basura del enlace: se ignora
        }
        switch (evento.getTipo()) {
            case READY:
                enProceso = false;
                avisar("Arduino listo");
                break;

            case INICIO:
                enProceso = true;
                avisarProgreso(0, 0, 30, EstadoMedicion.EN_PROCESO, true);
                break;

            case MUESTRA:
                enProceso = true;
                avisarProgreso(evento.getBpm(), evento.getLatidos(), evento.getRestantes(),
                        EstadoMedicion.EN_PROCESO, true);
                break;

            case RESULTADO:
                enProceso = false;
                // El resultado trae el umbral vigente ("umbralTaq")
                if (evento.getTaquicardia() > 0) {
                    umbralAlto = evento.getTaquicardia();
                }
                crearPendiente(evento);
                break;

            case PARAM:
                if (evento.getTaquicardia() > 0) {
                    umbralAlto = evento.getTaquicardia();
                }
                break;

            case ONDA:
                ondaDisponible = evento.esOndaDisponible();
                avisarOndaDisponible(ondaDisponible);
                break;

            case ONDA_MUESTREO:
                int[] muestras = evento.getMuestras();
                if (muestras != null && muestras.length > 0) {
                    for (Observador observador : observadores) {
                        observador.onOnda(muestras);
                    }
                }
                break;

            case ERROR:
                avisar("El Arduino no reconocio el comando");
                break;

            default:
                break;
        }
    }

    /** Monta la Medicion final con los umbrales vigentes en ese momento. */
    private void crearPendiente(Evento evento) {
        EstadoMedicion estado = evento.getEstado();
        if (estado == null) {
            estado = EstadoMedicion.SIN_SENAL;
        }
        if (pendiente != null) {
            avisar("Resultado anterior descartado (no se habia guardado)");
        }
        pendiente = new Medicion(System.currentTimeMillis(),
                evento.getBpm(),
                evento.getLatidos(),
                estado,
                umbralBajo,
                umbralAlto);
        avisarResultado(pendiente, detalleDe(evento));
        avisarProgreso(evento.getBpm(), evento.getLatidos(), 0, estado, false);
    }

    /**
     * Junta lo que el firmware calculo ademas del BPM y el estado
     * (nivel de condicion fisica, categoria de IMC y nota), de forma que
     * la vista pueda mostrar el resultado completo sin volver a parsear.
     */
    private static String detalleDe(Evento evento) {
        StringBuilder detalle = new StringBuilder();
        if (evento.getNivel() != null) {
            detalle.append("Nivel: ").append(evento.getNivel());
        }
        if (evento.getImc() != null) {
            if (detalle.length() > 0) {
                detalle.append(" - ");
            }
            detalle.append(evento.getImc());
        }
        if (evento.getNota() != null) {
            if (detalle.length() > 0) {
                detalle.append(" - ");
            }
            detalle.append(evento.getNota());
        }
        return (detalle.length() == 0) ? null : detalle.toString();
    }

    // ---------------------------------------------------------------
    //  Avisos a la vista
    // ---------------------------------------------------------------

    private void avisarProgreso(int bpm, int latidos, int restantes,
                                EstadoMedicion estado, boolean activa) {
        for (Observador observador : new ArrayList<>(observadores)) {
            observador.onProgreso(bpm, latidos, restantes, estado, activa);
        }
    }

    private void avisarResultado(Medicion medicion, String detalle) {
        for (Observador observador : new ArrayList<>(observadores)) {
            observador.onResultadoPendiente(medicion, detalle);
        }
    }

    private void avisarOndaDisponible(boolean disponible) {
        for (Observador observador : new ArrayList<>(observadores)) {
            observador.onDisponibilidadOnda(disponible);
        }
    }

    private void avisar(String mensaje) {
        for (Observador observador : new ArrayList<>(observadores)) {
            observador.onMensaje(mensaje);
        }
    }
}
