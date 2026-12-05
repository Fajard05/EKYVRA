package com.ekyvra.app.protocol;

import com.ekyvra.app.model.Configuracion;
import com.ekyvra.app.model.CondicionFisica;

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
 *   {"cmd":"perfil",...}       perfil completo con el IMC ya calculado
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

    /** Consulta de estado puntual ("S"). */
    public static Comando consultarEstado() {
        return () -> "S";
    }

    /**
     * Pregunta al Arduino que perfil tiene cargado ("Q"). El firmware responde
     * con el acuse "param", de modo que la app refleja siempre el estado real
     * del dispositivo: se manda al conectar y cada vez que el Arduino avisa
     * "ready" (se ha reiniciado y ha perdido el perfil de su RAM).
     */
    public static Comando consultarPerfil() {
        return () -> "Q";
    }

    /**
     * Envia el perfil completo al dispositivo, con el IMC ya calculado por la
     * app (el Arduino solo lo clasifica). Rangos identicos a los del .ino:
     * lanzar aqui evita mandar basura al modulo Bluetooth.
     *
     * peso y altura viajan como dato informativo; "fit" solo se incluye si el
     * usuario ha declarado condicion fisica.
     */
    public static Comando guardarPerfil(Configuracion perfil) {
        if (perfil == null) {
            throw new IllegalArgumentException("Perfil nulo");
        }
        if (perfil.esPredeterminado()) {
            throw new IllegalArgumentException("El perfil sigue en Predeterminado");
        }
        Double imc = perfil.getImc();
        if (imc == null) {
            throw new IllegalArgumentException("Faltan peso o altura para calcular el IMC");
        }
        if (imc < Configuracion.IMC_MINIMO || imc > Configuracion.IMC_MAXIMO) {
            throw new IllegalArgumentException("IMC fuera de rango: " + imc);
        }
        CondicionFisica condicion = perfil.getCondicion();
        String fit = (condicion == null) ? "" : ",\"fit\":" + condicion.getNivel();
        String json = String.format(Locale.US,
                "{\"cmd\":\"perfil\",\"edad\":%d,\"peso\":%.1f,\"altura\":%.1f,"
                        + "\"sexo\":\"%s\",\"imc\":%.1f%s}",
                perfil.getEdad(), perfil.getPeso(), perfil.getAltura(),
                perfil.getSexo().getCodigo(), imc, fit);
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
