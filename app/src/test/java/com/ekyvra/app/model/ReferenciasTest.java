package com.ekyvra.app.model;

import static org.junit.Assert.*;
import static com.ekyvra.app.model.EstadoMedicion.*;
import org.junit.Test;

public class ReferenciasTest {
    private final Configuracion base = Configuracion.predeterminada();

    @Test public void limitesAdultosInclusivosYSinSenal() {
        RangoFrecuenciaCardiaca r = base.conEdad(18).getRango();
        assertEquals(SIN_SENAL, r.clasificar(0));
        assertEquals(BRADICARDIA, r.clasificar(59));
        assertEquals(NORMAL, r.clasificar(60));
        assertEquals(NORMAL, r.clasificar(100));
        assertEquals(TAQUICARDIA, r.clasificar(101));
    }

    @Test public void rangosPediatricosHastaElMesAnteriorAlCumpleanos() {
        int[] meses = {0,3,6,9,12,18,24,36,48,72,96,144,180,216};
        int[] bajos = {123,120,114,109,103,98,92,86,81,74,67,62,58};
        int[] altos = {164,159,152,145,140,135,128,123,117,111,103,96,92};
        for (int i = 0; i < bajos.length; i++) {
            for (int mes : new int[]{meses[i], meses[i + 1] - 1}) {
                RangoFrecuenciaCardiaca r = RangoFrecuenciaCardiaca.paraMeses(mes);
                assertEquals(BAJO_EDAD, r.clasificar(bajos[i] - 1));
                assertEquals(NORMAL, r.clasificar(bajos[i]));
                assertEquals(NORMAL, r.clasificar(altos[i]));
                assertEquals(ALTO_EDAD, r.clasificar(altos[i] + 1));
            }
        }
    }

    @Test public void ceroMesesNoEsPredeterminadoNiUsaTablasAdultas() {
        Configuracion bebe = base.conPerfilMeses(0, 3.5, 51, Sexo.MUJER, null);
        assertFalse(bebe.esPredeterminado());
        assertEquals(123, bebe.getUmbralBajo());
        assertNull(bebe.getCategoriaImc());
        assertNull(ClasificadorCondicionFisica.estimar(bebe, 130));
    }

    @Test public void perfilNoValidoNoProduceRango() {
        assertThrows(IllegalArgumentException.class, () -> base.conPerfilMeses(-1, 4, 55, Sexo.HOMBRE, null));
        assertThrows(IllegalArgumentException.class, () -> base.conPerfilMeses(1441, 65, 170, Sexo.MUJER, null));
        assertThrows(IllegalArgumentException.class, () -> base.conPerfil(32, Double.NaN, 170, Sexo.HOMBRE, null));
    }

    @Test public void imcYCondicionDeclaradaNoCambianLosBpm() {
        Configuracion perfil = base.conPerfil(20, 95, 170, Sexo.HOMBRE, CondicionFisica.BUENA);
        assertEquals(CategoriaImc.OBESIDAD, perfil.getCategoriaImc());
        assertEquals(NORMAL, perfil.getRango().clasificar(82));
        assertEquals(CondicionFisica.BAJA, ClasificadorCondicionFisica.estimar(perfil, 82));
        assertEquals(CondicionFisica.BUENA, perfil.getCondicion());
        assertNull(ClasificadorCondicionFisica.estimar(perfil, 55));
        assertNull(ClasificadorCondicionFisica.estimar(base, 70));
    }

    @Test public void atletaDeclaradoYEstadoDelPulsoSonResultadosIndependientes() {
        Configuracion hombre = base.conPerfil(20, 70, 175, Sexo.HOMBRE, CondicionFisica.EXCELENTE);
        Configuracion mujer = base.conPerfil(20, 70, 175, Sexo.MUJER, null);
        assertEquals(60, hombre.getUmbralBajo());
        assertEquals(100, hombre.getUmbralAlto());
        assertEquals(NORMAL, hombre.getRango().clasificar(72));
        assertEquals(NORMAL, mujer.getRango().clasificar(72));
        assertEquals(CondicionFisica.PROMEDIO, ClasificadorCondicionFisica.estimar(hombre, 72));
        assertEquals(CondicionFisica.BUENA, ClasificadorCondicionFisica.estimar(mujer, 72));
        assertEquals(BRADICARDIA, hombre.getRango().clasificar(58));
        assertEquals(CondicionFisica.EXCELENTE, ClasificadorCondicionFisica.estimar(hombre, 58));
        assertNull(ClasificadorCondicionFisica.estimar(hombre, 50));
    }

    @Test public void cambiosDeGrupoParaAmbosSexos() {
        int[] edades = {18,25,26,35,36,45,46,55,56,65,66,120};
        int[] hombres = {82,82,82,82,83,83,84,84,82,82,80,80};
        int[] mujeres = {85,85,83,83,85,85,84,84,84,84,84,84};
        for (int i = 0; i < edades.length; i++) {
            for (Sexo sexo : Sexo.values()) {
                Configuracion perfil = base.conPerfil(edades[i], 65, 170, sexo, null);
                int limite = sexo == Sexo.HOMBRE ? hombres[i] : mujeres[i];
                assertEquals(CondicionFisica.DEBAJO_PROMEDIO, ClasificadorCondicionFisica.estimar(perfil, limite - 1));
                assertEquals(CondicionFisica.BAJA, ClasificadorCondicionFisica.estimar(perfil, limite));
            }
        }
    }
}
