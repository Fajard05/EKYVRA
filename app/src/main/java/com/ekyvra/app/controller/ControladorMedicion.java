package com.ekyvra.app.controller;

import com.ekyvra.app.bluetooth.BluetoothService;
import com.ekyvra.app.model.ClasificadorCondicionFisica;
import com.ekyvra.app.model.CondicionFisica;
import com.ekyvra.app.model.Configuracion;
import com.ekyvra.app.model.EstadoMedicion;
import com.ekyvra.app.model.HistorialFifo;
import com.ekyvra.app.model.Medicion;
import com.ekyvra.app.protocol.Comandos;
import com.ekyvra.app.protocol.Evento;

import java.util.ArrayList;
import java.util.List;

/** Solo acepta datos entre el inicio solicitado y su resultado, con el perfil confirmado al pulsar R. */
public final class ControladorMedicion implements BluetoothService.Observador {
    public interface Observador {
        void onProgreso(int bpm, int latidos, int restantes, EstadoMedicion estado, boolean enProceso);
        void onOnda(int[] muestras);
        void onDisponibilidadOnda(boolean disponible);
        void onResultadoPendiente(Medicion medicion, String detalle);
        void onMensaje(String mensaje);
    }

    private final BluetoothService servicio;
    private final ControladorConfiguracion configuracion;
    private final HistorialFifo historial;
    private final List<Observador> observadores = new ArrayList<>();
    private Configuracion perfilEnCurso;
    private boolean iniciada;
    private boolean ondaDisponible;
    private int ultimoTiempo;
    private Medicion pendiente;

    public ControladorMedicion(BluetoothService servicio, ControladorConfiguracion configuracion,
                               HistorialFifo historial) {
        this.servicio = servicio;
        this.configuracion = configuracion;
        this.historial = historial;
        servicio.agregarObservador(this);
    }

    public HistorialFifo getHistorial() { return historial; }
    public Medicion getPendiente() { return pendiente; }
    public boolean enProceso() { return perfilEnCurso != null; }

    public void agregarObservador(Observador o) {
        if (!observadores.contains(o)) observadores.add(o);
    }

    public void eliminarObservador(Observador o) { observadores.remove(o); }

    public void guardarPendiente() {
        if (pendiente == null) return;
        historial.agregar(pendiente);
        pendiente = null;
        for (Observador o : observadores) o.onResultadoPendiente(null, null);
        avisar("Medición guardada en el historial");
    }

    public void reiniciarMedicion() {
        if (enProceso() || !configuracion.confirmada()) return;
        perfilEnCurso = configuracion.getConfiguracion();
        iniciada = false;
        ultimoTiempo = -1;
        pendiente = null;
        for (Observador o : observadores) o.onResultadoPendiente(null, null);
        progreso(0, 0, -1, EstadoMedicion.EN_PROCESO);
        servicio.enviar(Comandos.reiniciarMedicion());
    }

    public void cancelarEspera() {
        if (!enProceso()) return;
        perfilEnCurso = null;
        progreso(0, 0, -1, EstadoMedicion.EN_PROCESO);
    }

    @Override
    public void onConexionCambiada(boolean conectado, String detalle) {
        if (!conectado) {
            cancelarEspera();
            disponibilidad(false);
        }
    }

    @Override
    public void onLineaRecibida(String linea) {
        Evento e = Evento.parse(linea);
        if (e == null || !servicio.conectado()) return;
        switch (e.getTipo()) {
            case READY:
                cancelarEspera();
                disponibilidad(false);
                break;
            case INICIO:
                if (!enProceso()) return;
                iniciada = true;
                progreso(0, 0, Evento.SEGUNDOS, EstadoMedicion.EN_PROCESO);
                break;
            case MUESTRA:
                if (!enProceso() || !iniciada) return;
                // Firmware anterior: solo se usa el tiempo. Los BPM se muestran al final.
                progreso(0, 0, e.getRestantes(), EstadoMedicion.EN_PROCESO);
                break;
            case RESULTADO:
                if (enProceso() && iniciada) finalizar(e);
                break;
            case ONDA:
                disponibilidad(e.esOndaDisponible());
                break;
            case ONDA_MUESTREO:
                if (!enProceso() || !iniciada || !ondaDisponible
                        || e.getTiempo() <= ultimoTiempo || e.getTiempo() > Evento.MILISEGUNDOS) return;
                ultimoTiempo = e.getTiempo();
                for (Observador o : observadores) o.onOnda(e.getMuestras());
                // La onda es lo unico que llega durante la toma: su instante marca la cuenta atras.
                progreso(0, 0, (int) ((Evento.MILISEGUNDOS - ultimoTiempo + 999) / 1000),
                        EstadoMedicion.EN_PROCESO);
                break;
            case ERROR:
                cancelarEspera();
                avisar("Arduino rechazó el comando. Espera a que termine y vuelve a sincronizar.");
                break;
            default:
                break;
        }
    }

    private void finalizar(Evento e) {
        Configuracion perfil = perfilEnCurso;
        EstadoMedicion estado = perfil.getRango().clasificar(e.getBpm());
        // Coherencia con la toma de Evento.SEGUNDOS: conteo dentro del techo
        // teorico de latidos y BPM = latidos x BPM_POR_LATIDO (identidad del firmware).
        if (!e.coincideCon(perfil) || estado != e.getEstado()
                || e.getLatidos() > Evento.MAX_LATIDOS
                || e.getBpm() != e.getLatidos() * Evento.BPM_POR_LATIDO) {
            cancelarEspera();
            avisar("Resultado incoherente. Repite la medición.");
            configuracion.sincronizar();
            return;
        }
        perfilEnCurso = null;
        progreso(e.getBpm(), e.getLatidos(), 0, estado);
        if (estado == EstadoMedicion.SIN_SENAL) {
            avisar("Sin señal. Comprueba el contacto con el sensor.");
            return;
        }
        pendiente = new Medicion(System.currentTimeMillis(), e.getBpm(), e.getLatidos(), estado,
                perfil.getUmbralBajo(), perfil.getUmbralAlto());
        String detalle = detalleDe(perfil, e.getBpm());
        for (Observador o : observadores) o.onResultadoPendiente(pendiente, detalle);
    }

    private static String detalleDe(Configuracion perfil, int bpm) {
        StringBuilder detalle = new StringBuilder("Referencia: ")
                .append(perfil.getUmbralBajo()).append("–").append(perfil.getUmbralAlto()).append(" BPM");
        if (perfil.getImc() != null) {
            detalle.append("\nIMC: ").append(perfil.getImc());
            if (perfil.getCategoriaImc() != null) detalle.append(" · ").append(perfil.getCategoriaImc().getEtiqueta());
        }
        if (perfil.getCondicion() != null) {
            detalle.append("\nCondición declarada: ").append(perfil.getCondicion().getEtiqueta());
        }
        CondicionFisica estimada = ClasificadorCondicionFisica.estimar(perfil, bpm);
        if (estimada != null) detalle.append("\nCondición estimada: ").append(estimada.getEtiqueta());
        return detalle.toString();
    }

    private void progreso(int bpm, int latidos, int restantes, EstadoMedicion estado) {
        for (Observador o : observadores) o.onProgreso(bpm, latidos, restantes, estado, enProceso());
    }

    private void disponibilidad(boolean disponible) {
        ondaDisponible = disponible;
        for (Observador o : observadores) o.onDisponibilidadOnda(disponible);
    }

    private void avisar(String mensaje) {
        for (Observador o : observadores) o.onMensaje(mensaje);
    }
}
