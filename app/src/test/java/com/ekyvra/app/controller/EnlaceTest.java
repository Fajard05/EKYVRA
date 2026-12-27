package com.ekyvra.app.controller;

import com.ekyvra.app.bluetooth.BluetoothService;
import com.ekyvra.app.bluetooth.Dispositivo;
import com.ekyvra.app.model.CondicionFisica;
import com.ekyvra.app.model.Configuracion;
import com.ekyvra.app.model.EstadoMedicion;
import com.ekyvra.app.model.HistorialFifo;
import com.ekyvra.app.model.Medicion;
import com.ekyvra.app.model.Sexo;
import com.ekyvra.app.protocol.Comando;
import com.ekyvra.app.protocol.Evento;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

/** Enlace en memoria exclusivo de JUnit. No abre sockets ni puertos serie. */
public class EnlaceTest implements ControladorMedicion.Observador {
    private static class EnlaceLocal implements BluetoothService, ControladorConfiguracion.Temporizador {
        final List<Observador> oyentes = new ArrayList<>();
        final List<String> enviados = new ArrayList<>();
        final List<Integer> seleccion = new ArrayList<>();
        List<String> rutas = Collections.emptyList();
        Runnable proxima;
        long demora;
        public List<String> rutasBle() { return rutas; }
        public boolean seleccionarRutaBle(int i) {
            seleccion.add(i);
            return i >= 0 && i < rutas.size();
        }
        public Runnable programar(Runnable tarea, long ms) {
            assertNull("No pueden quedar dos esperas activas", proxima);
            proxima = tarea;
            demora = ms;
            return () -> { if (proxima == tarea) proxima = null; };
        }
        void avanzar(long ms) {
            assertNotNull(proxima);
            assertEquals(ms, demora);
            Runnable tarea = proxima;
            proxima = null;
            tarea.run();
        }
        boolean conectado;
        public void agregarObservador(Observador o) { oyentes.add(o); }
        public void eliminarObservador(Observador o) { oyentes.remove(o); }
        public boolean conectado() { return conectado; }
        public void conectar(String direccion) { cambiar(true); }
        public void desconectar() { cambiar(false); }
        public void enviar(Comando cmd) { enviados.add(cmd.aCadena()); }
        public List<Dispositivo> dispositivosEmparejados() { return Collections.emptyList(); }
        void cambiar(boolean activo) {
            conectado = activo;
            for (Observador o : oyentes) o.onConexionCambiada(activo, "");
        }
        void recibir(String linea) {
            for (Observador o : oyentes) o.onLineaRecibida(linea);
        }
        String ultimo() { return enviados.get(enviados.size() - 1); }
    }

    private static final String ADULTO = "\"bpmMin\":60,\"bpmMax\":100,\"menor\":0}";
    private static final String MENOR = "\"bpmMin\":67,\"bpmMax\":103,\"menor\":1}";
    private static final String ON = "{\"evento\":\"onda\",\"estado\":\"on\"}";
    private static final String INICIO = "{\"evento\":\"inicio\",\"estado\":\"calibrando\"}";
    private static final String RESULTADO = "{\"evento\":\"resultado\",\"bpm\":76,\"latidos\":38,\"estado\":\"Normal\",";
    private final EnlaceLocal bt = new EnlaceLocal();
    private final ControladorConfiguracion config = new ControladorConfiguracion(bt, bt);
    private final ControladorMedicion medicion = new ControladorMedicion(bt, config, new HistorialFifo());
    private final Configuracion infantil = Configuracion.predeterminada().conPerfil(10, 32, 140, Sexo.HOMBRE, null);
    private final List<int[]> ondas = new ArrayList<>();
    private String detalle;
    private EstadoMedicion estado;
    private int bpm;
    private int restantes;

    public EnlaceTest() { medicion.agregarObservador(this); }
    public void onOnda(int[] muestras) { ondas.add(muestras); }
    public void onDisponibilidadOnda(boolean disponible) {}
    public void onResultadoPendiente(Medicion m, String texto) { detalle = texto; }
    public void onMensaje(String mensaje) {}
    public void onProgreso(int pulso, int latidos, int segundos, EstadoMedicion valor, boolean activo) {
        estado = valor;
        bpm = pulso;
        restantes = segundos;
    }

    private void iniciar(String rango) {
        bt.conectar("");
        bt.recibir("{\"evento\":\"param\"," + rango);
        assertEquals("{\"cmd\":\"onda\",\"on\":1}", bt.ultimo());
        bt.recibir(ON);
        medicion.reiniciarMedicion();
        assertEquals("R", bt.ultimo());
        bt.recibir(INICIO);
    }

