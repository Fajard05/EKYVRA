package com.ekyvra.app.model;

/** Referencias en reposo. La primera columna es la edad mínima en meses cumplidos. */
public final class RangoFrecuenciaCardiaca {
    private static final int[][] TABLA = {
            {0, 123, 164}, {3, 120, 159}, {6, 114, 152}, {9, 109, 145},
            {12, 103, 140}, {18, 98, 135}, {24, 92, 128}, {36, 86, 123},
            {48, 81, 117}, {72, 74, 111}, {96, 67, 103}, {144, 62, 96},
            {180, 58, 92}, {216, 60, 100}
    };

    public final int minimo;
    public final int maximo;
    public final boolean menor;

    private RangoFrecuenciaCardiaca(int[] fila) {
        minimo = fila[1];
        maximo = fila[2];
        menor = fila[0] < 216;
    }

    public static RangoFrecuenciaCardiaca paraMeses(int meses) {
        if (meses < 0 || meses > Configuracion.EDAD_MAXIMA * 12) {
            throw new IllegalArgumentException("Edad fuera de rango");
        }
        int i = TABLA.length - 1;
        while (meses < TABLA[i][0]) i--;
        return new RangoFrecuenciaCardiaca(TABLA[i]);
    }

    public EstadoMedicion clasificar(int bpm) {
        if (bpm <= 0) return EstadoMedicion.SIN_SENAL;
        if (bpm < minimo) return menor ? EstadoMedicion.BAJO_EDAD : EstadoMedicion.BRADICARDIA;
        if (bpm > maximo) return menor ? EstadoMedicion.ALTO_EDAD : EstadoMedicion.TAQUICARDIA;
        return EstadoMedicion.NORMAL;
    }
}
