package com.ekyvra.app.data;

import android.content.Context;
import android.content.SharedPreferences;
import androidx.core.util.Consumer;

import com.ekyvra.app.model.EstadoMedicion;
import com.ekyvra.app.model.HistorialFifo;
import com.ekyvra.app.model.Medicion;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.List;

/** Una única cola por instalación. El perfil y la señal no se escriben en disco. */
public final class HistorialLocal {
    private static final String CLAVE = "mediciones_v1";

    private HistorialLocal() {}

    public static HistorialFifo abrir(Context contexto) {
        SharedPreferences datos = contexto.getSharedPreferences("historial", Context.MODE_PRIVATE);
        return abrir(datos.getString(CLAVE, "[]"),
                json -> datos.edit().putString(CLAVE, json).apply());
    }

    static HistorialFifo abrir(String json, Consumer<String> guardar) {
        HistorialFifo historial = new HistorialFifo();
        try {
            JSONArray filas = new JSONArray(json);
            for (int i = 0; i < filas.length(); i++) {
                try {
                    JSONObject fila = filas.getJSONObject(i);
                    long fecha = fila.getLong("fecha");
                    int bpm = fila.getInt("bpm");
                    int latidos = fila.getInt("latidos");
                    EstadoMedicion estado = EstadoMedicion.valueOf(fila.getString("estado"));
                    int bajo = fila.getInt("min");
                    int alto = fila.getInt("max");
                    if (fecha <= 0 || bpm <= 0 || latidos <= 0 || bajo <= 0 || alto <= bajo
                            || estado == EstadoMedicion.SIN_SENAL || estado == EstadoMedicion.EN_PROCESO) {
                        continue;
                    }
                    historial.agregar(new Medicion(fecha, bpm, latidos, estado, bajo, alto));
                } catch (JSONException | IllegalArgumentException ignorada) {
                    // Una fila dañada no impide recuperar las demás.
                }
            }
        } catch (JSONException ignorada) {
            // Un archivo ilegible no debe impedir que arranque la aplicación.
        }
        // Suscribirse después de la carga evita sobrescribirla con una cola parcial.
        historial.agregarObservador(recientes -> guardar.accept(serializar(recientes)));
        return historial;
    }

    private static String serializar(List<Medicion> recientes) {
        JSONArray filas = new JSONArray();
        // La vista recibe la más reciente primero. En disco conservamos el orden de
        // inserción, incluso si se cambia la hora del teléfono entre dos tomas.
        for (int i = recientes.size() - 1; i >= 0; i--) {
            Medicion m = recientes.get(i);
            try {
                filas.put(new JSONObject()
                        .put("fecha", m.getFechaMillis())
                        .put("bpm", m.getBpm())
                        .put("latidos", m.getLatidos())
                        .put("estado", m.getEstado().name())
                        .put("min", m.getUmbralBajo())
                        .put("max", m.getUmbralAlto()));
            } catch (JSONException imposible) {
                throw new IllegalStateException(imposible);
            }
        }
        return filas.toString();
    }
}
