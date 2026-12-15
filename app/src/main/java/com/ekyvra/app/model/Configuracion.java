package com.ekyvra.app.model;

import java.util.Locale;

/** Perfil inmutable local. Solo el rango y el indicador de minoría de edad viajan por Bluetooth. */
public final class Configuracion {

    /** Valor mostrado en años sin perfil. Internamente -1 distingue el perfil de 0 meses. */
    public static final int EDAD_PREDETERMINADA = 0;

    public static final int EDAD_MINIMA = 1;
    public static final int EDAD_MAXIMA = 120;
    public static final double PESO_MINIMO = 1.0;      // kg
    public static final double PESO_MAXIMO = 300.0;    // kg
    public static final double ALTURA_MINIMA = 30.0;   // cm
    public static final double ALTURA_MAXIMA = 250.0;  // cm

    public static final double IMC_MINIMO = 5.0;
    public static final double IMC_MAXIMO = 80.0;

    // Límites de categoría de IMC en adultos.
    public static final double IMC_LIMITE_BAJO_PESO = 18.5;
    public static final double IMC_LIMITE_SOBREPESO = 25.0;
    public static final double IMC_LIMITE_OBESIDAD = 30.0;

    private final int edadMeses;
    private final double peso;                 // kg; 0 = sin dato
    private final double altura;               // cm; 0 = sin dato
    private final Sexo sexo;
    private final CondicionFisica condicion;    // null = sin declarar
    private final RangoFrecuenciaCardiaca rango;

    private Configuracion(int meses, double peso, double altura, Sexo sexo,
                          CondicionFisica condicion) {
        this.edadMeses = meses;
        this.peso = peso;
        this.altura = altura;
        this.sexo = sexo;
        this.condicion = condicion;
        this.rango = RangoFrecuenciaCardiaca.paraMeses(meses < 0 ? 216 : meses);
    }

    /** Arranque de fabrica: "Predeterminado". */
    public static Configuracion predeterminada() {
        return new Configuracion(-1, 0, 0, Sexo.HOMBRE, null);
    }

    public boolean esPredeterminado() {
        return edadMeses < 0;
    }

    public int getEdad() {
        return esPredeterminado() ? EDAD_PREDETERMINADA : edadMeses / 12;
    }

    public RangoFrecuenciaCardiaca getRango() {
        return rango;
    }

    public double getPeso() {
        return peso;
    }

    public double getAltura() {
        return altura;
    }

    public Sexo getSexo() {
        return sexo;
    }

    /** Condicion fisica declarada; null si el usuario no la ha elegido. */
    public CondicionFisica getCondicion() {
        return condicion;
    }

    public int getUmbralBajo() {
        return rango.minimo;
    }

    public int getUmbralAlto() {
        return rango.maximo;
    }

    /** IMC redondeado a un decimal. */
    public static double calcularImc(double pesoKg, double alturaCm) {
        if (alturaCm <= 0) {
            throw new IllegalArgumentException("La altura debe ser mayor que 0");
        }
        double metros = alturaCm / 100.0;
        double imc = pesoKg / (metros * metros);
        return Math.round(imc * 10.0) / 10.0;
    }

    /** IMC del perfil; null si faltan peso o altura. */
    public Double getImc() {
        if (peso <= 0 || altura <= 0) {
            return null;
        }
        return calcularImc(peso, altura);
    }

    /** Categoria de IMC (Seccion 7); null si no hay IMC calculable. */
    public CategoriaImc getCategoriaImc() {
        Double imc = getImc();
        return imc == null || rango.menor ? null : CategoriaImc.de(imc);
    }

    // ---------------------------------------------------------------
    //  Copias validadas (cada una devuelve un objeto nuevo)
    // ---------------------------------------------------------------

    /**
     * Perfil completo validado: edad 1..120, peso 1..300 kg, altura 30..250 cm
     * e IMC resultante dentro de 5.0..80.0.
     *
     * @throws IllegalArgumentException con el motivo concreto para el usuario
     */
    public Configuracion conPerfil(int nuevaEdad, double nuevoPeso, double nuevaAltura,
                                   Sexo nuevoSexo, CondicionFisica nuevaCondicion) {
        validarEdad(nuevaEdad);
        return conPerfilMeses(nuevaEdad * 12, nuevoPeso, nuevaAltura, nuevoSexo, nuevaCondicion);
    }

    public Configuracion conPerfilMeses(int meses, double nuevoPeso, double nuevaAltura,
                                         Sexo nuevoSexo, CondicionFisica nuevaCondicion) {
        if (meses < 0) throw new IllegalArgumentException("Edad en meses no válida");
        validarRango(nuevoPeso, PESO_MINIMO, PESO_MAXIMO,
                "El peso debe estar entre " + PESO_MINIMO + " y " + PESO_MAXIMO + " kg");
        validarRango(nuevaAltura, ALTURA_MINIMA, ALTURA_MAXIMA,
                "La altura debe estar entre " + ALTURA_MINIMA + " y " + ALTURA_MAXIMA + " cm");
        if (nuevoSexo == null) {
            throw new IllegalArgumentException("Falta el sexo");
        }
        double imc = calcularImc(nuevoPeso, nuevaAltura);
        if (imc < IMC_MINIMO || imc > IMC_MAXIMO) {
            throw new IllegalArgumentException("El IMC calculado (" + imc
                    + ") esta fuera del rango valido (" + IMC_MINIMO + " - " + IMC_MAXIMO + ")");
        }
        return new Configuracion(meses, nuevoPeso, nuevaAltura, nuevoSexo, nuevaCondicion);
    }

    /** Copia con edad en años cumplidos. */
    public Configuracion conEdad(int nuevaEdad) {
        validarEdad(nuevaEdad);
        return new Configuracion(nuevaEdad * 12, peso, altura, sexo, condicion);
    }

    /** Vuelve al modo Predeterminado (sin edad, peso, altura ni condicion). */
    public Configuracion predeterminadaDeNuevo() {
        return predeterminada();
    }

    /** Etiqueta para la seccion de configuracion. */
    public String getEtiqueta() {
        if (esPredeterminado()) {
            return "Predeterminado";
        }
        StringBuilder texto = new StringBuilder("Edad: ");
        if (edadMeses < 24 || edadMeses % 12 != 0) texto.append(edadMeses).append(" meses");
        else texto.append(getEdad()).append(" anos");
        Double imc = getImc();
        if (imc != null) {
            texto.append(" - IMC ").append(String.format(Locale.US, "%.1f", imc));
        }
        return texto.toString();
    }

    private static void validarEdad(int valor) {
        if (valor < EDAD_MINIMA || valor > EDAD_MAXIMA) {
            throw new IllegalArgumentException(
                    "La edad debe estar entre " + EDAD_MINIMA + " y " + EDAD_MAXIMA + " anos");
        }
    }

    private static void validarRango(double valor, double minimo, double maximo, String mensaje) {
        if (Double.isNaN(valor) || valor < minimo || valor > maximo) {
            throw new IllegalArgumentException(mensaje);
        }
    }
}
