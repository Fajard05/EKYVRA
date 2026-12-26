package com.ekyvra.app.data;

import com.ekyvra.app.model.EstadoMedicion;
import com.ekyvra.app.model.HistorialFifo;
import com.ekyvra.app.model.Medicion;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

public class HistorialLocalTest {
    private String disco = "[]";
    private int escrituras;

    private HistorialFifo abrir() {
        return HistorialLocal.abrir(disco, json -> {
            disco = json;
            escrituras++;
        });
    }

    private Medicion medicion(int numero) {
        return new Medicion(1_800_000_000_000L + numero, 60 + 2 * numero, 30 + numero,
                EstadoMedicion.NORMAL, 60, 100);
    }

    @Test public void reabrirRecuperaLaMedicionCompletaSinRecalcularElPerfil() {
        Medicion original = new Medicion(1_800_000_000_000L, 64, 32,
                EstadoMedicion.BAJO_EDAD, 67, 103);
        abrir().agregar(original);
        Medicion recuperada = abrir().aLista().get(0);
        assertEquals(original.getFechaMillis(), recuperada.getFechaMillis());
        assertEquals(64, recuperada.getBpm());
        assertEquals(32, recuperada.getLatidos());
        assertEquals(EstadoMedicion.BAJO_EDAD, recuperada.getEstado());
        assertEquals(67, recuperada.getUmbralBajo());
        assertEquals(103, recuperada.getUmbralAlto());
        assertEquals(original.getEfectoDetallado(), recuperada.getEfectoDetallado());
        assertEquals(1, escrituras);
    }

    @Test public void laDieciseisTrasReiniciarExpulsaSoloLaPrimeraTambienEnDisco() throws JSONException {
        for (int i = 1; i <= 16; i++) abrir().agregar(medicion(i));
        assertEquals(16, escrituras);
        assertEquals(15, new JSONArray(disco).length());
        HistorialFifo historial = abrir();
        List<Medicion> vista = historial.aListaMasRecientePrimero();
        assertEquals(15, vista.size());
        for (int i = 0; i < 15; i++) {
            assertEquals(medicion(i + 2).getFechaMillis(), historial.aLista().get(i).getFechaMillis());
            assertEquals(medicion(16 - i).getBpm(), vista.get(i).getBpm());
        }
        assertEquals(16, escrituras);
    }

    @Test public void cambiarElRelojORepetirUnaMedidaNoAlteraElOrdenDeGuardado() {
        HistorialFifo historial = abrir();
        historial.agregar(medicion(4));
        historial.agregar(medicion(2));
        historial.agregar(medicion(2));
        List<Medicion> filas = abrir().aListaMasRecientePrimero();
        assertEquals(3, filas.size());
        assertEquals(64, filas.get(0).getBpm());
        assertEquals(64, filas.get(1).getBpm());
        assertEquals(68, filas.get(2).getBpm());
    }

    @Test public void recuperarEntradasValidasIgnoraFilasRotasYEstadosDesconocidos() throws JSONException {
        abrir().agregar(medicion(1));
        JSONArray filas = new JSONArray(disco);
        filas.put("basura").put(new JSONObject()).put(new JSONArray(disco).getJSONObject(0)
                .put("estado", "DESCONOCIDO"));
        filas.put(new JSONArray(disco).getJSONObject(0).put("bpm", 0));
        filas.put(new JSONArray(disco).getJSONObject(0).put("fecha", 123456L));
        disco = filas.toString();
        List<Medicion> leidas = abrir().aLista();
        assertEquals(2, leidas.size());
        assertEquals(123456L, leidas.get(1).getFechaMillis());
    }

    @Test public void archivoIncompletoPermiteVolverAGuardarYLimpiar() {
        disco = "[{\"fecha\":";
        HistorialFifo historial = abrir();
        assertTrue(historial.estaVacio());
        assertEquals(0, escrituras);
        historial.agregar(medicion(2));
        assertEquals(1, abrir().tamanio());
        abrir().limpiar();
        assertTrue(abrir().estaVacio());
    }
}
