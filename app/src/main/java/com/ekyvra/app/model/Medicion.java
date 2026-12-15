package com.ekyvra.app.model;

/**
 * Una medicion finalizada y guardada en el historico.
 * Objeto inmutable: una vez creada nunca cambia (patron Value Object).
 */
public final class Medicion {

    private final long fechaMillis;
    private final int bpm;
    private final int latidos;
    private final EstadoMedicion estado;
    private final int umbralBajo;
    private final int umbralAlto;

    public Medicion(long fechaMillis,
                    int bpm,
                    int latidos,
                    EstadoMedicion estado,
                    int umbralBajo,
                    int umbralAlto) {
        this.fechaMillis = fechaMillis;
        this.bpm = bpm;
        this.latidos = latidos;
        this.estado = (estado == null) ? EstadoMedicion.SIN_SENAL : estado;
        this.umbralBajo = umbralBajo;
        this.umbralAlto = umbralAlto;
    }

    public long getFechaMillis() {
        return fechaMillis;
    }

    public int getBpm() {
        return bpm;
    }

    public int getLatidos() {
        return latidos;
    }

    public EstadoMedicion getEstado() {
        return estado;
    }

    public int getUmbralBajo() {
        return umbralBajo;
    }

    public int getUmbralAlto() {
        return umbralAlto;
    }

    /**
     * Combina el estado con los umbrales vigentes para responder
     * "cual fue el bpm y como afecto" en cada fila del historico.
     */
    public String getEfectoDetallado() {
        switch (estado) {
            case NORMAL:
            case BAJO_EDAD:
            case ALTO_EDAD:
                return estado.getEfecto() + " (" + umbralBajo + "-" + umbralAlto + " lpm)";
            case BRADICARDIA:
                return estado.getEfecto() + ": menos de " + umbralBajo + " lpm";
            case TAQUICARDIA:
                return estado.getEfecto() + ": mas de " + umbralAlto + " lpm";
            default:
                return estado.getEfecto();
        }
    }

    @Override
    public String toString() {
        return "Medicion{bpm=" + bpm + ", estado=" + estado + ", fecha=" + fechaMillis + "}";
    }
}