    @Test public void blePruebaSoloHastaElPrimerParamValidoYExigeOtroAcuse() {
        bt.rutas = List.of("FFE1 con respuesta", "FFE1 sin respuesta", "FFE2");
        config.aplicarPerfil(infantil);
        bt.conectar("");
        assertTrue(config.ocupada());
        assertTrue(bt.enviados.isEmpty());
        bt.avanzar(600);
        bt.recibir("{\"evento\":\"param\"}");
        bt.recibir("{\"evento\":\"estado\",\"bpm\":0,\"latidos\":0}");
        bt.recibir(ON);
        bt.avanzar(5000);
        bt.recibir("{\"evento\":\"param\"," + ADULTO); // Fuera de la ventana de consulta.
        bt.avanzar(300);
        assertEquals(List.of(0, 1), bt.seleccion);
        bt.recibir("{\"evento\":\"param\"," + ADULTO);
        bt.recibir("{\"evento\":\"param\"," + MENOR);
        bt.recibir(ON);
        assertEquals(List.of("Q", "Q"), bt.enviados);
        assertFalse(config.confirmada());
        bt.avanzar(200);
        assertEquals("{\"cmd\":\"perfil\"," + MENOR, bt.ultimo());
        bt.recibir(ON);
        assertFalse(config.confirmada());
        bt.recibir("{\"evento\":\"param\"," + MENOR);
        assertEquals("{\"cmd\":\"onda\",\"on\":1}", bt.ultimo());
        bt.recibir(ON);
        assertTrue(config.confirmada());
        assertNull(bt.proxima);
        config.restablecerPredeterminado();
        assertEquals("{\"cmd\":\"reset\"}", bt.ultimo());
        assertEquals(List.of(0, 1), bt.seleccion);
    }

    @Test public void bleSinRespuestaTerminaSinEnviarPerfilNiPermitirMedir() {
        bt.rutas = List.of("FFE1", "FFE2");
        bt.conectar("");
        bt.avanzar(600);
        for (int i = 0; i < 10; i++) {
            config.sincronizar();
            config.probarRutas();
            config.consultar(false);
            config.aplicarPerfil(infantil);
        }
        bt.avanzar(5000);
        bt.avanzar(300);
        bt.avanzar(5000);
        bt.recibir("{\"evento\":\"param\"," + ADULTO);
        bt.recibir(ON);
        medicion.reiniciarMedicion();
        assertEquals(List.of("Q", "Q"), bt.enviados);
        assertEquals(ControladorConfiguracion.Estado.SIN_RESPUESTA, config.getEstado());
        assertNull(bt.proxima);
        assertFalse(config.ocupada());
        config.sincronizar();
        bt.avanzar(600);
        assertEquals(List.of(0, 1, 0), bt.seleccion);
    }

    @Test public void rechazoGATTNoImpideProbarOtraModalidad() {
        bt.rutas = List.of("FFE1", "FFE2");
        bt.conectar("");
        bt.avanzar(600);
        config.onConsultaRechazada("rechazada");
        bt.avanzar(300);
        assertEquals(List.of("Q", "Q"), bt.enviados);
        bt.recibir("{\"evento\":\"param\"," + ADULTO);
        bt.avanzar(200);
        assertEquals("{\"cmd\":\"reset\"}", bt.ultimo());
        bt.avanzar(5000);
        assertEquals(ControladorConfiguracion.Estado.RANGO_AGOTADO, config.getEstado());
        assertFalse(config.confirmada());
    }

    @Test public void alDesconectarCancelaLaPruebaYLaConfiguracionDiferida() {
        bt.rutas = List.of("FFE1");
        bt.conectar("");
        bt.desconectar();
        assertNull(bt.proxima);
        bt.conectar("");
        bt.avanzar(600);
        bt.recibir("{\"evento\":\"param\"," + ADULTO);
        bt.desconectar();
        assertNull(bt.proxima);
        assertEquals(List.of("Q"), bt.enviados);
    }

    @Test public void consultaManualNoActivaOndaNiSustituyeConfirmacion() {
        bt.conectar("");
        bt.recibir("{\"evento\":\"param\"," + ADULTO);
        bt.avanzar(5000);
        assertEquals(ControladorConfiguracion.Estado.ONDA_AGOTADA, config.getEstado());
        bt.recibir(ON);
        config.consultar(true);
        bt.recibir("{\"evento\":\"param\"," + ADULTO);
        assertEquals("Q", bt.ultimo());
        assertFalse(config.confirmada());
        config.consultar(false);
        config.sincronizar();
        assertEquals("S", bt.ultimo());
        bt.recibir("{\"evento\":\"estado\",\"bpm\":0,\"latidos\":0}");
        assertNull(bt.proxima);
        assertFalse(config.ocupada());
    }

