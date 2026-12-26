package com.ekyvra.app.diagnostico;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.core.content.ContextCompat;
import com.ekyvra.app.R;
import com.ekyvra.app.bluetooth.Hc05BluetoothService;
import com.ekyvra.app.controller.ControladorConfiguracion;
import com.ekyvra.app.controller.ControladorMedicion;
import com.ekyvra.app.model.Configuracion;
import com.ekyvra.app.view.MainActivity;

// Se construye exclusivamente desde Aplicacion con la sesión activa, nunca desde XML.
@android.annotation.SuppressLint("ViewConstructor")
final class Panel extends LinearLayout implements Hc05BluetoothService.Traza, ControladorConfiguracion.Observador {
    private final Registro registro = new Registro();
    private final Hc05BluetoothService servicio;
    private final ControladorConfiguracion configuracion;
    private final ControladorMedicion medicion;
    private final TextView resumen, pruebas, puerto, historial;
    private final Button q, s, sincronizar;
    private String conexion = "Conecta el módulo desde Medición";
    private String perfil = "Sin servicio seleccionado";
    private String suscripcion = "";
    private final Runnable espera = registro::vencer;
    private final Runnable refrescar = this::pintar;

    Panel(Context contexto, Hc05BluetoothService servicio, ControladorConfiguracion configuracion,
          ControladorMedicion medicion) {
        super(contexto);
        this.servicio = servicio;
        this.configuracion = configuracion;
        this.medicion = medicion;
        setOrientation(VERTICAL);
        setContentDescription("Diagnóstico");
        titulo("Estado de comunicación");
        resumen = tarjeta();
        boton(fila(), "Copiar registro", this::copiar);
        titulo("Prueba automática BLE");
        pruebas = tarjeta();
        sincronizar = boton(fila(), "Repetir prueba y sincronizar", configuracion::probarRutas);
        titulo("Pruebas con Arduino");
        LinearLayout consultas = fila();
        q = boton(consultas, "Q · Rango", () -> configuracion.consultar(true));
        s = boton(consultas, "S · Estado", () -> configuracion.consultar(false));
        titulo("Transporte y servicio");
        puerto = tarjeta();
        puerto.setTextSize(13);
        titulo("Registro · últimos 120 eventos");
        LinearLayout acciones = fila();
        boton(acciones, "Copiar registro", this::copiar);
        boton(acciones, "Limpiar", () -> {
            registro.limpiar();
            pintar();
        });
        historial = tarjeta();
        historial.setTypeface(Typeface.MONOSPACE);
        historial.setTextSize(12);
        historial.setTextIsSelectable(true);
        configuracion.agregarObservador(this);
        servicio.observar(this);
    }

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }

    private void titulo(String texto) {
        TextView v = new TextView(getContext());
        v.setText(texto);
        v.setTextColor(ContextCompat.getColor(getContext(), R.color.ekyvra_primario_oscuro));
        v.setTextSize(17);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setPadding(0, dp(12), 0, dp(6));
        addView(v);
    }

    private TextView tarjeta() {
        TextView v = new TextView(getContext());
        v.setBackgroundResource(R.drawable.bg_seccion);
        v.setPadding(dp(12), dp(12), dp(12), dp(12));
        v.setTextColor(ContextCompat.getColor(getContext(), R.color.ekyvra_texto));
        v.setLineSpacing(dp(3), 1);
        addView(v, LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        return v;
    }

    private LinearLayout fila() {
        LinearLayout fila = new LinearLayout(getContext());
        addView(fila, LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        return fila;
    }

    private Button boton(LinearLayout fila, String texto, Runnable accion) {
        Button b = new com.google.android.material.button.MaterialButton(getContext());
        b.setText(texto);
        b.setAllCaps(false);
        b.setOnClickListener(v -> {
            if ((v == q || v == s || v == sincronizar) && !puedeConsultar()) return;
            accion.run();
            pintar();
        });
        LayoutParams p = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1);
        if (fila.getChildCount() > 0) p.setMarginStart(dp(8));
        fila.addView(b, p);
        return b;
    }

    private String estado() {
        String fase = getContext().getString(MainActivity.textoEstado(configuracion.getEstado()));
        return conexion + "\n" + fase + "\n" + registro.respuesta
                + "\nTX escrito: " + registro.tx + " B   ·   RX: " + registro.rx + " B";
    }

    private void copiar() {
        String texto = getContext().getString(R.string.encabezado_registro, Build.VERSION.RELEASE) + "\n"
                + estado() + "\n" + registro.resumenBle() + "\n" + perfil + suscripcion
                + "\n\n" + registro.texto();
        ClipboardManager c = (ClipboardManager) getContext().getSystemService(Context.CLIPBOARD_SERVICE);
        c.setPrimaryClip(ClipData.newPlainText("EKYVRA", texto));
        Toast.makeText(getContext(), "Registro copiado", Toast.LENGTH_SHORT).show();
    }

    private boolean puedeConsultar() {
        return servicio.conectado() && !medicion.enProceso() && !configuracion.ocupada()
                && !registro.pendiente();
    }

    private void pintar() {
        removeCallbacks(refrescar);
        if (!isShown()) return;
        resumen.setText(estado());
        pruebas.setText(registro.resumenBle());
        String infoPuerto = perfil + suscripcion;
        puerto.setText(infoPuerto);
        String texto = registro.texto();
        if (texto.isEmpty()) texto = "Sin eventos";
        if (!texto.contentEquals(historial.getText())) historial.setText(texto);
        boolean libre = puedeConsultar();
        q.setEnabled(libre);
        s.setEnabled(libre);
        sincronizar.setEnabled(libre);
        postDelayed(refrescar, 400);
    }

    @Override protected void onVisibilityChanged(View v, int visibilidad) {
        super.onVisibilityChanged(v, visibilidad);
        if (resumen != null && visibilidad == VISIBLE) post(refrescar);
    }

    @Override protected void onDetachedFromWindow() {
        removeCallbacks(refrescar);
        removeCallbacks(espera);
        super.onDetachedFromWindow();
    }

    @Override public void inicio(String modo) {
        removeCallbacks(espera);
        registro.reiniciar();
        conexion = "Conectando por " + modo;
        perfil = modo;
        suscripcion = "";
        registro.agregar(conexion);
    }

    @Override public void enlace(String mensaje, boolean conectado) {
        conexion = mensaje;
        registro.agregar(mensaje);
        if (!conectado) {
            removeCallbacks(espera);
            registro.cancelar();
        }
    }

    @Override public void puerto(String id, String tx, String rx, String tipo) {
        perfil = "Servicio BLE\n" + id + "\nTX · " + tipo + "\n" + tx + "\nRX\n" + rx;
        registro.agregar(perfil);
    }

    @Override public void detalle(String mensaje) {
        registro.agregar(mensaje);
        if (mensaje.contains("CCCD")) suscripcion = "\n" + mensaje;
    }

    @Override public void onConfiguracionActualizada(Configuracion nueva) {
        registro.agregar(getContext().getString(MainActivity.textoEstado(configuracion.getEstado())));
    }

    @Override public void onMensaje(String mensaje) { registro.agregar(mensaje); }

    @Override public void onPrueba(String texto) { registro.prueba(texto); }

    @Override public void comando(String texto) {
        removeCallbacks(espera);
        registro.enviar(texto, SystemClock.elapsedRealtime());
        postDelayed(espera, 5000);
    }

    @Override public void escrito(int bytes) {
        registro.tx += bytes;
        registro.agregar("Escritura local OK: " + bytes + " B");
    }

    @Override public void rechazada(String detalle) {
        removeCallbacks(espera);
        registro.rechazar(detalle);
    }

    @Override public void recibido(byte[] datos) { registro.recibir(datos); }

    @Override public void linea(String texto) {
        registro.linea(texto, SystemClock.elapsedRealtime());
        if (!registro.pendiente()) removeCallbacks(espera);
    }
}
