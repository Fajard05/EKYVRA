package com.ekyvra.app.model;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Historico de mediciones con politica FIFO acotada: como maximo
 * {@link #CAPACIDAD_MAXIMA} (15) muestras en memoria; al llegar la 16 se
 * descarta la mas antigua.
 *
 * Es una cola de capacidad limitada (bounded buffer) y, ademas, publica sus
 * cambios mediante la interfaz {@link Observador} (patron Observer), de modo
 * que la vista solo se suscribe y no consulta el modelo en bucle.
 */
public final class HistorialFifo {

    /** Maximo de muestras mantenidas en memoria (requisito del enunciado). */
    public static final int CAPACIDAD_MAXIMA = 15;

    /** Observa cualquier cambio del historico. */
    public interface Observador {
        void onHistorialCambiado(List<Medicion> mediciones);
    }

    private final ArrayDeque<Medicion> elementos = new ArrayDeque<>();
    private final List<Observador> observadores = new ArrayList<>();

    /**
     * Inserta al final (cola) y, si se supera la capacidad, elimina la mas
     * antigua (cabeza). Asi el FIFO nunca crece mas alla de 15.
     */
    public synchronized void agregar(Medicion medicion) {
        if (medicion == null) {
            return;
        }
        while (elementos.size() >= CAPACIDAD_MAXIMA) {
            elementos.removeFirst();
        }
        elementos.addLast(medicion);
        notificar();
    }

    /** Copia en orden cronologico (la mas antigua primero). */
    public synchronized List<Medicion> aLista() {
        return Collections.unmodifiableList(new ArrayList<>(elementos));
    }

    /** Copia para pintar el listado: lo mas reciente arriba. */
    public synchronized List<Medicion> aListaMasRecientePrimero() {
        List<Medicion> lista = new ArrayList<>(elementos);
        Collections.reverse(lista);
        return Collections.unmodifiableList(lista);
    }

    public synchronized int tamanio() {
        return elementos.size();
    }

    public synchronized boolean estaVacio() {
        return elementos.isEmpty();
    }

    public synchronized void limpiar() {
        elementos.clear();
        notificar();
    }

    public synchronized void agregarObservador(Observador observador) {
        if (observador != null && !observadores.contains(observador)) {
            observadores.add(observador);
        }
    }

    public synchronized void eliminarObservador(Observador observador) {
        observadores.remove(observador);
    }

    private synchronized void notificar() {
        List<Medicion> copia = aListaMasRecientePrimero();
        for (Observador observador : new ArrayList<>(observadores)) {
            observador.onHistorialCambiado(copia);
        }
    }
}
