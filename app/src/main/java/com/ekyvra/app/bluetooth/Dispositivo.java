package com.ekyvra.app.bluetooth;

/** Dato minimo de un dispositivo Bluetooth pareado (sin dependencias de Android). */
public final class Dispositivo {

    private final String direccion;
    private final String nombre;

    public Dispositivo(String direccion, String nombre) {
        this.direccion = direccion;
        this.nombre = (nombre == null || nombre.isEmpty()) ? "Sin nombre" : nombre;
    }

    public String getDireccion() {
        return direccion;
    }

    public String getNombre() {
        return nombre;
    }

    @Override
    public String toString() {
        return nombre + "  (" + direccion + ")";
    }
}
