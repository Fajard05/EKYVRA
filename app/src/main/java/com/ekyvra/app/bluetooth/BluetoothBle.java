package com.ekyvra.app.bluetooth;

import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.BluetoothStatusCodes;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static android.bluetooth.BluetoothGattCharacteristic.*;

/** Un cliente GATT por intento. Todas las operaciones se serializan en el hilo principal. */
final class BluetoothBle extends BluetoothGattCallback implements Hc05BluetoothService.Transporte {
    private static final UUID CCCD = uuid("2902");
    private static final int NOTIFICAR = PROPERTY_NOTIFY | PROPERTY_INDICATE;
    private static final int ESCRIBIR = PROPERTY_WRITE | PROPERTY_WRITE_NO_RESPONSE;
    // Servicio, notificaciones y escritura: TI/HM-10, Nordic UART y Microchip.
    private static final String[][] PERFILES = {
        {"ffe0", "ffe1", "ffe1"}, {"ffe0", "ffe1", "ffe2"},
        {"6e400001-b5a3-f393-e0a9-e50e24dcca9e", "6e400003-b5a3-f393-e0a9-e50e24dcca9e",
         "6e400002-b5a3-f393-e0a9-e50e24dcca9e"},
        {"49535343-fe7d-4ae5-8fa9-9fafd205e455", "49535343-1e4d-4bd9-ba61-23c647249616",
         "49535343-8841-43f4-a8d4-ecbe34729bb3"}
    };
    private final Context contexto;
    private final Hc05BluetoothService.Intento intento;
    private final ArrayDeque<byte[]> cola = new ArrayDeque<>();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable limite;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic entrada, salida, principal;
    private List<RutaBle> opciones;
    private int tipoEscritura;

    BluetoothBle(Context contexto, Hc05BluetoothService.Intento intento) {
        this.contexto = contexto;
        this.intento = intento;
        limite = () -> intento.error("Sin respuesta de escritura BLE");
    }

    @Override public void abrir(BluetoothDevice d) {
        try {
            gatt = Build.VERSION.SDK_INT >= 23
                    ? d.connectGatt(contexto, false, this, BluetoothDevice.TRANSPORT_LE)
                    : d.connectGatt(contexto, false, this);
            if (gatt == null) intento.error("No se pudo iniciar GATT");
        } catch (SecurityException e) {
            intento.sinPermiso();
        }
    }

    @Override public void onConnectionStateChange(BluetoothGatt g, int estado, int nuevo) {
        intento.publicar(() -> {
            if (estado != BluetoothGatt.GATT_SUCCESS || nuevo == BluetoothProfile.STATE_DISCONNECTED) {
                intento.error("Enlace BLE cerrado (" + estado + ")");
                return;
            }
            try {
                if (nuevo == BluetoothProfile.STATE_CONNECTED && !g.discoverServices())
                    intento.error("No se pudo iniciar la búsqueda de servicios");
            } catch (SecurityException e) {
                intento.sinPermiso();
            }
        });
    }

    private static UUID uuid(String id) {
        return UUID.fromString(id.length() == 4 ? "0000" + id + "-0000-1000-8000-00805f9b34fb" : id);
    }

    private static boolean admite(BluetoothGattCharacteristic c, int propiedades) {
        return c != null && (c.getProperties() & propiedades) != 0;
    }

