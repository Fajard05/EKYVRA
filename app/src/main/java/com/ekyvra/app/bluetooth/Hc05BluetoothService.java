package com.ekyvra.app.bluetooth;

import com.ekyvra.app.protocol.Comando;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.BluetoothSocket;
import android.bluetooth.BluetoothStatusCodes;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

/**
 * Implementacion real sobre Bluetooth clasico (perfil SPP, HC-05) y Bluetooth LE
 * (perfiles GATT UART habituales: TI CC245X/HM-10, Nordic NUS, Microchip RN/BM y
 * deteccion generica notify+write).
 *
 * Hilos: uno para conectar (clasico), uno para leer lineas y un executor de un hilo
 * para escribir, de forma que nunca se bloquea el hilo principal de Android.
 */
public final class Hc05BluetoothService implements BluetoothService {

    /** UUID del perfil Serial Port Profile: el unico que habla el HC-05 clasico. */
    public static final UUID UUID_SPP = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");

    // Descriptores y servicios estandar BLE.
    private static final UUID UUID_CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private static final UUID UUID_GAP = UUID.fromString("00001800-0000-1000-8000-00805f9b34fb");
    private static final UUID UUID_GATT = UUID.fromString("00001801-0000-1000-8000-00805f9b34fb");
    private static final UUID UUID_INFO_DISP = UUID.fromString("0000180a-0000-1000-8000-00805f9b34fb");
    private static final UUID UUID_BATERIA = UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb");

    // TI CC245X / CC254X (HM-10, AT-09, BT05, JDY, clones HC-05 BLE).
    private static final UUID UUID_CC245X_SERVICIO = UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb");
    private static final UUID UUID_CC245X_CHAR = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb");
    private static final UUID UUID_CC245X_WRITE_ALT = UUID.fromString("0000ffe2-0000-1000-8000-00805f9b34fb");

    // Nordic UART Service (nRF).
    private static final UUID UUID_NRF_SERVICIO = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e");
    private static final UUID UUID_NRF_RX_WRITE = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e");
    private static final UUID UUID_NRF_TX_NOTIFY = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e");

    // Microchip RN4870/71, BM70/71 (Transparent UART).
    private static final UUID UUID_MICROCHIP_SERVICIO = UUID.fromString("49535343-fe7d-4ae5-8fa9-9fafd205e455");
    private static final UUID UUID_MICROCHIP_TX_NOTIFY = UUID.fromString("49535343-1e4d-4bd9-ba61-23c647249616");
    private static final UUID UUID_MICROCHIP_RX_WRITE = UUID.fromString("49535343-8841-43f4-a8d4-ecbe34729bb3");

    // Telit TIO (requiere control de flujo por creditos).
    private static final UUID UUID_TELIT_TIO_SERVICIO = UUID.fromString("0000fefb-0000-1000-8000-00805f9b34fb");

    /** Tamano de payload seguro para MTU ATT por defecto (23 - 3 = 20 bytes). */
    private static final int BLE_CHUNK_BYTES = 20;

    private final Context contexto;
    private final List<Observador> observadores = new CopyOnWriteArrayList<>();
    // Serializa los cambios de modelo con las pulsaciones de la interfaz.
    private final Handler principal = new Handler(Looper.getMainLooper());
    private final ExecutorService hiloEscritura = Executors.newSingleThreadExecutor();

    private final Object cerrojoBleRx = new Object();
    private final ByteArrayOutputStream bufferBleRx = new ByteArrayOutputStream();
    private final Object cerrojoBleTx = new Object();
    private final Deque<byte[]> colaBleTx = new ArrayDeque<>();

    private volatile BluetoothSocket socket;
    private volatile Thread hiloLectura;
    private volatile BluetoothGatt gatt;
    private volatile BluetoothGattCharacteristic bleNotif;
    private volatile BluetoothGattCharacteristic bleWrite;
    private volatile boolean escribiendoBle = false;
    private volatile boolean conectado = false;
    private volatile int intentoConexion = 0;