    @Test public void noIniciaConAcuseViejoIncompletoODeOtroPerfil() {
        config.aplicarPerfil(infantil);
        assertTrue(bt.enviados.isEmpty());
        bt.conectar("");
        assertEquals("{\"cmd\":\"perfil\"," + MENOR, bt.ultimo());
        for (String campos : new String[]{"\"edad\":10,\"taquicardia\":100}", ADULTO,
                "\"bpmMin\":67,\"bpmMax\":103,\"menor\":0}", "\"bpmMin\":67,\"bpmMax\":103}"}) {
            bt.recibir("{\"evento\":\"param\"," + campos);
            bt.recibir(ON);
            medicion.reiniciarMedicion();
            assertFalse(config.confirmada());
            assertFalse(bt.enviados.contains("R"));
            assertSame(infantil, config.getConfiguracion());
        }
    }

    @Test public void esperaLaOndaYSoloIniciaUnaVez() {
        bt.conectar("");
        assertEquals("{\"cmd\":\"reset\"}", bt.ultimo());
        bt.recibir("{\"evento\":\"param\"," + ADULTO);
        medicion.reiniciarMedicion();
        assertFalse(medicion.enProceso());
        bt.recibir(ON);
        medicion.reiniciarMedicion();
        medicion.reiniciarMedicion();
        assertEquals(1, Collections.frequency(bt.enviados, "R"));
    }

    @Test public void ondaDesactivadaImpideMedirHastaResincronizar() {
        bt.conectar("");
        bt.recibir("{\"evento\":\"param\"," + ADULTO);
        assertEquals(ControladorConfiguracion.Estado.ESPERANDO_ONDA, config.getEstado());
        bt.recibir("{\"evento\":\"onda\",\"estado\":\"off\"}");
        assertEquals(ControladorConfiguracion.Estado.SIN_ONDA, config.getEstado());
        bt.recibir(ON); // Un mensaje tardío no completa un intento fallido.
        medicion.reiniciarMedicion();
        assertFalse(bt.enviados.contains("R"));
        config.sincronizar();
        bt.recibir("{\"evento\":\"param\"," + ADULTO);
        bt.recibir(ON);
        assertTrue(config.confirmada());
        medicion.reiniciarMedicion();
        assertEquals("R", bt.ultimo());
    }

    @Test public void acuseSinEstadoNoActivaLaOnda() {
        bt.conectar("");
        bt.recibir("{\"evento\":\"param\"," + ADULTO);
        bt.recibir("{\"evento\":\"onda\"}");
        assertFalse(config.confirmada());
        medicion.reiniciarMedicion();
        assertFalse(medicion.enProceso());
    }

    @Test public void desactivarOndaDuranteLaTomaConservaElResultadoYBloqueaLaSiguiente() {
        iniciar(ADULTO);
        bt.recibir("{\"evento\":\"onda\",\"estado\":\"off\"}");
        assertFalse(config.confirmada());
        assertTrue(medicion.enProceso());
        bt.recibir(RESULTADO + ADULTO);
        assertEquals(76, medicion.getPendiente().getBpm());
        medicion.reiniciarMedicion();
        assertEquals(1, Collections.frequency(bt.enviados, "R"));
    }

    @Test public void conservaRangoInfantilTrasResetYNoDuplicaResultado() {
        config.aplicarPerfil(infantil);
        iniciar(MENOR);
        String fin = "{\"evento\":\"resultado\",\"bpm\":102,\"latidos\":51,\"estado\":\"Normal\"," + MENOR;
        bt.recibir(fin);
        assertEquals(EstadoMedicion.NORMAL, estado);
        assertFalse(detalle.contains("estimada"));
        config.restablecerPredeterminado();
        assertFalse(config.confirmada());
        assertEquals(60, config.getConfiguracion().getUmbralBajo());
        medicion.guardarPendiente();
        bt.recibir(fin);
        medicion.guardarPendiente();
        assertEquals(1, medicion.getHistorial().tamanio());
        assertTrue(medicion.getHistorial().aLista().get(0).getEfectoDetallado().contains("67-103"));
    }

    @Test public void laOndaMarcaElTiempoYLosBpmSoloSalenAlFinal() {
        iniciar(ADULTO);
        assertEquals(30, restantes);
        bt.recibir("{\"e\":\"o\",\"t\":300,\"v\":[510,520,500]}");
        assertEquals(30, restantes);
        bt.recibir("{\"e\":\"o\",\"t\":15000,\"v\":[510,520,500]}");
        assertEquals(15, restantes);
        assertEquals(0, bpm);
        assertEquals(EstadoMedicion.EN_PROCESO, estado);
        bt.recibir("{\"e\":\"o\",\"t\":29980,\"v\":[510]}");
        assertEquals(1, restantes);
        assertEquals(0, bpm);
        bt.recibir(RESULTADO + ADULTO);
        assertEquals(76, bpm);
        assertEquals(76, medicion.getPendiente().getBpm());
    }

