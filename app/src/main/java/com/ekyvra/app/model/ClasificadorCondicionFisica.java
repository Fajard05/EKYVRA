package com.ekyvra.app.model;

/** Comparación orientativa de adultos. No altera el intervalo de referencia. */
public final class ClasificadorCondicionFisica {
    private static final int[] INICIOS = {18, 26, 36, 46, 56, 66};
    // Mínimos de Excelente, Muy buena, Buena, Promedio, Debajo del promedio y Baja.
    private static final int[][] HOMBRES = {
            {56,62,66,70,74,82}, {55,62,66,71,75,82}, {57,63,67,71,76,83},
            {58,64,68,72,77,84}, {57,62,68,72,76,82}, {56,62,66,70,74,80}
    };
    private static final int[][] MUJERES = {
            {61,66,70,74,79,85}, {60,65,69,73,77,83}, {60,65,70,74,79,85},
            {61,66,70,74,78,84}, {60,65,69,74,78,84}, {60,65,69,73,77,84}
    };

    private ClasificadorCondicionFisica() {}

    public static CondicionFisica estimar(Configuracion perfil, int bpm) {
        if (perfil.esPredeterminado() || perfil.getEdad() < 18) return null;
        int grupo = INICIOS.length - 1;
        while (perfil.getEdad() < INICIOS[grupo]) grupo--;
        int[] limites = (perfil.getSexo() == Sexo.HOMBRE ? HOMBRES : MUJERES)[grupo];
        for (int i = limites.length - 1; i >= 0; i--) {
            if (bpm >= limites[i]) return CondicionFisica.values()[i];
        }
        return null; // No extrapolar por debajo del primer valor de la tabla.
    }
}
