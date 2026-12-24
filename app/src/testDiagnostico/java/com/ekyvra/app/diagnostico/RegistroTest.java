package com.ekyvra.app.diagnostico;

import org.junit.Test;
import static org.junit.Assert.*;
import static java.nio.charset.StandardCharsets.UTF_8;

public class RegistroTest {
    private final Registro r = new Registro();

    @Test public void conservaResumenDeLasPruebasAunqueSeLleneElRegistro() {
        r.prueba("Opciones BLE: FFE1");
        r.prueba("Q recibió param · FFE1");
        for (int i = 0; i < 130; i++) r.agregar("onda");
        assertTrue(r.resumenBle().contains("Q recibió param"));
        r.reiniciar();
        assertFalse(r.resumenBle().contains("FFE1"));
    }

    @Test public void paramSinRangoNoSePresentaComoConsultaExitosa() {
        r.enviar("Q", 0);
        r.linea("{\"evento\":\"param\"}", 45);
        assertTrue(r.pendiente());
        assertTrue(r.texto().contains("inválido"));
    }

    @Test public void escrituraLocalNoConfirmaRespuesta() {
        r.enviar("Q", 0);
        r.tx = 2;
        r.vencer();
        assertTrue(r.respuesta.contains("0 bytes"));
        assertFalse(r.pendiente());
    }

    @Test public void fragmentoSinSaltoDeLineaCuentaComoRecepcion() {
        r.recibir("previo".getBytes(UTF_8));
        r.enviar("Q", 0);
        r.recibir(new byte[]{'{', (byte) 255});
        r.vencer();
        assertTrue(r.respuesta.contains("2 bytes"));
        assertTrue(r.texto().contains("\\xFF"));
    }

    @Test public void estadoSeReconoceSoloParaConsultaS() {
        String estado = "{\"evento\":\"estado\",\"bpm\":0,\"latidos\":0}";
        r.enviar("Q", 0);
        r.linea(estado, 20);
        assertTrue(r.pendiente());
        r.enviar("S", 50);
        r.linea(estado, 120);
        assertFalse(r.pendiente());
        assertTrue(r.respuesta.contains("70 ms"));
    }

    @Test public void distingueRangoYOnda() {
        r.enviar("{\"cmd\":\"reset\"}", 0);
        r.linea("{\"evento\":\"param\",\"bpmMin\":60,\"bpmMax\":100,\"menor\":0}", 60);
        assertFalse(r.pendiente());
        r.enviar("{\"cmd\":\"onda\",\"on\":1}", 61);
        assertTrue(r.pendiente());
        r.linea("{\"evento\":\"onda\",\"estado\":\"on\"}", 112);
        assertTrue(r.respuesta.contains("onda"));
        assertFalse(r.pendiente());
    }

    @Test public void distingueErrorArduinoDeJsonInvalido() {
        r.enviar("S", 0);
        r.linea("basura", 1);
        assertTrue(r.pendiente());
        assertTrue(r.texto().contains("JSON inválido"));
        r.linea("{\"evento\":\"error\",\"estado\":\"comando\"}", 2);
        assertFalse(r.pendiente());
        assertTrue(r.respuesta.contains("error"));
    }

    @Test public void registroAcotadoYReinicioDeSesion() {
        r.agregar("antiguo");
        for (int i = 0; i < 120; i++) r.agregar("nuevo");
        assertFalse(r.texto().contains("antiguo"));
        r.enviar("Q", 0);
        r.recibir(new byte[]{10});
        r.reiniciar();
        assertEquals(0, r.rx);
        assertFalse(r.pendiente());
        r.limpiar();
        assertEquals("", r.texto());
    }
}
