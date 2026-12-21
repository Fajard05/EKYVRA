package com.ekyvra.app.protocol;

import com.ekyvra.app.model.Configuracion;

import java.util.Locale;

/**
 * Fabrica de los comandos del protocolo (patron Factory Method).
 *
 * Debe mantenerse en paralelo con el bloque "PROTOCOLO BLUETOOTH (app -> Arduino)"
 * del fichero EKYVRA.ino:
 *
 *   "R"                        toma la muestra (arranca la prueba de 30 s)
 *   "S"                        consulta estado
 *   "Q"                        consulta el perfil vigente en el Arduino
 *
 * "S" y "Q" son de depuracion manual (Monitor Serie / terminal): los
 * controladores no los mandan, porque el rango se reenvia en cada conexion y
 * su acuse "param" ya sirve de confirmacion.
 *   {"cmd":"perfil",...}       límites inclusivos calculados en Android
 *   {"cmd":"reset"}            vuelve a los valores PREDETERMINADOS de fabrica
 *   {"cmd":"onda","on":N}      activa/desactiva la transmision de la onda
 */
public final class Comandos {

    private Comandos() {
        // clase estatica: no se instancia
    }

    /** Toma la muestra: arranca una prueba de 30 s en el Arduino ("R"). */
    public static Comando reiniciarMedicion() {
        return () -> "R";
    }

    /** Consulta de estado puntual ("S"). Solo depuracion manual: la app no la envia. */
    public static Comando consultarEstado() {
        return () -> "S";
    }

    /** Solicitud de acuse "param" sin cambiar los limites. Solo depuracion manual. */
    public static Comando consultarPerfil() {
        return () -> "Q";
    }

    /** Los datos personales se quedan en el teléfono. */
    public static Comando guardarPerfil(Configuracion perfil) {
        if (perfil == null) {
            throw new IllegalArgumentException("Perfil nulo");
        }
        if (perfil.esPredeterminado()) {
            throw new IllegalArgumentException("El perfil sigue en Predeterminado");
        }
        String json = String.format(Locale.US,
                "{\"cmd\":\"perfil\",\"bpmMin\":%d,\"bpmMax\":%d,\"menor\":%d}",
                perfil.getUmbralBajo(), perfil.getUmbralAlto(), perfil.getRango().menor ? 1 : 0);
        return () -> json;
    }

    /** Boton Reset: restaura los valores predeterminados en el Arduino. */
    public static Comando restablecerPredeterminado() {
        return () -> "{\"cmd\":\"reset\"}";
    }

    /** Activa (true) o apaga (false) la transmision de la onda. */
    public static Comando activarOnda(boolean activa) {
        return () -> "{\"cmd\":\"onda\",\"on\":" + (activa ? 1 : 0) + "}";
    }
}