    public Hc05BluetoothService() {
        this(null);
    }

    public Hc05BluetoothService(Context contexto) {
        this.contexto = contexto == null ? null : contexto.getApplicationContext();
    }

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
        final int intento = ++intentoConexion;
        cerrarRecursosSilencioso();
        Thread hilo = new Thread(() -> intentarConectar(direccion, intento), "hilo-conexion-bt");
        hilo.start();
    }

    private void intentarConectar(String direccion, int intento) {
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
            if (intento != intentoConexion) {
                return;
            }
            int tipo = dispositivo.getType();
            if (tipo == BluetoothDevice.DEVICE_TYPE_LE) {
                conectarBle(dispositivo, intento);
                return;
            }
            try {
                nuevoSocket = abrirSocket(dispositivo); // bloquea aqui, nunca en el hilo UI
            } catch (IOException e) {
                cerrar(nuevoSocket);
                nuevoSocket = null;
                // Algunos clones BLE se reportan como DUAL o UNKNOWN.
                if (tipo == BluetoothDevice.DEVICE_TYPE_DUAL
                        || tipo == BluetoothDevice.DEVICE_TYPE_UNKNOWN) {
                    conectarBle(dispositivo, intento);
                    return;
                }
                throw e;
            }

            if (intento != intentoConexion) {
                cerrar(nuevoSocket);
                return;
            }
            socket = nuevoSocket;
            conectado = true;
            avisarConexion(true, "Conectado a " + nombreSeguro(dispositivo));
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

    // ---------------------------------------------------------------
    //  Transporte Bluetooth LE (GATT UART)
    // ---------------------------------------------------------------

    private void conectarBle(BluetoothDevice dispositivo, int intento) {
        principal.post(() -> {
            if (intento != intentoConexion) {
                return;
            }
            try {
                BluetoothGatt nuevoGatt;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    nuevoGatt = dispositivo.connectGatt(
                            contexto, false, callbackGatt, BluetoothDevice.TRANSPORT_LE);
                } else {
                    nuevoGatt = dispositivo.connectGatt(contexto, false, callbackGatt);
                }
                if (nuevoGatt == null) {
                    avisarConexion(false, "No se pudo iniciar la conexion BLE");
                    return;
                }
                gatt = nuevoGatt;
            } catch (SecurityException e) {
                avisarConexion(false, "Permiso Bluetooth denegado");
            }
        });
    }

    private final BluetoothGattCallback callbackGatt = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            if (gatt != g) {
                cerrarGatt(g);
                return;
            }
            if (status != BluetoothGatt.GATT_SUCCESS) {
                boolean estabaConectado = conectado;
                perderConexionBle(g, estabaConectado
                        ? "Conexion BLE perdida"
                        : "No se pudo conectar BLE (estado " + status + ")");
                return;
            }
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                limpiarColasBle();
                try {
                    if (!g.discoverServices()) {
                        perderConexionBle(g, "No se pudo consultar servicios BLE");
                    }
                } catch (SecurityException e) {
                    perderConexionBle(g, "Permiso Bluetooth denegado");
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                perderConexionBle(g, conectado ? "Conexion BLE perdida" : "No se pudo conectar BLE");
            }
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            if (gatt != g) return;
            if (status != BluetoothGatt.GATT_SUCCESS) {
                perderConexionBle(g, "No se pudieron descubrir servicios BLE (estado " + status + ")");
                return;
            }
            BluetoothGattCharacteristic[] par = buscarPerfilBle(g);
            if (par == null) {
                String detalle = g.getService(UUID_TELIT_TIO_SERVICIO) != null
                        ? "Perfil BLE Telit TIO no soportado (usa control de creditos)"
                        : "El dispositivo BLE no tiene servicio serie UART";
                perderConexionBle(g, detalle);
                return;
            }
            bleNotif = par[0];
            bleWrite = par[1];
            activarNotificacionesBle(g, par[0]);
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor descriptor, int status) {
            if (gatt != g) return;
            if (status != BluetoothGatt.GATT_SUCCESS) {
                perderConexionBle(g, "No se pudieron activar notificaciones BLE (estado " + status + ")");
                return;
            }
            conectado = true;
            avisarConexion(true, "Conectado a " + nombreSeguro(g.getDevice()) + " (BLE)");
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int status) {
            if (gatt != g) return;
            if (status != BluetoothGatt.GATT_SUCCESS) {
                perderConexionBle(g, "Error al enviar por BLE (estado " + status + ")");
                return;
            }
            continuarEscrituraBle(g);
        }

        @SuppressWarnings("deprecation")
        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return;
            byte[] valor = c.getValue();
            if (valor != null) {
                procesarBytesBle(g, c, valor);
            }
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] value) {
            procesarBytesBle(g, c, value);
        }
    };

    /** Devuelve {notif, write} o null si el dispositivo no expone un servicio UART compatible. */
    private BluetoothGattCharacteristic[] buscarPerfilBle(BluetoothGatt g) {
        // 1. TI CC245X / CC254X (HM-10, AT-09, BT05, JDY, clones HC-05 BLE).
        BluetoothGattService cc = g.getService(UUID_CC245X_SERVICIO);
        if (cc != null) {
            BluetoothGattCharacteristic ch = cc.getCharacteristic(UUID_CC245X_CHAR);
            if (ch != null && puedeNotificar(ch)) {
                if (puedeEscribir(ch)) return new BluetoothGattCharacteristic[]{ch, ch};
                BluetoothGattCharacteristic alt = cc.getCharacteristic(UUID_CC245X_WRITE_ALT);
                if (alt != null && puedeEscribir(alt)) return new BluetoothGattCharacteristic[]{ch, alt};
                BluetoothGattCharacteristic otra = buscarEscribible(cc);
                if (otra != null) return new BluetoothGattCharacteristic[]{ch, otra};
            }
            BluetoothGattCharacteristic[] par = extraerParDeServicio(cc);
            if (par != null) return par;
        }

        // 2. Nordic UART Service (nRF).
        BluetoothGattService nrf = g.getService(UUID_NRF_SERVICIO);
        if (nrf != null) {
            BluetoothGattCharacteristic tx = nrf.getCharacteristic(UUID_NRF_TX_NOTIFY);
            BluetoothGattCharacteristic rx = nrf.getCharacteristic(UUID_NRF_RX_WRITE);
            if (tx != null && rx != null && puedeNotificar(tx) && puedeEscribir(rx)) {
                return new BluetoothGattCharacteristic[]{tx, rx};
            }
        }

        // 3. Microchip RN4870/71, BM70/71.
        BluetoothGattService mc = g.getService(UUID_MICROCHIP_SERVICIO);
        if (mc != null) {
            BluetoothGattCharacteristic tx = mc.getCharacteristic(UUID_MICROCHIP_TX_NOTIFY);
            BluetoothGattCharacteristic rx = mc.getCharacteristic(UUID_MICROCHIP_RX_WRITE);
            if (tx != null && rx != null && puedeNotificar(tx) && puedeEscribir(rx)) {
                return new BluetoothGattCharacteristic[]{tx, rx};
            }
        }

        // 4. Respaldo generico: cualquier otro servicio con Notify/Indicate + Write.
        for (BluetoothGattService servicio : g.getServices()) {
            UUID id = servicio.getUuid();
            if (UUID_GAP.equals(id) || UUID_GATT.equals(id) || UUID_INFO_DISP.equals(id)
                    || UUID_BATERIA.equals(id) || UUID_TELIT_TIO_SERVICIO.equals(id)) {
                continue;
            }
            BluetoothGattCharacteristic[] par = extraerParDeServicio(servicio);
            if (par != null) return par;
        }
        return null;
    }

    private static BluetoothGattCharacteristic[] extraerParDeServicio(BluetoothGattService servicio) {
        BluetoothGattCharacteristic notif = null;
        BluetoothGattCharacteristic write = null;
        for (BluetoothGattCharacteristic c : servicio.getCharacteristics()) {
            if (notif == null && puedeNotificar(c)) notif = c;
            if (write == null && puedeEscribir(c)) write = c;
        }
        return (notif != null && write != null) ? new BluetoothGattCharacteristic[]{notif, write} : null;
    }

    private static BluetoothGattCharacteristic buscarEscribible(BluetoothGattService servicio) {
        for (BluetoothGattCharacteristic c : servicio.getCharacteristics()) {
            if (puedeEscribir(c)) return c;
        }
        return null;
    }

    private static boolean puedeNotificar(BluetoothGattCharacteristic c) {
        int p = c.getProperties();
        return (p & BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0
                || (p & BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0;
    }

    private static boolean puedeEscribir(BluetoothGattCharacteristic c) {
        int p = c.getProperties();
        return (p & BluetoothGattCharacteristic.PROPERTY_WRITE) != 0
                || (p & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0;
    }

    private void activarNotificacionesBle(BluetoothGatt g, BluetoothGattCharacteristic notif) {
        try {
            if (!g.setCharacteristicNotification(notif, true)) {
                perderConexionBle(g, "No se pudo suscribir a notificaciones BLE");
                return;
            }
            BluetoothGattDescriptor cccd = notif.getDescriptor(UUID_CCCD);
            if (cccd == null) {
                conectado = true;
                avisarConexion(true, "Conectado a " + nombreSeguro(g.getDevice()) + " (BLE)");
                return;
            }
            byte[] valor = (notif.getProperties() & BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0
                    ? BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    : BluetoothGattDescriptor.ENABLE_INDICATION_VALUE;
            if (!escribirDescriptor(g, cccd, valor)) {
                perderConexionBle(g, "No se pudo escribir el descriptor CCCD");
            }
        } catch (SecurityException e) {
            perderConexionBle(g, "Permiso Bluetooth denegado");
        }
    }

    private void procesarBytesBle(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] datos) {
        if (gatt != g || datos == null || datos.length == 0) return;
        BluetoothGattCharacteristic esperada = bleNotif;
        if (esperada == null || !esperada.getUuid().equals(c.getUuid())) return;

        List<String> lineas = null;
        synchronized (cerrojoBleRx) {
            for (byte b : datos) {
                if (b == '\r') continue;
                if (b == '\n') {
                    String linea = new String(bufferBleRx.toByteArray(), StandardCharsets.UTF_8);
                    bufferBleRx.reset();
                    if (lineas == null) lineas = new ArrayList<>();
                    lineas.add(linea);
                } else {
                    bufferBleRx.write(b);
                }
            }
        }
        if (lineas != null) {
            final List<String> recibidas = lineas;
            principal.post(() -> {
                if (gatt != g) return;
                for (String linea : recibidas) {
                    for (Observador observador : observadores) observador.onLineaRecibida(linea);
                }
            });
        }
    }

    private void enviarBle(BluetoothGatt g, Comando comando) {
        BluetoothGattCharacteristic destino = bleWrite;
        if (destino == null) {
            perderConexionBle(g, "Sin caracteristica BLE de escritura");
            return;
        }
        byte[] bytes = (comando.aCadena() + "\n").getBytes(StandardCharsets.UTF_8);
        boolean iniciarAhora;
        synchronized (cerrojoBleTx) {
            for (int i = 0; i < bytes.length; i += BLE_CHUNK_BYTES) {
                int fin = Math.min(i + BLE_CHUNK_BYTES, bytes.length);
                colaBleTx.add(Arrays.copyOfRange(bytes, i, fin));
            }
            if (escribiendoBle) {
                iniciarAhora = false;
            } else {
                escribiendoBle = true;
                iniciarAhora = true;
            }
        }
        if (iniciarAhora) {
            escribirSiguienteChunkBle(g);
        }
    }

    private void continuarEscrituraBle(BluetoothGatt g) {
        escribirSiguienteChunkBle(g);
    }

    private void escribirSiguienteChunkBle(BluetoothGatt g) {
        byte[] chunk;
        synchronized (cerrojoBleTx) {
            chunk = colaBleTx.poll();
            if (chunk == null) {
                escribiendoBle = false;
                return;
            }
        }
        BluetoothGattCharacteristic destino = bleWrite;
        if (gatt != g || destino == null) {
            limpiarColasBle();
            return;
        }
        int tipo = (destino.getProperties() & BluetoothGattCharacteristic.PROPERTY_WRITE) != 0
                ? BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                : BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE;
        try {
            if (!escribirCaracteristica(g, destino, chunk, tipo)) {
                perderConexionBle(g, "Error al enviar por BLE");
            }
        } catch (SecurityException e) {
            perderConexionBle(g, "Permiso Bluetooth denegado");
        }
    }

    @SuppressWarnings("deprecation")
    private static boolean escribirDescriptor(BluetoothGatt g, BluetoothGattDescriptor descriptor, byte[] valor) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return g.writeDescriptor(descriptor, valor) == BluetoothStatusCodes.SUCCESS;
        }
        descriptor.setValue(valor);
        return g.writeDescriptor(descriptor);
    }

    @SuppressWarnings("deprecation")
    private static boolean escribirCaracteristica(BluetoothGatt g, BluetoothGattCharacteristic c,
                                                  byte[] datos, int tipo) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return g.writeCharacteristic(c, datos, tipo) == BluetoothStatusCodes.SUCCESS;
        }
        c.setWriteType(tipo);
        c.setValue(datos);
        return g.writeCharacteristic(c);
    }

    @Override
    public void enviar(Comando comando) {
        if (comando == null) {
            return;
        }
        final BluetoothGatt destinoGatt = gatt;
        if (conectado && destinoGatt != null) {
            enviarBle(destinoGatt, comando);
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
        ++intentoConexion;
        boolean estabaConectado = conectado;
        conectado = false;
        cerrarRecursosSilencioso();
        if (estabaConectado) {
            avisarConexion(false, "Desconectado");
        }
    }

    private void cerrarRecursosSilencioso() {
        Thread lectura = hiloLectura;
        if (lectura != null) {
            lectura.interrupt();
        }
        hiloLectura = null;
        cerrar(socket);
        socket = null;

        BluetoothGatt gattAnterior = gatt;
        gatt = null;
        bleNotif = null;
        bleWrite = null;
        limpiarColasBle();
        cerrarGatt(gattAnterior);
    }

    private void limpiarColasBle() {
        synchronized (cerrojoBleRx) {
            bufferBleRx.reset();
        }
        synchronized (cerrojoBleTx) {
            colaBleTx.clear();
            escribiendoBle = false;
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

    private void cerrarGatt(BluetoothGatt porCerrar) {
        if (porCerrar != null) {
            try {
                porCerrar.disconnect();
            } catch (SecurityException e) {
                // permiso retirado
            }
            try {
                porCerrar.close();
            } catch (SecurityException e) {
                // permiso retirado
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

    private void perderConexionBle(BluetoothGatt origen, String mensaje) {
        if (gatt != origen) {
            cerrarGatt(origen);
            return;
        }
        conectado = false;
        gatt = null;
        bleNotif = null;
        bleWrite = null;
        limpiarColasBle();
        cerrarGatt(origen);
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

    private static String nombreSeguro(BluetoothDevice dispositivo) {
        try {
            String nombre = dispositivo.getName();
            return (nombre == null || nombre.isEmpty()) ? dispositivo.getAddress() : nombre;
        } catch (SecurityException e) {
            return dispositivo.getAddress();
        }
    }

    private static String mensajeDe(Throwable e) {
        String mensaje = e.getMessage();
        return (mensaje == null || mensaje.isEmpty()) ? e.getClass().getSimpleName() : mensaje;
    }
}
