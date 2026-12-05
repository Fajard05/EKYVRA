package com.ekyvra.app.bluetooth;

import com.ekyvra.app.protocol.Comando;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;

/**
 * Implementacion real sobre Bluetooth clasico (perfil SPP, el del HC-05).
 *
 * Hilos: uno para conectar, uno para leer lineas y un executor de un hilo para
 * escribir, de forma que nunca se bloquea el hilo principal de Android.
 */
public final class Hc05BluetoothService implements BluetoothService {

    /** UUID del perfil Serial Port Profile: el unico que habla el HC-05. */
    public static final UUID UUID_SPP = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");

    private final List<Observador> observadores = new CopyOnWriteArrayList<>();
    private final ExecutorService hiloEscritura = Executors.newSingleThreadExecutor();

    private volatile BluetoothSocket socket;
    private volatile Thread hiloLectura;
    private volatile boolean conectado = false;

    @Override
    public boolean conectado() {
        return conectado;
    }

    @Override
    public void conectar(String direccion) {
        if (direccion == null || direccion.isEmpty()) {
            avisarConexion(false, "Selecciona un dispositivo");
            return;
        }
        Thread hilo = new Thread(() -> intentarConectar(direccion), "hilo-conexion-bt");
        hilo.start();
    }

    private void intentarConectar(String direccion) {
        BluetoothAdapter adaptador = BluetoothAdapter.getDefaultAdapter();
        if (adaptador == null) {
            avisarConexion(false, "Este telefono no tiene Bluetooth");
            return;
        }
        if (!adaptador.isEnabled()) {
            avisarConexion(false, "Activa el Bluetooth del telefono");
            return;
        }

        BluetoothSocket nuevoSocket = null;
        try {
            adaptador.cancelDiscovery();          // la descubrimiento enlentece el enlace
            BluetoothDevice dispositivo = adaptador.getRemoteDevice(direccion);
            nuevoSocket = dispositivo.createRfcommSocketToServiceRecord(UUID_SPP);
            nuevoSocket.connect();                // bloquea aqui, nunca en el hilo UI

            socket = nuevoSocket;
            conectado = true;
            avisarConexion(true, "Conectado a " + dispositivo.getName());
            iniciarLectura(nuevoSocket);
        } catch (SecurityException e) {
            cerrar(nuevoSocket);
            avisarConexion(false, "Permiso Bluetooth denegado");
        } catch (IOException e) {
            cerrar(nuevoSocket);
            avisarConexion(false, "No se pudo conectar: " + mensajeDe(e));
        }
    }

    private void iniciarLectura(BluetoothSocket socketLectura) {
        Thread hilo = new Thread(() -> {
            try (BufferedReader lector = new BufferedReader(
                    new InputStreamReader(socketLectura.getInputStream(), StandardCharsets.UTF_8))) {
                String linea;
                while ((linea = lector.readLine()) != null) {   // el Arduino separa con \n
                    for (Observador observador : observadores) {
                        observador.onLineaRecibida(linea);
                    }
                }
            } catch (IOException e) {
                // enlace caido o socket cerrado a proposito
            }
            if (conectado) {
                conectado = false;
                socket = null;
                avisarConexion(false, "Conexion perdida");
            }
        }, "hilo-lectura-bt");
        hiloLectura = hilo;
        hilo.start();
    }

    @Override
    public void enviar(Comando comando) {
        if (comando == null) {
            return;
        }
        if (!conectado || socket == null) {
            avisarConexion(false, "Sin conexion: conecta el modulo primero");
            return;
        }
        final BluetoothSocket destino = socket;
        hiloEscritura.execute(() -> {
            try {
                OutputStream salida = destino.getOutputStream();
                salida.write((comando.aCadena() + "\n").getBytes(StandardCharsets.UTF_8));
                salida.flush();
            } catch (IOException | NullPointerException e) {
                conectado = false;
                avisarConexion(false, "Error al enviar: " + mensajeDe(e));
            }
        });
    }

    @Override
    public List<Dispositivo> dispositivosEmparejados() {
        List<Dispositivo> resultado = new ArrayList<>();
        BluetoothAdapter adaptador = BluetoothAdapter.getDefaultAdapter();
        if (adaptador == null) {
            return resultado;
        }
        try {
            for (BluetoothDevice dispositivo : adaptador.getBondedDevices()) {
                resultado.add(new Dispositivo(dispositivo.getAddress(), dispositivo.getName()));
            }
        } catch (SecurityException e) {
            // sin permiso BLUETOOTH_CONNECT (Android 12+): la Activity lo pide
        }
        return resultado;
    }

    @Override
    public void desconectar() {
        Thread lectura = hiloLectura;
        if (lectura != null) {
            lectura.interrupt();
        }
        cerrar(socket);
        socket = null;
        boolean estabaConectado = conectado;
        conectado = false;
        if (estabaConectado) {
            avisarConexion(false, "Desconectado");
        }
    }

    private void cerrar(BluetoothSocket porCerrar) {
        if (porCerrar != null) {
            try {
                porCerrar.close();
            } catch (IOException e) {
                // ya estaba cerrado
            }
        }
    }

    @Override
    public void agregarObservador(Observador observador) {
        if (observador != null && !observadores.contains(observador)) {
            observadores.add(observador);
        }
    }

    @Override
    public void eliminarObservador(Observador observador) {
        observadores.remove(observador);
    }

    private void avisarConexion(boolean conectadoAhora, String detalle) {
        for (Observador observador : observadores) {
            observador.onConexionCambiada(conectadoAhora, detalle);
        }
    }

    private static String mensajeDe(Throwable e) {
        String mensaje = e.getMessage();
        return (mensaje == null || mensaje.isEmpty()) ? e.getClass().getSimpleName() : mensaje;
    }
}
