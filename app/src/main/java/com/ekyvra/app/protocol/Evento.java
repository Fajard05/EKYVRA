package com.ekyvra.app.protocol;

import com.ekyvra.app.model.Configuracion;
import com.ekyvra.app.model.EstadoMedicion;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Locale;

/** Frontera del enlace: una línea incompleta nunca se convierte en un pulso de cero. */
public final class Evento {

    /**
     * Duracion de la toma. Debe coincidir con DURACION_PRUEBA en EKYVRA.ino:
     * de aqui salen los limites de validacion de "muestra", "resultado" y la onda.
     */
    public static final int SEGUNDOS = 30;
    public static final long MILISEGUNDOS = 30000L;

    /** Techo teorico de latidos en una toma: 30000 ms / 275 ms de anti-rebote del firmware. */
    public static final int MAX_LATIDOS = 110;

    /** BPM por latido en una toma completa: 60000 / 30000 = 2 (identidad que exige el firmware). */
    public static final int BPM_POR_LATIDO = (int) (60000L / MILISEGUNDOS);

    public enum Tipo { READY, INICIO, PARAM, ESTADO, MUESTRA, ONDA, RESULTADO, ERROR, ONDA_MUESTREO }

    private final Tipo tipo;
    private final JSONObject json;
    private final int[] muestras;

    private Evento(Tipo tipo, JSONObject json, int[] muestras) {
        this.tipo = tipo;
        this.json = json;
        this.muestras = muestras;
    }

    private static int entero(Object valor) {
        return valor instanceof Integer ? (int) valor : -1;
    }

    public static Evento parse(String linea) {
        if (linea == null || linea.length() > 256 || !linea.trim().endsWith("}")) return null;
        try {
            JSONObject json = new JSONObject(linea);
            if ("o".equals(json.optString("e"))) {
                JSONArray valores = json.getJSONArray("v");
                int n = valores.length();
                if (n < 1 || n > 10 || entero(json.opt("t")) < 0) return null;
                int[] muestras = new int[n];
                for (int i = 0; i < n; i++) {
                    muestras[i] = entero(valores.get(i));
                    if (muestras[i] < 0 || muestras[i] > 1023) return null;
                }
                return new Evento(Tipo.ONDA_MUESTREO, json, muestras);
            }
            Tipo tipo = Tipo.valueOf(json.getString("evento").toUpperCase(Locale.ROOT));
            if (tipo == Tipo.ONDA_MUESTREO) return null;
            Evento e = new Evento(tipo, json, null);
            if (tipo == Tipo.PARAM) {
                int bajo = entero(json.opt("bpmMin")), alto = entero(json.opt("bpmMax"));
                int menor = entero(json.opt("menor"));
                if (bajo <= 0 || alto <= bajo || alto > 60000 / 275 || (menor != 0 && menor != 1)) return null;
            }
            if (tipo == Tipo.RESULTADO || tipo == Tipo.MUESTRA || tipo == Tipo.ESTADO) {
                if (e.getBpm() < 0 || e.getLatidos() < 0) return null;
                if (tipo == Tipo.MUESTRA && (e.getRestantes() < 0 || e.getRestantes() > SEGUNDOS)) return null;
            }
            return e;
        } catch (JSONException | IllegalArgumentException ex) {
            return null;
        }
    }

    public boolean coincideCon(Configuracion perfil) {
        return entero(json.opt("bpmMin")) == perfil.getUmbralBajo()
                && entero(json.opt("bpmMax")) == perfil.getUmbralAlto()
                && entero(json.opt("menor")) == (perfil.getRango().menor ? 1 : 0);
    }

    public Tipo getTipo() { return tipo; }
    public int getBpm() { return entero(json.opt("bpm")); }
    public int getLatidos() { return entero(json.opt("latidos")); }
    public int getRestantes() { return entero(json.opt("restantes")); }
    public int getTiempo() { return entero(json.opt("t")); }
    public int[] getMuestras() { return muestras == null ? null : muestras.clone(); }
    public EstadoMedicion getEstado() { return EstadoMedicion.desdeArduino(json.optString("estado")); }
    public boolean esOndaDisponible() { return "on".equals(json.optString("estado")); }
}
