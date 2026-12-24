package com.ekyvra.app.bluetooth;

import org.junit.Test;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static android.bluetooth.BluetoothGattCharacteristic.*;
import static android.bluetooth.BluetoothDevice.*;
import static com.ekyvra.app.bluetooth.Hc05BluetoothService.Modo.*;
import static com.ekyvra.app.bluetooth.Hc05BluetoothService.rutas;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.*;

public class TransporteTest {
    private static final UUID FFE0 = UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb");
    private static final UUID FFE1 = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb");

    @Test public void escribeSoloConLasPropiedadesAnunciadas() {
        List<RutaBle> rutas = RutaBle.disponibles(FFE0, FFE1, FFE1, PROPERTY_WRITE, PROPERTY_NOTIFY);
        assertEquals(1, rutas.size());
        assertEquals(WRITE_TYPE_DEFAULT, rutas.get(0).tipo);
        assertEquals(FFE1, rutas.get(0).destino);
        assertTrue(RutaBle.disponibles(FFE0, FFE1, FFE1, PROPERTY_READ, 0).isEmpty());
    }

    @Test public void priorizaFfe1YPermiteFfe2SinDuplicar() {
        int ambos = PROPERTY_WRITE | PROPERTY_WRITE_NO_RESPONSE;
        List<RutaBle> rutas = RutaBle.disponibles(FFE0, FFE1, FFE1, ambos, ambos);
        assertEquals(4, rutas.size());
        for (int i = 0; i < 4; i++) {
            assertEquals(i < 2 ? FFE1 : RutaBle.FFE2, rutas.get(i).destino);
            assertEquals(i % 2 == 0 ? WRITE_TYPE_DEFAULT : WRITE_TYPE_NO_RESPONSE, rutas.get(i).tipo);
        }
        assertEquals(2, RutaBle.disponibles(FFE0, FFE1, RutaBle.FFE2, ambos, ambos).size());
        assertEquals(1, RutaBle.disponibles(UUID.randomUUID(), FFE1, FFE1, PROPERTY_WRITE, ambos).size());
    }

    @Test public void recuperaObjetoTrasBytesSueltosSinMezclarDosIntentos() {
        LineasSerie entrada = new LineasSerie();
        entrada.recibir(new byte[]{0, (byte) 0xe3, 0, ':'});
        entrada.recibir("{\"evento\":".getBytes(UTF_8));
        assertEquals(List.of("{\"evento\":\"ready\"}"), entrada.recibir("\"ready\"}\r\n".getBytes(UTF_8)));
        entrada.recibir("{\"incompleto\":".getBytes(UTF_8));
        entrada.reiniciar();
        assertEquals(List.of("nuevo"), entrada.recibir("nuevo\n".getBytes(UTF_8)));
    }

    @Test public void bleSoloNoIntentaRfcomm() {
        assertEquals(List.of(BLE), rutas(DEVICE_TYPE_LE));
    }

    @Test public void clasicoUsaPrimeroSppSeguro() {
        assertEquals(List.of(SPP, SPP_INSEGURO), rutas(DEVICE_TYPE_CLASSIC));
    }

    @Test public void prioridadBleConRespaldoClasico() {
        assertEquals(List.of(BLE, SPP, SPP_INSEGURO), rutas(DEVICE_TYPE_DUAL));
        assertEquals(rutas(DEVICE_TYPE_DUAL), rutas(DEVICE_TYPE_UNKNOWN));
    }

    @Test public void reuneUtf8YSeparaLineas() {
        LineasSerie entrada = new LineasSerie();
        byte[] datos = "señal\r\n\notra\n".getBytes(UTF_8);
        assertTrue(entrada.recibir(Arrays.copyOf(datos, 3)).isEmpty());
        assertEquals(List.of("señal", "otra"), entrada.recibir(Arrays.copyOfRange(datos, 3, datos.length)));
    }

    @Test public void descartaHastaFinDeLineaTrasDesbordamiento() {
        LineasSerie entrada = new LineasSerie();
        assertTrue(entrada.recibir(new byte[1025]).isEmpty());
        assertEquals(List.of("ok"), entrada.recibir("resto\nok\n".getBytes(UTF_8)));
    }

    @Test public void fragmentaSinPerderOrdenNiTerminador() {
        ArrayDeque<byte[]> cola = new ArrayDeque<>();
        String mensaje = "{\"bpmMin\":60,\"bpmMax\":100,\"menor\":false}";
        assertTrue(BluetoothBle.encolar(cola, (mensaje + "\n").getBytes(UTF_8)));
        assertTrue(BluetoothBle.encolar(cola, "Q\n".getBytes(UTF_8)));
        LineasSerie entrada = new LineasSerie();
        List<String> lineas = new java.util.ArrayList<>();
        for (byte[] parte : cola) {
            assertTrue(parte.length > 0 && parte.length <= 20);
            lineas.addAll(entrada.recibir(parte));
        }
        assertEquals(List.of(mensaje, "Q"), lineas);
    }

    @Test public void rechazaComandoCompletoCuandoNoCabe() {
        ArrayDeque<byte[]> cola = new ArrayDeque<>();
        assertTrue(BluetoothBle.encolar(cola, new byte[63 * 20]));
        assertFalse(BluetoothBle.encolar(cola, new byte[21]));
        assertEquals(63, cola.size());
    }
}
