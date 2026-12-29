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
    public enum Fase { INACTIVA, ESPERANDO_INICIO, CALIBRANDO, MIDIENDO, ESPERANDO_RESULTADO }

    public interface Reloj extends ControladorConfiguracion.Temporizador {
        /** Milisegundos monotónicos, incluidos los periodos de suspensión del teléfono. */
        long ahora();
    }

    public interface Observador {
        void onProgreso(int bpm, int latidos, int segundosDeFase, EstadoMedicion estado, Fase fase);
        void onOnda(int[] muestras);
        void onDisponibilidadOnda(boolean disponible);
        void onResultadoPendiente(Medicion medicion, String detalle);
        void onMensaje(String mensaje);
    }

    // Firmware 1.1: 2 s de asentamiento y tres ventanas de 1 s antes de la toma.
    private static final long CALIBRACION_MS = 5000;
    private static final long MARGEN_ENLACE_MS = 8000;
    private final BluetoothService servicio;
    private final ControladorConfiguracion configuracion;
    private final HistorialFifo historial;
    private final Reloj reloj;
    private final List<Observador> observadores = new ArrayList<>();
    private Configuracion perfilEnCurso;
    private Fase fase = Fase.INACTIVA;
    private long inicioToma, limite;
    private Runnable cancelarReloj;
    private BpmParciales parciales;
    private boolean ondaDisponible;
    private int ultimoTiempo;
    private Medicion pendiente;

    public ControladorMedicion(BluetoothService servicio, ControladorConfiguracion configuracion,
                               HistorialFifo historial, Reloj reloj) {
        this.servicio = servicio;
        this.configuracion = configuracion;
        this.historial = historial;
        this.reloj = reloj;
        servicio.agregarObservador(this);
    }

    public HistorialFifo getHistorial() { return historial; }
    public Medicion getPendiente() { return pendiente; }
    public boolean enProceso() { return fase != Fase.INACTIVA; }

    private boolean iniciada() { return enProceso() && fase != Fase.ESPERANDO_INICIO; }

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
        reiniciarMedicion(false);
    }

    public void reiniciarMedicion(boolean mostrarParciales) {
        if (enProceso() || !configuracion.confirmada()) return;
        perfilEnCurso = configuracion.getConfiguracion();
        fase = Fase.ESPERANDO_INICIO;
        limite = reloj.ahora() + MARGEN_ENLACE_MS;
        parciales = mostrarParciales ? new BpmParciales() : null;
        ultimoTiempo = -1;
        pendiente = null;
        for (Observador o : observadores) o.onResultadoPendiente(null, null);
        actualizarTiempo();
        servicio.enviar(Comandos.reiniciarMedicion());
    }

    private void detener() {
        if (cancelarReloj != null) cancelarReloj.run();
        cancelarReloj = null;
        fase = Fase.INACTIVA;
        perfilEnCurso = null;
        parciales = null;
    }

    public void cancelarEspera() {
        if (!enProceso()) return;
        detener();
        progreso(0, 0, -1, EstadoMedicion.EN_PROCESO);
    }

    private boolean vencida(long ahora) {
        if (ahora < limite) return false;
        boolean sinInicio = fase == Fase.ESPERANDO_INICIO;
        cancelarEspera();
        avisar(sinInicio ? "Arduino no confirmó el inicio. Revisa la conexión."
                : "Sin resultado del Arduino. Revisa la conexión.");
        configuracion.sincronizar();
        return true;
    }

    /** Recalcula desde el instante de inicio, incluso si el hilo de la interfaz se retrasó. */
    public void actualizarTiempo() {
        if (!enProceso()) return;
        long ahora = reloj.ahora();
        if (vencida(ahora)) return;
        if (parciales != null && parciales.consultaAgotada(ahora)) desactivarParciales();
        long faltan = 0;
        if (iniciada()) {
            if (ahora < inicioToma) {
                fase = Fase.CALIBRANDO;
                faltan = inicioToma - ahora;
            } else {
                faltan = Math.max(0, inicioToma + Evento.MILISEGUNDOS - ahora);
                fase = faltan > 0 ? Fase.MIDIENDO : Fase.ESPERANDO_RESULTADO;
            }
        }
        int segundos = (int) ((faltan + 999) / 1000);
        // Un solo aviso en el próximo cambio de segundo, o al agotar la espera.
        long demora = faltan > 0 ? faltan - (segundos - 1) * 1000L : limite - ahora;
        if (cancelarReloj != null) cancelarReloj.run();
        cancelarReloj = reloj.programar(this::actualizarTiempo, demora);
        Evento parcial = fase == Fase.MIDIENDO && parciales != null ? parciales.vigente(ahora) : null;
        progreso(parcial == null ? 0 : parcial.getBpm(), parcial == null ? 0 : parcial.getLatidos(),
                segundos, EstadoMedicion.EN_PROCESO);
    }

    /** El primer lote afina el fin de la calibración. Un lote tardío nunca suma segundos. */
    private boolean sincronizarTiempo(long ahora, long transcurrido, boolean primeraOnda) {
        long referencia = ahora - transcurrido;
        if (referencia < inicioToma || (primeraOnda && ahora < inicioToma + 1000)) {
            inicioToma = referencia;
            return true;
        }
        return false;
    }

    @Override
    public void onConexionCambiada(boolean conectado, String detalle) {
        if (!conectado) {
            cancelarEspera();
            disponibilidad(false);
        }
    }

    @Override
    public void onConsultaRechazada(String detalle) {
        if (parciales == null || !parciales.esperandoEstado()) return;
        desactivarParciales();
        actualizarTiempo();
    }

    private void desactivarParciales() {
        parciales = null;
        avisar("BPM parciales no disponibles. La medición continúa.");
    }

    @Override
    public void onLineaRecibida(String linea) {
        Evento e = Evento.parse(linea);
        if (e == null || !servicio.conectado()) return;
        // El enlace puede volver a entregar líneas antes del primer aviso al despertar.
        long ahora = reloj.ahora();
        if (enProceso() && e.getTipo() != Evento.Tipo.READY && vencida(ahora)) return;
        switch (e.getTipo()) {
            case READY:
                cancelarEspera();
                disponibilidad(false);
                break;
            case INICIO:
                if (fase != Fase.ESPERANDO_INICIO) return;
                fase = Fase.CALIBRANDO;
                inicioToma = ahora + CALIBRACION_MS;
                limite = inicioToma + Evento.MILISEGUNDOS + MARGEN_ENLACE_MS;
                actualizarTiempo();
                break;
            case MUESTRA:
                if (!iniciada()) return;
                // BLE 05 transmite estos parciales espontáneamente y calibra en menos tiempo.
                long transcurrido = (Evento.SEGUNDOS - e.getRestantes()) * 1000L;
                boolean ajuste = sincronizarTiempo(ahora, transcurrido, false);
                boolean nuevo = parciales != null
                        && parciales.muestra(e, ahora, ahora - inicioToma - transcurrido);
                if (ajuste || nuevo) actualizarTiempo();
                break;
            case ESTADO:
                if (fase == Fase.MIDIENDO && parciales != null
                        && parciales.estado(e, ahora)) actualizarTiempo();
                break;
            case RESULTADO:
                if (iniciada()) finalizar(e);
                break;
            case ONDA:
                disponibilidad(e.esOndaDisponible());
                break;
            case ONDA_MUESTREO:
                if (!iniciada() || !ondaDisponible
                        || e.getTiempo() <= ultimoTiempo || e.getTiempo() > Evento.MILISEGUNDOS) return;
                if (sincronizarTiempo(ahora, e.getTiempo(), ultimoTiempo < 0)) actualizarTiempo();
                ultimoTiempo = e.getTiempo();
                for (Observador o : observadores) o.onOnda(e.getMuestras());
                if (fase == Fase.MIDIENDO && parciales != null
                        && parciales.consultar(ultimoTiempo, ahora, inicioToma)) {
                    servicio.enviar(Comandos.consultarEstado());
                }
                break;
            case ERROR:
                if (parciales != null && parciales.esperandoEstado()) {
                    onConsultaRechazada(linea);
                    break;
                }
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
        detener();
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
        for (Observador o : observadores) o.onProgreso(bpm, latidos, restantes, estado, fase);
    }

    private void disponibilidad(boolean disponible) {
        ondaDisponible = disponible;
        for (Observador o : observadores) o.onDisponibilidadOnda(disponible);
    }

    private void avisar(String mensaje) {
        for (Observador o : observadores) o.onMensaje(mensaje);
    }
}
