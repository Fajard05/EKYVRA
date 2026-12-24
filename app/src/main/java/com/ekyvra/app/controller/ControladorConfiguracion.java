package com.ekyvra.app.controller;

import com.ekyvra.app.bluetooth.BluetoothService;
import com.ekyvra.app.model.Configuracion;
import com.ekyvra.app.protocol.Comando;
import com.ekyvra.app.protocol.Comandos;
import com.ekyvra.app.protocol.Evento;

import java.util.ArrayList;
import java.util.List;

/** Android conserva el perfil. El acuse solo verifica que la placa usa los mismos límites. */
public final class ControladorConfiguracion implements BluetoothService.Observador {
    public interface Observador {
        void onConfiguracionActualizada(Configuracion configuracion);
        void onMensaje(String mensaje);
        default void onPrueba(String texto) { }
    }

    /** Devuelve una acción de cancelación. En Android, todo se ejecuta en el hilo UI. */
    public interface Temporizador {
        Runnable programar(Runnable tarea, long milisegundos);
    }

    public enum Estado {
        SIN_CONFIRMAR, PROBANDO, SIN_RESPUESTA, ESPERANDO_PARAM, ESPERANDO_ONDA,
        RANGO_AGOTADO, ONDA_AGOTADA, SIN_ONDA, LISTO
    }
    private static final long ESPERA_MS = 5000;
    private Estado estado = Estado.SIN_CONFIRMAR;
    private final BluetoothService servicio;
    private final Temporizador tiempo;
    private Runnable cancelarEspera;
    private Evento.Tipo manual;
    private List<String> rutas;
    private int indice;
    private boolean esperandoQ;
    private boolean rutaComprobada;
    private final List<Observador> observadores = new ArrayList<>();
    private Configuracion configuracion = Configuracion.predeterminada();

    public ControladorConfiguracion(BluetoothService servicio, Temporizador tiempo) {
        this.servicio = servicio;
        this.tiempo = tiempo;
        servicio.agregarObservador(this);
    }

    public Configuracion getConfiguracion() { return configuracion; }
    public Estado getEstado() { return servicio.conectado() ? estado : Estado.SIN_CONFIRMAR; }
    public boolean confirmada() { return getEstado() == Estado.LISTO && manual == null; }
    public boolean ocupada() {
        return manual != null || estado == Estado.PROBANDO
                || estado == Estado.ESPERANDO_PARAM || estado == Estado.ESPERANDO_ONDA;
    }

    public void aplicarPerfil(Configuracion nueva) {
        if (ocupada()) return;
        configuracion = nueva;
        sincronizar();
        if (!servicio.conectado()) avisar("Perfil local. Se enviará el rango al conectar.");
    }

    public void restablecerPredeterminado() {
        aplicarPerfil(Configuracion.predeterminada());
    }

    public void sincronizar() {
        if (ocupada()) return;
        if (!servicio.conectado()) {
            estado = Estado.SIN_CONFIRMAR;
            avisarConfiguracion();
        } else if (!rutaComprobada && !servicio.rutasBle().isEmpty()) {
            probarRutas();
        } else {
            enviarPerfil();
        }
    }

    @Override
    public void onConexionCambiada(boolean conectado, String detalle) {
        cancelar();
        rutaComprobada = esperandoQ = false;
        manual = null;
        estado = Estado.SIN_CONFIRMAR;
        if (conectado) sincronizar();
        else avisarConfiguracion();
    }

    private void cancelar() {
        if (cancelarEspera != null) cancelarEspera.run();
        cancelarEspera = null;
    }

    private void programar(Runnable tarea, long ms) {
        cancelar();
        cancelarEspera = tiempo.programar(tarea, ms);
    }

    private void registrar(String texto) {
        for (Observador o : observadores) o.onPrueba(texto);
    }

    public void probarRutas() {
        if (!servicio.conectado() || ocupada()) return;
        rutas = servicio.rutasBle();
        if (rutas.isEmpty()) {
            enviarPerfil();
            return;
        }
        indice = 0;
        estado = Estado.PROBANDO;
        rutaComprobada = esperandoQ = false;
        registrar("Opciones BLE: " + rutas);
        programar(this::probarActual, 600);
        avisarConfiguracion();
    }

