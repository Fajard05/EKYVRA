package com.ekyvra.app.model;

import java.util.Locale;

/**
 * Configuracion que la app puede enviar al Arduino: perfil completo
 * (edad, peso, altura, sexo y condicion fisica).
 *
 * Inmutable: cada cambio produce un objeto nuevo, lo que evita estados a medias
 * y facilita las pruebas. Mientras {@link #esPredeterminado()} sea true la app
 * NO envia nada al dispositivo (decision acordada): el Arduino sigue con sus
 * valores de fabrica. El IMC se calcula aqui, en el modelo, y viaja en el JSON
 * porque el firmware solo lo clasifica (ver Seccion 7 de EKYVRA.ino).
 */
public final class Configuracion {

    /** Edad "sin registrar" = modo Predeterminado (coincide con PRED_EDAD del Arduino). */
    public static final int EDAD_PREDETERMINADA = 0;

    /** Umbrales que el Arduino anuncia (UMBRAL_BRADICARDIA/UMBRAL_TAQUICARDIA). */
    public static final int UMBRAL_BAJO_PREDETERMINADO = 60;
    public static final int UMBRAL_ALTO_PREDETERMINADO = 100;

    // ---- Rangos de validacion (los mismos que acepta el Arduino) ----
    public static final int EDAD_MINIMA = 1;
    public static final int EDAD_MAXIMA = 120;
    public static final double PESO_MINIMO = 1.0;      // kg
    public static final double PESO_MAXIMO = 300.0;    // kg
    public static final double ALTURA_MINIMA = 30.0;   // cm
    public static final double ALTURA_MAXIMA = 250.0;  // cm

    /** Rango de IMC que el Arduino acepta en aplicarPerfil(): 5.0 .. 80.0. */
    public static final double IMC_MINIMO = 5.0;
    public static final double IMC_MAXIMO = 80.0;

    // ---- Limites de categoria de IMC (IMC_LIMITE del .ino: 185/250/300 x10) ----
    public static final double IMC_LIMITE_BAJO_PESO = 18.5;
    public static final double IMC_LIMITE_SOBREPESO = 25.0;
    public static final double IMC_LIMITE_OBESIDAD = 30.0;

    private final int edad;
    private final double peso;                 // kg; 0 = sin dato
    private final double altura;               // cm; 0 = sin dato
    private final Sexo sexo;
    private final CondicionFisica condicion;    // null = sin declarar
    private final int umbralBajo;
    private final int umbralAlto;

    private Configuracion(int edad, double peso, double altura, Sexo sexo,
                          CondicionFisica condicion, int umbralBajo, int umbralAlto) {
        this.edad = edad;
        this.peso = peso;
        this.altura = altura;
        this.sexo = sexo;
        this.condicion = condicion;
        this.umbralBajo = umbralBajo;
        this.umbralAlto = umbralAlto;
    }

    /** Arranque de fabrica: "Predeterminado". */
    public static Configuracion predeterminada() {
        return new Configuracion(EDAD_PREDETERMINADA, 0, 0, Sexo.HOMBRE, null,
                UMBRAL_BAJO_PREDETERMINADO,
                UMBRAL_ALTO_PREDETERMINADO);
    }

    /** true mientras no se ha registrado ninguna edad (la app no envia nada). */
    public boolean esPredeterminado() {
        return edad == EDAD_PREDETERMINADA;
    }

    public int getEdad() {
        return edad;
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
        return umbralBajo;
    }

    public int getUmbralAlto() {
        return umbralAlto;
    }

    // ---------------------------------------------------------------
    //  IMC: se calcula en la app (peso / altura^2) y se manda en el JSON
    // ---------------------------------------------------------------

    /** IMC redondeado a 1 decimal, con el mismo redondeo que guarda el .ino. */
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
        return imc == null ? null : CategoriaImc.de(imc);
    }

    // ---------------------------------------------------------------
    //  Copias validadas (cada una devuelve un objeto nuevo)
    // ---------------------------------------------------------------

    /**
     * Perfil completo validado: edad 1..120, peso 1..300 kg, altura 30..250 cm
     * e IMC resultante dentro del 5.0..80.0 que acepta el Arduino.
     *
     * @throws IllegalArgumentException con el motivo concreto para el usuario
     */
    public Configuracion conPerfil(int nuevaEdad, double nuevoPeso, double nuevaAltura,
                                   Sexo nuevoSexo, CondicionFisica nuevaCondicion) {
        validarEdad(nuevaEdad);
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
        return new Configuracion(nuevaEdad, nuevoPeso, nuevaAltura, nuevoSexo,
                nuevaCondicion, umbralBajo, umbralAlto);
    }

    /** Copia con una nueva edad (valida el rango como en el Arduino: 1..120). */
    public Configuracion conEdad(int nuevaEdad) {
        validarEdad(nuevaEdad);
        return new Configuracion(nuevaEdad, peso, altura, sexo, condicion,
                umbralBajo, umbralAlto);
    }

    /** Copia con los umbrales que el Arduino confirma en el acuse "param". */
    public Configuracion conUmbrales(int nuevoBajo, int nuevoAlto) {
        return new Configuracion(edad, peso, altura, sexo, condicion,
                nuevoBajo, nuevoAlto);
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
        StringBuilder texto = new StringBuilder("Edad: ").append(edad).append(" anos");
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
        if (valor < minimo || valor > maximo) {
            throw new IllegalArgumentException(mensaje);
        }
    }
}
