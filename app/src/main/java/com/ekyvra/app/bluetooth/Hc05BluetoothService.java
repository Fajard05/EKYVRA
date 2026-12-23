package com.ekyvra.app.bluetooth;

import com.ekyvra.app.protocol.Comando;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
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
import android.os.Handler;
import android.os.Looper;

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
    // Serializa los cambios de modelo con las pulsaciones de la interfaz.
    private final Handler principal = new Handler(Looper.getMainLooper());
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
        BluetoothSocket nuevoSocket = null;
        try {
            if (!adaptador.isEnabled()) {
                avisarConexion(false, "Activa el Bluetooth del telefono");
                return;
            }
            adaptador.cancelDiscovery();          // la descubrimiento enlentece el enlace
            BluetoothDevice dispositivo = adaptador.getRemoteDevice(direccion);
            nuevoSocket = abrirSocket(dispositivo); // bloquea aqui, nunca en el hilo UI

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

    /**
     * Intenta abrir el socket SPP en orden: seguro por UUID, inseguro por UUID y
     * canal RFCOMM 1 directo (respaldo habitual para modulos HC-05).
     */
    private BluetoothSocket abrirSocket(BluetoothDevice dispositivo) throws IOException {
        IOException ultimoError;
        BluetoothSocket candidato = null;
        try {
            candidato = dispositivo.createRfcommSocketToServiceRecord(UUID_SPP);
            candidato.connect();
            return candidato;
        } catch (IOException e) {
            cerrar(candidato);
            ultimoError = e;
        }

        candidato = null;
        try {
            candidato = dispositivo.createInsecureRfcommSocketToServiceRecord(UUID_SPP);
            candidato.connect();
            return candidato;
        } catch (IOException e) {
            cerrar(candidato);
            ultimoError = e;
        }

        candidato = null;
        try {
            Method crear = dispositivo.getClass().getMethod("createRfcommSocket", int.class);
            Object creado = crear.invoke(dispositivo, 1);
            if (!(creado instanceof BluetoothSocket)) {
                throw ultimoError;
            }
            candidato = (BluetoothSocket) creado;
            candidato.connect();
            return candidato;
        } catch (IOException e) {
            cerrar(candidato);
            throw e;
        } catch (InvocationTargetException e) {
            cerrar(candidato);
            Throwable causa = e.getCause();
            if (causa instanceof SecurityException) {
                throw (SecurityException) causa;
            }
            if (causa instanceof IOException) {
                throw (IOException) causa;
            }
            throw ultimoError;
        } catch (ReflectiveOperationException e) {
            cerrar(candidato);
            throw ultimoError;
        }
    }

    private void iniciarLectura(BluetoothSocket socketLectura) {
        Thread hilo = new Thread(() -> {
            try (BufferedReader lector = new BufferedReader(
                    new InputStreamReader(socketLectura.getInputStream(), StandardCharsets.UTF_8))) {
                String linea;
                while ((linea = lector.readLine()) != null) {   // el Arduino separa con \n
                    String recibida = linea;
                    principal.post(() -> {
                        if (socket != socketLectura) return;
                        for (Observador observador : observadores) observador.onLineaRecibida(recibida);
                    });
                }
            } catch (IOException e) {
                // enlace caido o socket cerrado a proposito
            }
            principal.post(() -> perderConexion(socketLectura, "Conexion perdida"));
        }, "hilo-lectura-bt");
        hiloLectura = hilo;
        hilo.start();
    }

    @Override
    public void enviar(Comando comando) {
        if (comando == null) {
            return;
        }
        final BluetoothSocket destino = socket;
        if (!conectado || destino == null) {
            avisarConexion(false, "Sin conexion: conecta el modulo primero");
            return;
        }
        hiloEscritura.execute(() -> {
            try {
                OutputStream salida = destino.getOutputStream();
                salida.write((comando.aCadena() + "\n").getBytes(StandardCharsets.UTF_8));
                salida.flush();
            } catch (IOException e) {
                principal.post(() -> perderConexion(destino, "Error al enviar: " + mensajeDe(e)));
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

    private void perderConexion(BluetoothSocket origen, String mensaje) {
        if (socket != origen) return;
        conectado = false;
        socket = null;
        cerrar(origen);
        avisarConexion(false, mensaje);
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
        principal.post(() -> {
            if (conectadoAhora != conectado) return;
            for (Observador observador : observadores) {
                observador.onConexionCambiada(conectadoAhora, detalle);
            }
        });
    }

    private static String mensajeDe(Throwable e) {
        String mensaje = e.getMessage();
        return (mensaje == null || mensaje.isEmpty()) ? e.getClass().getSimpleName() : mensaje;
    }
}