    @Test public void recibeProgresoYCalculaCondicionEnElMovil() {
        config.aplicarPerfil(Configuracion.predeterminada().conPerfil(20, 70, 170, Sexo.HOMBRE, CondicionFisica.BUENA));
        iniciar(ADULTO);
        bt.recibir("{\"evento\":\"muestra\",\"bpm\":72,\"latidos\":18,\"restantes\":15}");
        assertEquals("El BPM parcial de un firmware anterior no se muestra", 0, bpm);
        assertEquals(15, restantes);
        assertNull(medicion.getPendiente());
        bt.recibir(RESULTADO + ADULTO);
        assertEquals(76, bpm);
        assertTrue(detalle.contains("declarada: Buena"));
        assertTrue(detalle.contains("estimada: Por debajo del promedio"));
        assertTrue(detalle.contains("24.2 · Normopeso"));
    }

    @Test public void ondaSoloDuranteLaMedicionEnOrdenYSinDuplicados() {
        String lote = "{\"e\":\"o\",\"t\":320,\"v\":[510,520,500]}";
        bt.recibir(lote);
        iniciar(ADULTO);
        bt.recibir(lote);
        bt.recibir(lote);
        bt.recibir(lote.replace("320", "100"));
        bt.recibir("{\"evento\":\"onda\",\"estado\":\"off\"}");
        bt.recibir(lote.replace("320", "640"));
        bt.recibir(ON);
        bt.recibir(RESULTADO + ADULTO);
        bt.recibir(lote.replace("320", "900"));
        assertEquals(1, ondas.size());
        assertArrayEquals(new int[]{510,520,500}, ondas.get(0));
    }

    @Test public void ignoraTramasRotasYFueraDelAdc() {
        for (String linea : new String[]{null, "ruido", "{\"evento\":\"resultado\"}",
                "{\"e\":\"o\",\"t\":1,\"v\":[1,1024]}", "{\"e\":\"o\",\"t\":1,\"v\":[-1]}",
                "{\"e\":\"o\",\"t\":2,\"v\":[1.1]}", "{\"e\":\"o\",\"v\":[5]}",
                "{\"e\":\"o\",\"t\":1,\"v\":[]}", "{\"e\":\"o\",\"t\":3,\"v\":[5]"}) {
            assertNull(linea, Evento.parse(linea));
        }
    }

    @Test public void sinSenalNoGuardaCeroComoPulso() {
        iniciar(ADULTO);
        bt.recibir("{\"evento\":\"resultado\",\"bpm\":0,\"latidos\":0,\"estado\":\"Sin senal\"," + ADULTO);
        assertEquals(EstadoMedicion.SIN_SENAL, estado);
        assertFalse(medicion.enProceso());
        medicion.guardarPendiente();
        assertTrue(medicion.getHistorial().estaVacio());
    }

    @Test public void descartaResultadoConRangoEquivocado() {
        iniciar(ADULTO);
        bt.recibir(RESULTADO + MENOR);
        assertNull(medicion.getPendiente());
        assertFalse(config.confirmada());
    }

    @Test public void noArchivaUnaClasificacionIncoherente() {
        iniciar(ADULTO);
        bt.recibir(RESULTADO.replace("Normal", "Bradicardia") + ADULTO);
        assertNull(medicion.getPendiente());
        assertFalse(medicion.enProceso());
    }

    @Test public void reinicioYReconexionExigenNuevaConfirmacion() {
        config.aplicarPerfil(infantil);
        iniciar(MENOR);
        bt.recibir("{\"evento\":\"ready\"}");
        assertFalse(medicion.enProceso());
        assertFalse(config.confirmada());
        assertEquals("{\"cmd\":\"perfil\"," + MENOR, bt.ultimo());
        bt.recibir("{\"evento\":\"param\"," + MENOR);
        bt.recibir(ON);
        medicion.reiniciarMedicion();
        bt.recibir(INICIO);
        bt.desconectar();
        assertFalse(medicion.enProceso());
        bt.conectar("");
        bt.recibir(RESULTADO + MENOR);
        assertNull(medicion.getPendiente());
        assertFalse(config.confirmada());
        assertEquals("{\"cmd\":\"perfil\"," + MENOR, bt.ultimo());
    }
}
