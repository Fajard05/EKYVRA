package com.ekyvra.app.protocol;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.ekyvra.app.model.Configuracion;
import com.ekyvra.app.model.CondicionFisica;
import com.ekyvra.app.model.Sexo;

import org.junit.Test;

/** El texto que sale de la app debe coincidir con lo que espera EKYVRA.ino. */
public class ComandosTest {

    @Test
    public void reiniciarYConsultarSonComandosCortos() {
        assertEquals("R", Comandos.reiniciarMedicion().aCadena());
        assertEquals("S", Comandos.consultarEstado().aCadena());
        assertEquals("Q", Comandos.consultarPerfil().aCadena());
    }

    /**
     * El firmware amplia _SS_MAX_RX_BUFF a 128 bytes porque el perfil completo
     * no cabia en los 64 por defecto de SoftwareSerial: si alguna vez crece el
     * JSON por encima de 127 bytes volvera a truncarse alla (sin '\n' final).
     */
    @Test
    public void ningunComandoSuperaElBufferDeRecepcionDelArduino() {
        Configuracion perfilMaximo = Configuracion.predeterminada()
                .conPerfil(120, 300.0, 250.0, Sexo.MUJER, CondicionFisica.BAJA);

        Comando[] comandos = {
                Comandos.reiniciarMedicion(),
                Comandos.consultarEstado(),
                Comandos.consultarPerfil(),
                Comandos.guardarPerfil(perfilMaximo),
                Comandos.restablecerPredeterminado(),
                Comandos.activarOnda(true),
                Comandos.activarOnda(false)
        };
        for (Comando comando : comandos) {
            String linea = comando.aCadena();
            assertTrue("Demasiado largo para el Arduino: " + linea.length() + " > 127",
                    linea.length() <= 127);
        }
    }

    @Test
    public void elPerfilMontaElJsonDelArduinoConElImcYaCalculado() {
        Configuracion perfil = Configuracion.predeterminada()
                .conPerfil(30, 70.0, 170.0, Sexo.HOMBRE, CondicionFisica.BUENA);

        assertEquals("{\"cmd\":\"perfil\",\"edad\":30,\"peso\":70.0,\"altura\":170.0,"
                        + "\"sexo\":\"m\",\"imc\":24.2,\"fit\":2}",
                Comandos.guardarPerfil(perfil).aCadena());
    }

    @Test
    public void sinCondicionFisicaNoSeEnviaElCampoFit() {
        Configuracion perfil = Configuracion.predeterminada()
                .conPerfil(45, 58.5, 165.0, Sexo.MUJER, null);

        assertEquals("{\"cmd\":\"perfil\",\"edad\":45,\"peso\":58.5,\"altura\":165.0,"
                        + "\"sexo\":\"f\",\"imc\":21.5}",
                Comandos.guardarPerfil(perfil).aCadena());
    }

    @Test
    public void restablecerUsaElCmdReset() {
        assertEquals("{\"cmd\":\"reset\"}", Comandos.restablecerPredeterminado().aCadena());
    }

    @Test
    public void activarOndaUsaONoCero() {
        assertEquals("{\"cmd\":\"onda\",\"on\":1}", Comandos.activarOnda(true).aCadena());
        assertEquals("{\"cmd\":\"onda\",\"on\":0}", Comandos.activarOnda(false).aCadena());
    }

    @Test
    public void rechazaPerfilesFueraDeRango() {
        // edad fuera de rango
        try {
            Configuracion.predeterminada().conPerfil(0, 70.0, 170.0, Sexo.HOMBRE, null);
            fail("Debio rechazar la edad 0");
        } catch (IllegalArgumentException esperada) {
            // correcto: no se manda basura al Arduino
        }
        // peso fuera de rango
        try {
            Configuracion.predeterminada().conPerfil(30, 400.0, 170.0, Sexo.HOMBRE, null);
            fail("Debio rechazar el peso 400 kg");
        } catch (IllegalArgumentException esperada) {
            // correcto
        }
        // altura fuera de rango
        try {
            Configuracion.predeterminada().conPerfil(30, 70.0, 10.0, Sexo.HOMBRE, null);
            fail("Debio rechazar la altura 10 cm");
        } catch (IllegalArgumentException esperada) {
            // correcto
        }
        // IMC resultante fuera de rango (acepta 5.0 .. 80.0 el .ino)
        try {
            Configuracion.predeterminada().conPerfil(30, 1.0, 250.0, Sexo.HOMBRE, null);
            fail("Debio rechazar el IMC 0.0");
        } catch (IllegalArgumentException esperada) {
            // correcto
        }
    }
}
