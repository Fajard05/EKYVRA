package com.ekyvra.app.bluetooth;

import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class BluetoothClasico implements Hc05BluetoothService.Transporte {
    private static final UUID SPP = UUID.fromString("00001101-0000-1000-8000-00805f9b34fb");
    private final Hc05BluetoothService.Intento intento;
    private final boolean seguro;
    private final ExecutorService escritor = Executors.newSingleThreadExecutor();
    private BluetoothSocket socket;

    BluetoothClasico(Hc05BluetoothService.Intento intento, boolean seguro) {
        this.intento = intento;
        this.seguro = seguro;
    }

    @Override public void abrir(BluetoothDevice d) throws IOException {
        try {
            socket = seguro ? d.createRfcommSocketToServiceRecord(SPP)
                            : d.createInsecureRfcommSocketToServiceRecord(SPP);
            new Thread(this::leer, "lector-spp").start();
        } catch (SecurityException e) {
            intento.sinPermiso();
        }
    }

    private void leer() {
        try {
            socket.connect();
            InputStream entrada = socket.getInputStream();
            intento.publicar(intento::listo);
            byte[] buffer = new byte[256];
            int n;
            while ((n = entrada.read(buffer)) != -1) {
                byte[] datos = Arrays.copyOf(buffer, n);
                intento.publicar(() -> intento.recibir(datos));
            }
            intento.publicar(() -> intento.error("Fin del flujo"));
        } catch (IOException e) {
            intento.publicar(() -> intento.error(e.getMessage()));
        } catch (SecurityException e) {
            intento.publicar(intento::sinPermiso);
        }
    }

    @Override public void enviar(byte[] datos) {
        escritor.execute(() -> {
            try {
                OutputStream salida = socket.getOutputStream();
                salida.write(datos);
                salida.flush();
                if (intento.registro != null)
                    intento.publicar(() -> intento.registro.escrito(datos.length));
            } catch (IOException e) {
                intento.publicar(() -> intento.error(e.getMessage()));
            } catch (SecurityException e) {
                intento.publicar(intento::sinPermiso);
            }
        });
    }

    @Override public void cerrar() {
        escritor.shutdownNow();
        try {
            if (socket != null) socket.close(); // Cancela también connect() en curso.
        } catch (IOException | SecurityException ignored) { }
    }
}