    private boolean buscarPuerto() {
        for (String[] perfil : PERFILES) {
            BluetoothGattService s = gatt.getService(uuid(perfil[0]));
            if (s == null) continue;
            entrada = s.getCharacteristic(uuid(perfil[1]));
            salida = s.getCharacteristic(uuid(perfil[2]));
            if (admite(entrada, NOTIFICAR) && admite(salida, ESCRIBIR)) return true;
        }
        // Clones sin UUID conocido: exigir un único par inequívoco del mismo servicio.
        entrada = salida = null;
        for (BluetoothGattService s : gatt.getServices()) {
            String id = s.getUuid().toString();
            if (id.startsWith("000018") || id.equals(uuid("fefb").toString())) continue;
            BluetoothGattCharacteristic rx = null, tx = null;
            boolean ambiguo = false;
            for (BluetoothGattCharacteristic c : s.getCharacteristics()) {
                if (admite(c, NOTIFICAR)) {
                    if (rx != null) ambiguo = true;
                    rx = c;
                }
                if (admite(c, ESCRIBIR)) {
                    if (tx != null) ambiguo = true;
                    tx = c;
                }
            }
            if (rx == null || tx == null || ambiguo) continue;
            if (entrada != null) return false;
            entrada = rx;
            salida = tx;
        }
        return entrada != null;
    }

    @Override public void onServicesDiscovered(BluetoothGatt g, int estado) {
        intento.publicar(() -> {
            if (estado != BluetoothGatt.GATT_SUCCESS) intento.error("Error de servicios BLE: " + estado);
            else {
                if (intento.registro != null) {
                    for (BluetoothGattService s : g.getServices()) {
                        for (BluetoothGattCharacteristic c : s.getCharacteristics()) {
                            if (admite(c, NOTIFICAR | ESCRIBIR))
                                intento.registro.detalle("GATT " + s.getUuid() + " / " + c.getUuid()
                                        + " propiedades 0x" + Integer.toHexString(c.getProperties()));
                        }
                    }
                }
                if (!buscarPuerto()) intento.error("Sin puerto UART BLE compatible o perfil ambiguo");
                else suscribir();
            }
        });
    }

    List<String> rutas() {
        List<String> nombres = new ArrayList<>();
        for (RutaBle opcion : opciones) nombres.add(opcion.toString());
        return nombres;
    }

    boolean seleccionar(int indice) {
        if (!cola.isEmpty() || indice < 0 || indice >= opciones.size()) return false;
        RutaBle opcion = opciones.get(indice);
        BluetoothGattCharacteristic destino = opcion.destino.equals(principal.getUuid())
                ? principal : entrada.getService().getCharacteristic(opcion.destino);
        if (destino == null) return false;
        salida = destino;
        tipoEscritura = opcion.tipo;
        if (intento.registro != null)
            intento.registro.puerto(entrada.getService().getUuid().toString(), salida.getUuid().toString(),
                    entrada.getUuid().toString(), opcion.modo());
        return true;
    }

    @SuppressWarnings("deprecation")
    private void suscribir() {
        principal = salida;
        BluetoothGattService servicio = entrada.getService();
        BluetoothGattCharacteristic alternativa = servicio.getCharacteristic(RutaBle.FFE2);
        opciones = RutaBle.disponibles(servicio.getUuid(), entrada.getUuid(), salida.getUuid(),
                salida.getProperties(), alternativa == null ? 0 : alternativa.getProperties());
        if (!seleccionar(0)) {
            intento.error("No hay escritura BLE disponible");
            return;
        }
        try {
            if (!gatt.setCharacteristicNotification(entrada, true)) {
                intento.error("No se pudo activar la recepción BLE");
                return;
            }
            BluetoothGattDescriptor d = entrada.getDescriptor(CCCD);
            if (d == null) {
                // Algunos clones transmiten directamente sin descriptor de suscripción.
                if (intento.registro != null) intento.registro.detalle("Sin CCCD: recepción por verificar");
                intento.listo();
                return;
            }
            byte[] valor = admite(entrada, PROPERTY_NOTIFY)
                    ? BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    : BluetoothGattDescriptor.ENABLE_INDICATION_VALUE;
            boolean ok = Build.VERSION.SDK_INT >= 33
                    ? gatt.writeDescriptor(d, valor) == BluetoothStatusCodes.SUCCESS
                    : d.setValue(valor) && gatt.writeDescriptor(d);
            if (!ok) intento.error("Suscripción BLE rechazada");
        } catch (SecurityException e) {
            intento.sinPermiso();
        }
    }

