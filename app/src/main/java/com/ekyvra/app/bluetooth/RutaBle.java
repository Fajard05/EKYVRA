package com.ekyvra.app.bluetooth;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static android.bluetooth.BluetoothGattCharacteristic.*;

/** Mantiene fija la recepción y enumera solo escrituras admitidas por el mismo servicio. */
final class RutaBle {
    private static final UUID FFE0 = UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb");
    private static final UUID FFE1 = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb");
    static final UUID FFE2 = UUID.fromString("0000ffe2-0000-1000-8000-00805f9b34fb");

    final UUID destino;
    final int tipo;

    private RutaBle(UUID destino, int tipo) {
        this.destino = destino;
        this.tipo = tipo;
    }

    static List<RutaBle> disponibles(UUID servicio, UUID rx, UUID tx, int propiedades, int propiedadesFfe2) {
        List<RutaBle> rutas = new ArrayList<>();
        agregar(rutas, tx, propiedades);
        if (FFE0.equals(servicio) && FFE1.equals(rx) && FFE1.equals(tx))
            agregar(rutas, FFE2, propiedadesFfe2);
        return rutas;
    }

    private static void agregar(List<RutaBle> rutas, UUID id, int propiedades) {
        if ((propiedades & PROPERTY_WRITE) != 0) rutas.add(new RutaBle(id, WRITE_TYPE_DEFAULT));
        if ((propiedades & PROPERTY_WRITE_NO_RESPONSE) != 0) rutas.add(new RutaBle(id, WRITE_TYPE_NO_RESPONSE));
    }

    String modo() { return tipo == WRITE_TYPE_DEFAULT ? "con respuesta" : "sin respuesta"; }

    @Override public String toString() {
        String nombre = FFE1.equals(destino) ? "FFE1" : FFE2.equals(destino) ? "FFE2" : destino.toString();
        return nombre + " · " + modo();
    }
}
