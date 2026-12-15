package com.ekyvra.app.controller;

import com.ekyvra.app.bluetooth.BluetoothService;
import com.ekyvra.app.bluetooth.Dispositivo;
import com.ekyvra.app.model.CondicionFisica;
import com.ekyvra.app.model.Configuracion;
import com.ekyvra.app.model.EstadoMedicion;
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
    private static class EnlaceLocal implements BluetoothService {
        final List<Observador> oyentes = new ArrayList<>();
        final List<String> enviados = new ArrayList<>();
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
    private final ControladorConfiguracion config = new ControladorConfiguracion(bt);
    private final ControladorMedicion medicion = new ControladorMedicion(bt, config);
    private final Configuracion infantil = Configuracion.predeterminada().conPerfil(10, 32, 140, Sexo.HOMBRE, null);
    private final List<int[]> ondas = new ArrayList<>();
    private String detalle;
    private EstadoMedicion estado;
    private int bpm;

    public EnlaceTest() { medicion.agregarObservador(this); }
    public void onOnda(int[] muestras) { ondas.add(muestras); }
    public void onDisponibilidadOnda(boolean disponible) {}
    public void onResultadoPendiente(Medicion m, String texto) { detalle = texto; }
    public void onMensaje(String mensaje) {}
    public void onProgreso(int pulso, int latidos, int restantes, EstadoMedicion valor, boolean activo) {
        estado = valor;
        bpm = pulso;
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

    @Test public void recibeProgresoYCalculaCondicionEnElMovil() {
        config.aplicarPerfil(Configuracion.predeterminada().conPerfil(20, 70, 170, Sexo.HOMBRE, CondicionFisica.BUENA));
        iniciar(ADULTO);
        bt.recibir("{\"evento\":\"muestra\",\"bpm\":72,\"latidos\":18,\"restantes\":15}");
        assertEquals(72, bpm);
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
