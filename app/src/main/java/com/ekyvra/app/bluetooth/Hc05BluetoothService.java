package com.ekyvra.app.bluetooth;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.ekyvra.app.protocol.Comando;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Los controladores y el estado de la sesión trabajan en el hilo principal. */
public final class Hc05BluetoothService implements BluetoothService {
    /** Observación opcional, antes de que los controladores respondan a cada línea. */
    public interface Traza {
        void inicio(String modo);
        void enlace(String mensaje, boolean conectado);
        void puerto(String servicio, String tx, String rx, String tipo);
        void detalle(String mensaje);
        void comando(String texto);
        void escrito(int bytes);
        void rechazada(String detalle);
        void recibido(byte[] datos);
        void linea(String texto);
    }
    private Traza traza;
    public void observar(Traza destino) { traza = destino; }
    interface Transporte {
        void abrir(BluetoothDevice dispositivo) throws IOException;
        void enviar(byte[] datos);
        void cerrar();
    }

    private final Context contexto;
    private final BluetoothAdapter adaptador;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArrayList<Observador> observadores = new CopyOnWriteArrayList<>();
    private final ArrayDeque<Modo> pendientes = new ArrayDeque<>();
    private BluetoothDevice dispositivo;
    private Intento actual;
    private boolean conectado;

    public Hc05BluetoothService(Context contexto) {
        this.contexto = contexto.getApplicationContext();
        BluetoothManager gestor = (BluetoothManager) contexto.getSystemService(Context.BLUETOOTH_SERVICE);
        adaptador = gestor == null ? null : gestor.getAdapter();
    }

    enum Modo { BLE, SPP, SPP_INSEGURO }

    static List<Modo> rutas(int tipo) {
        List<Modo> rutas = new ArrayList<>();
        if (tipo != BluetoothDevice.DEVICE_TYPE_CLASSIC) rutas.add(Modo.BLE);
        if (tipo != BluetoothDevice.DEVICE_TYPE_LE) {
            rutas.add(Modo.SPP);
            rutas.add(Modo.SPP_INSEGURO);
        }
        return rutas;
    }

    @Override public void conectar(String direccion) {
        desconectar();
        try {
            if (adaptador == null || !adaptador.isEnabled()) {
                avisar("Bluetooth desactivado o no disponible");
                return;
            }
            adaptador.cancelDiscovery();
            dispositivo = adaptador.getRemoteDevice(direccion);
            pendientes.addAll(rutas(dispositivo.getType()));
            siguiente();
        } catch (SecurityException e) {
            avisar("Faltan permisos Bluetooth");
        } catch (IllegalArgumentException e) {
            avisar("Dirección Bluetooth inválida");
        }
    }

    private void siguiente() {
        actual = new Intento(pendientes.remove());
        if (traza != null) traza.inicio(actual.modo.name());
        ui.postDelayed(actual.limite, 12000);
        try {
            actual.enlace.abrir(dispositivo);
        } catch (IOException | IllegalArgumentException e) {
            actual.error(e.getMessage());
        } catch (SecurityException e) {
            actual.sinPermiso();
        }
    }

    /** Cada transporte conserva su propio intento. Ignoramos eventos de enlaces antiguos. */
    final class Intento {
        final Traza registro = traza;
        final Transporte enlace;
        final Modo modo;
        final Runnable limite = () -> error("Tiempo de conexión agotado");
        private final LineasSerie entrada = new LineasSerie();

        Intento(Modo modo) {
            this.modo = modo;
            enlace = modo == Modo.BLE ? new BluetoothBle(contexto, this)
                    : new BluetoothClasico(this, modo == Modo.SPP);
        }

        void publicar(Runnable accion) {
            ui.post(() -> {
                if (actual == this) accion.run();
            });
        }

        void listo() {
            if (actual != this || conectado) return;
            ui.removeCallbacks(limite);
            pendientes.clear();
            conectado = true;
            String nombre = dispositivo.getAddress();
            try {
                String alias = dispositivo.getName();
                if (alias != null) nombre = alias;
            } catch (SecurityException ignored) { /* El nombre es opcional. */ }
            avisar("Conectado a " + nombre + " (" + modo + ")");
        }

        void recibir(byte[] datos) {
            if (registro != null) registro.recibido(datos);
            if (!conectado || actual != this) return;
            for (String linea : entrada.recibir(datos)) {
                if (registro != null) registro.linea(linea);
                for (Observador o : observadores) o.onLineaRecibida(linea);
            }
        }

        void consultaRechazada(String motivo) {
            if (actual != this) return;
            if (registro != null) registro.rechazada(motivo);
            for (Observador o : observadores) o.onConsultaRechazada(motivo);
        }

        void sinPermiso() {
            if (actual != this) return;
            pendientes.clear();
            error("Faltan permisos Bluetooth");
        }

        void error(String motivo) {
            if (actual != this) return;
            boolean abierto = conectado;
            if (registro != null) registro.detalle(modo + ": " + motivo);
            cerrarActual();
            if (!pendientes.isEmpty()) siguiente();
            else avisar((abierto ? "Desconectado" : "No se pudo conectar") + " (" + modo + "): " + motivo);
        }
    }

    private void cerrarActual() {
        Intento anterior = actual;
        actual = null;
        conectado = false;
        if (anterior != null) {
            ui.removeCallbacks(anterior.limite);
            anterior.enlace.cerrar();
        }
    }

    @Override public void desconectar() {
        pendientes.clear();
        if (actual == null) return;
        cerrarActual();
        avisar("Desconectado");
    }

    @Override public void enviar(Comando comando) {
        if (comando == null) return;
        if (conectado) {
            String texto = comando.aCadena();
            if (traza != null) traza.comando(texto);
            actual.enlace.enviar((texto + "\n").getBytes(StandardCharsets.UTF_8));
        }
        else if (actual == null) avisar("Sin conexión");
    }

    @Override public List<String> rutasBle() {
        return conectado && actual.enlace instanceof BluetoothBle ble
                ? ble.rutas() : BluetoothService.super.rutasBle();
    }

    @Override public boolean seleccionarRutaBle(int indice) {
        if (!conectado || !(actual.enlace instanceof BluetoothBle ble) || !ble.seleccionar(indice))
            return false;
        actual.entrada.reiniciar();
        return true;
    }

    @Override public List<Dispositivo> dispositivosEmparejados() {
        List<Dispositivo> lista = new ArrayList<>();
        if (adaptador == null) return lista;
        try {
            for (BluetoothDevice d : adaptador.getBondedDevices())
                lista.add(new Dispositivo(d.getAddress(), d.getName()));
        } catch (SecurityException ignored) { /* La Activity solicita permisos. */ }
        return lista;
    }

    private void avisar(String mensaje) {
        if (traza != null) traza.enlace(mensaje, conectado);
        for (Observador o : observadores) o.onConexionCambiada(conectado, mensaje);
    }

    @Override public boolean conectado() { return conectado; }
    @Override public void agregarObservador(Observador o) { observadores.addIfAbsent(o); }
    @Override public void eliminarObservador(Observador o) { observadores.remove(o); }
}