    private static boolean misma(BluetoothGattCharacteristic a, BluetoothGattCharacteristic b) {
        if (a == null || b == null) return false;
        if (a == b) return true;
        BluetoothGattService sa = a.getService(), sb = b.getService();
        return sa != null && sb != null && sa.getUuid().equals(sb.getUuid())
                && sa.getInstanceId() == sb.getInstanceId()
                && a.getUuid().equals(b.getUuid()) && a.getInstanceId() == b.getInstanceId();
    }

    @Override public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int estado) {
        intento.publicar(() -> {
            if (g != gatt || !misma(d.getCharacteristic(), entrada) || !CCCD.equals(d.getUuid())) return;
            if (estado == BluetoothGatt.GATT_SUCCESS) {
                if (intento.registro != null) intento.registro.detalle("Suscripción BLE confirmada (CCCD)");
                intento.listo();
            }
            else intento.error("Error de suscripción BLE: " + estado);
        });
    }

    @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
        if (Build.VERSION.SDK_INT < 33) {
            byte[] datos = c.getValue();
            if (datos != null) onCharacteristicChanged(g, c, datos.clone());
        }
    }

    @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] datos) {
        intento.publicar(() -> {
            if (g == gatt && misma(c, entrada)) intento.recibir(datos);
            else if (intento.registro != null) intento.registro.detalle("Notificación ignorada: " + c.getUuid());
        });
    }

    @Override public void enviar(byte[] datos) {
        // MTU mínimo 23 menos 3 bytes ATT. La cabeza permanece hasta recibir el acuse.
        boolean iniciar = cola.isEmpty();
        if (!encolar(cola, datos)) {
            intento.error("Cola BLE llena");
            return;
        }
        if (iniciar) escribir();
    }

    static boolean encolar(ArrayDeque<byte[]> cola, byte[] datos) {
        if (datos.length > (64 - cola.size()) * 20) return false;
        for (int i = 0; i < datos.length; i += 20)
            cola.add(java.util.Arrays.copyOfRange(datos, i, Math.min(i + 20, datos.length)));
        return true;
    }

    @SuppressWarnings("deprecation")
    private void escribir() {
        try {
            boolean ok;
            if (Build.VERSION.SDK_INT >= 33) {
                int estado = gatt.writeCharacteristic(salida, cola.element(), tipoEscritura);
                if (estado != BluetoothStatusCodes.SUCCESS) {
                    rechazar("Escritura BLE rechazada: " + estado);
                    return;
                }
                ok = true;
            } else {
                salida.setWriteType(tipoEscritura);
                ok = salida.setValue(cola.element()) && gatt.writeCharacteristic(salida);
            }
            if (ok) ui.postDelayed(limite, 5000);
            else rechazar("Escritura BLE rechazada");
        } catch (SecurityException e) {
            intento.sinPermiso();
        }
    }

    private void rechazar(String motivo) {
        byte[] parte = cola.element();
        if (cola.size() == 1 && parte.length == 2 && (parte[0] == 'Q' || parte[0] == 'S')
                && parte[1] == '\n') {
            cola.remove();
            intento.consultaRechazada(motivo);
        } else {
            intento.error(motivo);
        }
    }

    @Override public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int estado) {
        intento.publicar(() -> {
            if (g != gatt || !misma(c, salida) || cola.isEmpty()) return;
            ui.removeCallbacks(limite);
            if (estado != BluetoothGatt.GATT_SUCCESS) {
                rechazar("Error de escritura BLE: " + estado);
                return;
            }
            byte[] enviado = cola.remove();
            if (intento.registro != null) intento.registro.escrito(enviado.length);
            if (!cola.isEmpty()) escribir();
        });
    }

    @Override public void cerrar() {
        ui.removeCallbacks(limite);
        cola.clear();
        if (gatt == null) return;
        try { gatt.disconnect(); } catch (SecurityException ignored) { }
        try { gatt.close(); } catch (SecurityException ignored) { }
    }
}
