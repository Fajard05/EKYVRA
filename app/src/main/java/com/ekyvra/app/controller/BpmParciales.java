package com.ekyvra.app.controller;

import com.ekyvra.app.protocol.Evento;

/** Datos informativos de una sola toma. Solo «resultado» puede crear una Medicion. */
final class BpmParciales {
    private static final long INTERVALO_MS = 5000;
    private static final long MARGEN_MS = 2000;
    private int segundosAnteriores = Evento.SEGUNDOS + 1;
    private int tConsulta;
    private long enviada, recibido;
    private boolean esperando;
    private Evento ultimo;

    // SoftwareSerial bloquea el muestreo al responder. Solo preguntar tras un lote reciente,
    // sin reintentos si falta la respuesta y dejando libre el final de la toma.
    boolean consultar(int t, long ahora, long inicioToma) {
        long transcurrido = ahora - inicioToma;
        if (segundosAnteriores <= Evento.SEGUNDOS || esperando
                || t - tConsulta < INTERVALO_MS || ahora - enviada < INTERVALO_MS
                || transcurrido - t >= 1000 || transcurrido >= Evento.MILISEGUNDOS - MARGEN_MS) {
            return false;
        }
        tConsulta = t;
        enviada = ahora;
        esperando = true;
        return true;
    }

    boolean esperandoEstado() { return esperando; }

    boolean consultaAgotada(long ahora) { return esperando && ahora - enviada >= MARGEN_MS; }

    boolean estado(Evento e, long ahora) {
        if (!esperando || consultaAgotada(ahora)) return false;
        esperando = false;
        return aceptar(e, ahora);
    }

    boolean muestra(Evento e, long ahora, long retraso) {
        if (e.getRestantes() >= segundosAnteriores) return false;
        segundosAnteriores = e.getRestantes();
        esperando = false;
        return retraso < MARGEN_MS && aceptar(e, ahora);
    }

    private boolean aceptar(Evento e, long ahora) {
        if (e.getLatidos() > Evento.MAX_LATIDOS || e.getBpm() > Evento.MAX_LATIDOS * Evento.BPM_POR_LATIDO
                || (e.getBpm() == 0) != (e.getLatidos() == 0)
                || (ultimo != null && e.getLatidos() < ultimo.getLatidos())) return false;
        ultimo = e;
        recibido = ahora;
        return true;
    }

    Evento vigente(long ahora) {
        return ahora - recibido < INTERVALO_MS + MARGEN_MS ? ultimo : null;
    }
}