    private void probarActual() {
        registrar((indice + 1) + "/" + rutas.size() + " · " + rutas.get(indice));
        if (!servicio.seleccionarRutaBle(indice)) {
            siguiente("Puerto ocupado o no disponible");
            return;
        }
        esperandoQ = true;
        programar(() -> siguiente("5 s sin param válido"), ESPERA_MS);
        servicio.enviar(Comandos.consultarPerfil());
    }

    private void siguiente(String motivo) {
        cancelar();
        esperandoQ = false;
        registrar(motivo);
        if (++indice < rutas.size()) {
            programar(this::probarActual, 300);
        } else {
            estado = Estado.SIN_RESPUESTA;
            avisarConfiguracion();
        }
    }

    @Override public void onConsultaRechazada(String detalle) {
        if (esperandoQ) siguiente(detalle);
        else if (manual == Evento.Tipo.PARAM) terminarConsulta();
    }

    private void enviarPerfil() {
        estado = Estado.ESPERANDO_PARAM;
        enviarConLimite(configuracion.esPredeterminado()
                ? Comandos.restablecerPredeterminado() : Comandos.guardarPerfil(configuracion),
                Estado.RANGO_AGOTADO);
    }

    private void enviarConLimite(Comando comando, Estado fallo) {
        programar(() -> {
            estado = fallo;
            rutaComprobada = false;
            avisarConfiguracion();
        }, ESPERA_MS);
        servicio.enviar(comando);
        avisarConfiguracion();
    }

    /** Las consultas manuales no pueden confirmar el perfil ni activar la onda. */
    public void consultar(boolean rango) {
        if (ocupada() || !servicio.conectado()) return;
        manual = rango ? Evento.Tipo.PARAM : Evento.Tipo.ESTADO;
        programar(this::terminarConsulta, ESPERA_MS);
        servicio.enviar(rango ? Comandos.consultarPerfil() : Comandos.consultarEstado());
        avisarConfiguracion();
    }

    private void terminarConsulta() {
        cancelar();
        manual = null;
        avisarConfiguracion();
    }

    @Override
    public void onLineaRecibida(String linea) {
        Evento evento = Evento.parse(linea);
        if (evento == null || !servicio.conectado()) return;
        if (manual != null && (evento.getTipo() == manual || evento.getTipo() == Evento.Tipo.ERROR)) {
            if (evento.getTipo() == Evento.Tipo.PARAM && !evento.coincideCon(configuracion))
                estado = Estado.SIN_CONFIRMAR;
            terminarConsulta();
            return;
        }
        if (estado == Estado.PROBANDO) {
            if (!esperandoQ) return;
            if (evento.getTipo() == Evento.Tipo.PARAM) {
                esperandoQ = false;
                rutaComprobada = true;
                registrar("Q recibió param · " + rutas.get(indice));
                // Q informa del rango anterior; exigir otro acuse tras aplicar el perfil.
                programar(this::enviarPerfil, 200);
            } else if (evento.getTipo() == Evento.Tipo.ERROR) {
                siguiente("Arduino rechazó Q");
            }
            return;
        }
        switch (evento.getTipo()) {
            case READY:
                cancelar();
                manual = null;
                estado = Estado.SIN_CONFIRMAR;
                sincronizar();
                break;
            case PARAM:
                if (estado != Estado.ESPERANDO_PARAM) return;
                cancelar();
                if (!evento.coincideCon(configuracion)) {
                    estado = Estado.SIN_CONFIRMAR;
                    avisar("Rango no confirmado. Revisa el firmware y vuelve a aplicar el perfil.");
                    avisarConfiguracion();
                } else {
                    // SoftwareSerial no puede recibir otro comando mientras escribe el acuse.
                    estado = Estado.ESPERANDO_ONDA;
                    enviarConLimite(Comandos.activarOnda(true), Estado.ONDA_AGOTADA);
                }
                break;
            case ONDA:
                if (estado == Estado.ESPERANDO_ONDA || estado == Estado.LISTO) {
                    if (estado == Estado.ESPERANDO_ONDA) cancelar();
                    estado = evento.esOndaDisponible() ? Estado.LISTO : Estado.SIN_ONDA;
                    avisarConfiguracion();
                }
                break;
            case ERROR:
                cancelar();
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
