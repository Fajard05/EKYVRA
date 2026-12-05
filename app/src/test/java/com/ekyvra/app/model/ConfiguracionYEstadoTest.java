package com.ekyvra.app.model;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ConfiguracionYEstadoTest {

    // ---------- Configuracion ----------

    @Test
    public void arrancaPredeterminado() {
        Configuracion configuracion = Configuracion.predeterminada();

        assertTrue(configuracion.esPredeterminado());
        assertEquals(Configuracion.EDAD_PREDETERMINADA, configuracion.getEdad());
        assertEquals("Predeterminado", configuracion.getEtiqueta());
        assertEquals(60, configuracion.getUmbralBajo());
        assertEquals(100, configuracion.getUmbralAlto());
    }

    @Test
    public void alAplicarEdadSaleDePredeterminado() {
        Configuracion configuracion = Configuracion.predeterminada().conEdad(35);

        assertFalse(configuracion.esPredeterminado());
        assertEquals(35, configuracion.getEdad());
        assertEquals("Edad: 35 anos", configuracion.getEtiqueta());
    }

    @Test
    public void elResetVuelveAPredeterminado() {
        Configuracion configuracion = Configuracion.predeterminada()
                .conEdad(70)
                .predeterminadaDeNuevo();

        assertTrue(configuracion.esPredeterminado());
    }

    @Test(expected = IllegalArgumentException.class)
    public void rechazaEdadInvalida() {
        Configuracion.predeterminada().conEdad(0);
    }

    @Test
    public void calculaElImcComoPesoSobreAlturaAlCuadrado() {
        // 70 kg / 1,70 m = 24.2 (redondeado a 1 decimal, igual que el Arduino)
        assertEquals(24.2, Configuracion.calcularImc(70.0, 170.0), 0.0001);
        assertEquals(18.5, Configuracion.calcularImc(53.46, 170.0), 0.05);
    }

    @Test
    public void elPerfilCompletoGuardaTodoYCalculaElImc() {
        Configuracion perfil = Configuracion.predeterminada()
                .conPerfil(30, 70.0, 170.0, Sexo.MUJER, CondicionFisica.MUY_BUENA);

        assertFalse(perfil.esPredeterminado());
        assertEquals(30, perfil.getEdad());
        assertEquals(70.0, perfil.getPeso(), 0.0001);
        assertEquals(170.0, perfil.getAltura(), 0.0001);
        assertEquals(Sexo.MUJER, perfil.getSexo());
        assertEquals(CondicionFisica.MUY_BUENA, perfil.getCondicion());
        assertEquals(24.2, perfil.getImc(), 0.0001);
        assertEquals(CategoriaImc.NORMOPESO, perfil.getCategoriaImc());
        assertEquals("Edad: 30 anos - IMC 24.2", perfil.getEtiqueta());
    }

    @Test
    public void sinPesoNiAlturaNoHayImc() {
        Configuracion soloEdad = Configuracion.predeterminada().conEdad(35);

        assertNull(soloEdad.getImc());
        assertNull(soloEdad.getCategoriaImc());
        assertEquals("Edad: 35 anos", soloEdad.getEtiqueta());
    }

    @Test
    public void clasificaElImcConLosLimitesDeLaGuia() {
        assertEquals(CategoriaImc.BAJO_PESO, CategoriaImc.de(18.4));
        assertEquals(CategoriaImc.NORMOPESO, CategoriaImc.de(18.5));
        assertEquals(CategoriaImc.NORMOPESO, CategoriaImc.de(24.9));
        assertEquals(CategoriaImc.SOBREPESO, CategoriaImc.de(25.0));
        assertEquals(CategoriaImc.SOBREPESO, CategoriaImc.de(29.9));
        assertEquals(CategoriaImc.OBESIDAD, CategoriaImc.de(30.0));
        assertEquals(CategoriaImc.OBESIDAD, CategoriaImc.de(45.7));
    }

    @Test
    public void elSexoYLaCondicionUsanLosLiteralesDelArduino() {
        assertEquals("f", Sexo.MUJER.getCodigo());
        assertEquals("m", Sexo.HOMBRE.getCodigo());
        assertEquals(0, CondicionFisica.EXCELENTE.getNivel());
        assertEquals(5, CondicionFisica.BAJA.getNivel());
        assertEquals("Por debajo del promedio",
                CondicionFisica.DEBAJO_PROMEDIO.getEtiqueta());
    }

    // ---------- EstadoMedicion ----------

    @Test
    public void traduceLosLiteralesDelArduino() {
        assertEquals(EstadoMedicion.NORMAL, EstadoMedicion.desdeArduino("Normal"));
        assertEquals(EstadoMedicion.BRADICARDIA, EstadoMedicion.desdeArduino("Bradicardia"));
        assertEquals(EstadoMedicion.TAQUICARDIA, EstadoMedicion.desdeArduino("Taquicardia"));
        assertEquals(EstadoMedicion.SIN_SENAL, EstadoMedicion.desdeArduino("Sin senal"));
        assertNull(EstadoMedicion.desdeArduino("cualquier-cosa"));
        assertNull(EstadoMedicion.desdeArduino(null));
    }

    /** Estados que el firmware envia a los menores de 18 anios (RANGOS_EDAD). */
    @Test
    public void traduceLosEstadosPorEdadDelArduino() {
        assertEquals(EstadoMedicion.BAJO_EDAD,
                EstadoMedicion.desdeArduino("Bajo para la edad"));
        assertEquals(EstadoMedicion.ALTO_EDAD,
                EstadoMedicion.desdeArduino("Alto para la edad"));
        // el acuse de arranque del Arduino
        assertEquals(EstadoMedicion.EN_PROCESO, EstadoMedicion.desdeArduino("calibrando"));
    }

    @Test
    public void elEfectoExplicaComoAfectoLaMedicion() {
        Medicion taquicardia = new Medicion(0L, 168, 84, EstadoMedicion.TAQUICARDIA, 60, 100);
        Medicion normal = new Medicion(0L, 72, 36, EstadoMedicion.NORMAL, 60, 100);

        assertTrue(taquicardia.getEfectoDetallado().contains("mas de 100 lpm"));
        assertTrue(normal.getEfectoDetallado().contains("60-100 lpm"));
        assertEquals(168, taquicardia.getBpm());
    }
}
