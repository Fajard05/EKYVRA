package com.ekyvra.app.model;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/** Politica FIFO acotada del historico: nunca mas de 15 muestras. */
public class HistorialFifoTest {

    private static Medicion medicion(int bpm) {
        return new Medicion(0L, bpm, bpm, EstadoMedicion.NORMAL, 60, 100);
    }

    @Test
    public void guardaComoMaximoQuinceMuestras() {
        HistorialFifo historial = new HistorialFifo();

        for (int i = 1; i <= 40; i++) {
            historial.agregar(medicion(i));
        }

        assertEquals(HistorialFifo.CAPACIDAD_MAXIMA, historial.tamanio());
        assertEquals(15, HistorialFifo.CAPACIDAD_MAXIMA);
    }

    @Test
    public void alLlenarseDescartaLaMasAntigua() {
        HistorialFifo historial = new HistorialFifo();

        for (int i = 1; i <= 15; i++) {
            historial.agregar(medicion(i));
        }
        historial.agregar(medicion(99));      // 16a: expulsa la primera (1)

        List<Medicion> cronologico = historial.aLista();
        assertEquals(15, cronologico.size());
        assertEquals(2, cronologico.get(0).getBpm());    // la mas antigua sobreviviente
        assertEquals(99, cronologico.get(14).getBpm());  // la nueva queda al final
    }

    @Test
    public void conservaElOrdenCronologico() {
        HistorialFifo historial = new HistorialFifo();
        historial.agregar(medicion(70));
        historial.agregar(medicion(80));
        historial.agregar(medicion(90));

        List<Medicion> cronologico = historial.aLista();
        assertEquals(70, cronologico.get(0).getBpm());
        assertEquals(90, cronologico.get(2).getBpm());

        List<Medicion> recientePrimero = historial.aListaMasRecientePrimero();
        assertEquals(90, recientePrimero.get(0).getBpm());
        assertEquals(70, recientePrimero.get(2).getBpm());
    }

    @Test
    public void avisaALosObservadores() {
        HistorialFifo historial = new HistorialFifo();
        final List<Integer> tamanios = new ArrayList<>();
        historial.agregarObservador(lista -> tamanios.add(lista.size()));

        historial.agregar(medicion(60));
        historial.agregar(medicion(65));

        assertEquals(2, tamanios.size());
        assertEquals(Integer.valueOf(2), tamanios.get(1));
        assertTrue(historial.aLista().size() == 2);
    }

    @Test
    public void limpiarDejaElHistoricoVacio() {
        HistorialFifo historial = new HistorialFifo();
        historial.agregar(medicion(72));
        historial.limpiar();

        assertTrue(historial.estaVacio());
        assertEquals(0, historial.tamanio());
    }
}
