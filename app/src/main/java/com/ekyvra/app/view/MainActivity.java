package com.ekyvra.app.view;

import android.Manifest;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.tabs.TabLayout;
import com.ekyvra.app.R;
import com.ekyvra.app.bluetooth.Dispositivo;
import com.ekyvra.app.bluetooth.Hc05BluetoothService;
import com.ekyvra.app.controller.ControladorConfiguracion;
import com.ekyvra.app.controller.ControladorConexion;
import com.ekyvra.app.controller.ControladorMedicion;
import com.ekyvra.app.data.HistorialLocal;
import com.ekyvra.app.model.CategoriaImc;
import com.ekyvra.app.model.Configuracion;
import com.ekyvra.app.model.CondicionFisica;
import com.ekyvra.app.model.EstadoMedicion;
import com.ekyvra.app.model.HistorialFifo;
import com.ekyvra.app.model.Medicion;
import com.ekyvra.app.model.Sexo;
import com.ekyvra.app.protocol.Evento;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Vista unica de la app (MVC): solo monta layouts y traduce eventos de los
 * controladores en cambios de widgets. Toda la logica (Bluetooth, protocolo,
 * historico FIFO) vive en los controladores y el modelo.
 */
public class MainActivity extends AppCompatActivity
        implements ControladorConexion.Observador,
        ControladorMedicion.Observador,
        ControladorConfiguracion.Observador,
        HistorialFifo.Observador {

    private static final int CODIGO_PERMISOS = 1001;
    private static final int PESTANA_MEDICION = 0;
    private static final int PESTANA_CONFIGURAR = 1;
    private static final int PESTANA_DIAGNOSTICO = 2;

    // --- controladores (capa Controller) ---
    private ControladorConexion conexion;
    private ControladorMedicion medicion;
    private ControladorConfiguracion configuracion;

    // --- pestanas ---
    private TabLayout pestanas;
    private View pestanaMedicion;
    private View pestanaConfiguracion;
    private View pestanaExtra;
    private int pestanaAnterior;
    private final OnBackPressedCallback cerrarDiagnostico = new OnBackPressedCallback(false) {
        @Override public void handleOnBackPressed() {
            irAPestana(pestanaAnterior);
        }
    };

    public interface Extension {
        View crearPanel(MainActivity actividad, Hc05BluetoothService servicio,
                        ControladorConfiguracion configuracion, ControladorMedicion medicion);
    }

    // --- widgets ---
    private TextView txtEstadoConexion;
    private Spinner spinnerDispositivos;
    private Button btnConectar;
    private EditText inpEdad;
    private Spinner unidadEdad;
    private EditText inpPeso;
    private EditText inpAltura;
    private Spinner spinnerSexo;
    private Spinner spinnerCondicion;
    private TextView txtConfigActual;
    private TextView txtImc;
    private TextView txtImcCategoria;
    private OndaView ondaView;
    private TextView txtBpm;
    private TextView txtRestantes;
    private ProgressBar progressTiempo;
    private TextView txtEstadoMedicion;
    private TextView txtResultado;
    private CheckBox chkParciales;
    private Button btnReiniciar;
    private Button btnGuardar;
    private TextView txtHistoricoVacio;
    private RecyclerView recyclerHistorial;
    private TextView txtContador;
    private HistorialAdapter adaptadorHistorial;

    private ArrayAdapter<Dispositivo> adaptadorDispositivos;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        enlazarWidgets();

        // Ensamblado: un unico servicio Bluetooth compartido por los 3 controladores
        Hc05BluetoothService servicio = new Hc05BluetoothService(this);
        conexion = new ControladorConexion(servicio);
        Handler ui = new Handler(Looper.getMainLooper());
        ControladorMedicion.Reloj reloj = new ControladorMedicion.Reloj() {
            @Override public long ahora() { return SystemClock.elapsedRealtime(); }

            @Override public Runnable programar(Runnable tarea, long ms) {
                ui.postDelayed(tarea, ms);
                return () -> ui.removeCallbacks(tarea);
            }
        };
        configuracion = new ControladorConfiguracion(servicio, reloj);
        medicion = new ControladorMedicion(servicio, configuracion, HistorialLocal.abrir(this), reloj);

        conexion.agregarObservador(this);
        medicion.agregarObservador(this);
        configuracion.agregarObservador(this);
        medicion.getHistorial().agregarObservador(this);

        prepararPestanas();
        if (getApplication() instanceof Extension extension) {
            // El panel recoge el registro desde la conexión, incluso antes de abrirlo.
            pestanaExtra = extension.crearPanel(this, servicio, configuracion, medicion);
            pestanaExtra.setVisibility(View.GONE);
            ((android.view.ViewGroup) pestanaMedicion.getParent()).addView(pestanaExtra);
            getOnBackPressedDispatcher().addCallback(this, cerrarDiagnostico);
            findViewById(R.id.txtTitulo).setOnLongClickListener(v -> {
                if (cerrarDiagnostico.isEnabled()) {
                    cerrarDiagnostico.handleOnBackPressed();
                } else {
                    pestanaAnterior = pestanas.getSelectedTabPosition();
                    pestanas.addTab(pestanas.newTab().setText(pestanaExtra.getContentDescription()), true);
                }
                return true;
            });
        }
        prepararSpinner();
        prepararSpinnersConfiguracion();
        prepararBotones();
        pintarConfiguracion(configuracion.getConfiguracion());
        pintarHistorial(medicion.getHistorial().aListaMasRecientePrimero());
        actualizarVistaImc();

        pedirPermisosBluetooth();
    }

    @Override
    protected void onResume() {
        super.onResume();
        medicion.actualizarTiempo();
        cargarDispositivos();
    }

    @Override
    protected void onDestroy() {
        medicion.getHistorial().eliminarObservador(this);
        conexion.eliminarObservador(this);
        medicion.eliminarObservador(this);
        medicion.cancelarEspera();
        configuracion.eliminarObservador(this);
        conexion.desconectar();
        super.onDestroy();
    }

    // ---------------------------------------------------------------
    //  Montaje de la vista
    // ---------------------------------------------------------------

    private void enlazarWidgets() {
        pestanas = findViewById(R.id.pestanas);
        pestanaMedicion = findViewById(R.id.pestanaMedicion);
        pestanaConfiguracion = findViewById(R.id.pestanaConfiguracion);

        txtEstadoConexion = findViewById(R.id.txtEstadoConexion);
        spinnerDispositivos = findViewById(R.id.spinnerDispositivos);
        btnConectar = findViewById(R.id.btnConectar);
        inpEdad = findViewById(R.id.inpEdad);
        unidadEdad = findViewById(R.id.unidadEdad);
        inpPeso = findViewById(R.id.inpPeso);
        inpAltura = findViewById(R.id.inpAltura);
        spinnerSexo = findViewById(R.id.spinnerSexo);
        spinnerCondicion = findViewById(R.id.spinnerCondicion);
        txtConfigActual = findViewById(R.id.txtConfigActual);
        txtImc = findViewById(R.id.txtImc);
        txtImcCategoria = findViewById(R.id.txtImcCategoria);
        ondaView = findViewById(R.id.ondaView);
        txtBpm = findViewById(R.id.txtBpm);
        txtRestantes = findViewById(R.id.txtRestantes);
        progressTiempo = findViewById(R.id.progressTiempo);
        progressTiempo.setMax(Evento.SEGUNDOS);   // el max del XML es solo el valor por defecto
        txtEstadoMedicion = findViewById(R.id.txtEstadoMedicion);
        txtResultado = findViewById(R.id.txtResultado);
        chkParciales = findViewById(R.id.chkParciales);
        btnReiniciar = findViewById(R.id.btnReiniciar);
        btnGuardar = findViewById(R.id.btnGuardar);
        txtHistoricoVacio = findViewById(R.id.txtHistoricoVacio);
        recyclerHistorial = findViewById(R.id.recyclerHistorial);
        txtContador = findViewById(R.id.txtContador);

        adaptadorHistorial = new HistorialAdapter();
        recyclerHistorial.setAdapter(adaptadorHistorial);
    }

    private void prepararSpinner() {
        adaptadorDispositivos = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, new ArrayList<>());
        spinnerDispositivos.setAdapter(adaptadorDispositivos);
    }

    private void prepararBotones() {
        btnConectar.setOnClickListener(v -> {
            if (conexion.conectado()) {
                conexion.desconectar();
                return;
            }
            Dispositivo seleccionado = (Dispositivo) spinnerDispositivos.getSelectedItem();
            if (seleccionado == null) {
                aviso(getString(R.string.sin_dispositivos));
                return;
            }
            btnConectar.setEnabled(false);
            conexion.conectar(seleccionado.getDireccion());
        });

        findViewById(R.id.btnSincronizar).setOnClickListener(v -> configuracion.sincronizar());
        findViewById(R.id.btnAplicar).setOnClickListener(v -> aplicarPerfil());
        findViewById(R.id.btnReset).setOnClickListener(v -> restablecerPerfil());

        btnReiniciar.setOnClickListener(v -> {
            ondaView.limpiar();
            medicion.reiniciarMedicion(chkParciales.isChecked());
        });

        btnGuardar.setOnClickListener(v -> medicion.guardarPendiente());

        // Enlaces entre pestanas (ademas del propio TabLayout)
        findViewById(R.id.btnIrConfigurar).setOnClickListener(v -> irAPestana(PESTANA_CONFIGURAR));
        findViewById(R.id.btnIrMedicion).setOnClickListener(v -> irAPestana(PESTANA_MEDICION));

        // El IMC se recalcula mientras el usuario escribe peso o altura
        TextWatcher recalcularImc = new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                // no hace falta
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                actualizarVistaImc();
            }

            @Override
            public void afterTextChanged(Editable s) {
                // no hace falta
            }
        };
        inpPeso.addTextChangedListener(recalcularImc);
        inpAltura.addTextChangedListener(recalcularImc);
        inpEdad.addTextChangedListener(recalcularImc);
        unidadEdad.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View v, int pos, long id) {
                actualizarVistaImc();
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
    }

    // ---------------------------------------------------------------
    //  Pestanas
    // ---------------------------------------------------------------

    private void prepararPestanas() {
        pestanas.addTab(pestanas.newTab().setText(R.string.pestana_medicion));
        pestanas.addTab(pestanas.newTab().setText(R.string.pestana_configurar));
        pestanas.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override
            public void onTabSelected(TabLayout.Tab tab) {
                mostrarPestana(tab.getPosition());
            }

            @Override
            public void onTabUnselected(TabLayout.Tab tab) {
                // no hace falta
            }

            @Override
            public void onTabReselected(TabLayout.Tab tab) {
                // no hace falta
            }
        });
        mostrarPestana(PESTANA_MEDICION);
    }

    private void irAPestana(int posicion) {
        TabLayout.Tab tab = pestanas.getTabAt(posicion);
        if (tab != null) {
            tab.select();
        }
    }

    private void mostrarPestana(int posicion) {
        boolean configurar = posicion == PESTANA_CONFIGURAR;
        pestanaMedicion.setVisibility(posicion == PESTANA_MEDICION ? View.VISIBLE : View.GONE);
        pestanaConfiguracion.setVisibility(configurar ? View.VISIBLE : View.GONE);
        if (pestanaExtra != null) {
            boolean diagnostico = posicion == PESTANA_DIAGNOSTICO;
            pestanaExtra.setVisibility(diagnostico ? View.VISIBLE : View.GONE);
            if (diagnostico || cerrarDiagnostico.isEnabled()) {
                findViewById(R.id.contenido).scrollTo(0, 0);
            }
            cerrarDiagnostico.setEnabled(diagnostico);
            if (!diagnostico && pestanas.getTabCount() > PESTANA_DIAGNOSTICO) {
                pestanas.removeTabAt(PESTANA_DIAGNOSTICO);
            }
        }
    }

    // ---------------------------------------------------------------
    //  Pestana Configurar: spinners, IMC y acciones
    // ---------------------------------------------------------------

    private void prepararSpinnersConfiguracion() {
        ArrayAdapter<String> sexoAdapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item,
                new String[]{getString(R.string.sexo_masculino),
                        getString(R.string.sexo_femenino)});
        spinnerSexo.setAdapter(sexoAdapter);

        // "Sin declarar" + los 6 niveles de la tabla de referencia; la logica
        // vive en el modelo (ClasificadorCondicionFisica), no en el firmware
        CondicionFisica[] niveles = CondicionFisica.values();
        String[] etiquetas = new String[niveles.length + 1];
        etiquetas[0] = getString(R.string.sin_declarar);
        for (int i = 0; i < niveles.length; i++) {
            etiquetas[i + 1] = niveles[i].getEtiqueta();
        }
        spinnerCondicion.setAdapter(new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, etiquetas));
    }

    /** "Aplicar": el modelo valida todo y el controlador manda el JSON. */
    private void aplicarPerfil() {
        try {
            int edad = Integer.parseInt(inpEdad.getText().toString().trim());
            double peso = leerDecimal(inpPeso, getString(R.string.peso_invalido));
            double altura = leerDecimal(inpAltura, getString(R.string.altura_invalida));
            Sexo sexo = spinnerSexo.getSelectedItemPosition() == 1 ? Sexo.MUJER : Sexo.HOMBRE;
            int posicion = spinnerCondicion.getSelectedItemPosition();
            CondicionFisica condicion = posicion <= 0 ? null
                    : CondicionFisica.values()[posicion - 1];
            Configuracion actual = configuracion.getConfiguracion();
            configuracion.aplicarPerfil(unidadEdad.getSelectedItemPosition() == 1
                    ? actual.conPerfilMeses(edad, peso, altura, sexo, condicion)
                    : actual.conPerfil(edad, peso, altura, sexo, condicion));
        } catch (NumberFormatException e) {
            aviso(getString(R.string.datos_invalidos));
        } catch (IllegalArgumentException e) {
            aviso(e.getMessage() != null ? e.getMessage()
                    : getString(R.string.datos_invalidos));
        }
    }

    /** "Reset": limpia los campos y vuelve a Predeterminado (app y Arduino). */
    private void restablecerPerfil() {
        inpEdad.setText("");
        unidadEdad.setSelection(0);
        inpPeso.setText("");
        inpAltura.setText("");
        spinnerSexo.setSelection(0);
        spinnerCondicion.setSelection(0);
        configuracion.restablecerPredeterminado();
    }

    /** Previsualiza el IMC mientras el usuario escribe (peso / altura^2). */
    private void actualizarVistaImc() {
        Double imc = imcDeLosCampos();
        if (imc == null) {
            txtImc.setText(R.string.imc_sin_valor);
            pintarBadge(txtImcCategoria, getString(R.string.imc_sin_categoria),
                    R.color.estado_senal);
            return;
        }
        txtImc.setText(String.format(Locale.US, "%.1f", imc));
        int edad;
        try {
            edad = Integer.parseInt(inpEdad.getText().toString().trim());
        } catch (NumberFormatException e) {
            edad = -1;
        }
        if (edad < (unidadEdad.getSelectedItemPosition() == 1 ? 216 : 18)) {
            pintarBadge(txtImcCategoria, getString(R.string.solo_adultos), R.color.estado_senal);
            return;
        }
        CategoriaImc categoria = CategoriaImc.de(imc);
        pintarBadge(txtImcCategoria, categoria.getEtiqueta(), colorDe(categoria));
    }

    /** Lee peso y altura de los campos; null si estan vacios o sin sentido. */
    private Double imcDeLosCampos() {
        try {
            double peso = leerDecimal(inpPeso, null);
            double altura = leerDecimal(inpAltura, null);
            if (peso <= 0 || altura <= 0) {
                return null;
            }
            return Configuracion.calcularImc(peso, altura);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * Convierte un campo a decimal aceptando tambien la coma decimal.
     * @param mensajeError mensaje para el usuario; null solo para previsualizar
     */
    private double leerDecimal(EditText campo, String mensajeError) {
        String texto = campo.getText().toString().trim().replace(',', '.');
        if (texto.isEmpty()) {
            if (mensajeError == null) {
                throw new NumberFormatException("vacio");
            }
            throw new IllegalArgumentException(mensajeError);
        }
        return Double.parseDouble(texto);
    }

    private void cargarDispositivos() {
        List<Dispositivo> emparejados = conexion.dispositivosEmparejados();
        adaptadorDispositivos.clear();
        adaptadorDispositivos.addAll(emparejados);
        adaptadorDispositivos.notifyDataSetChanged();
        if (emparejados.isEmpty()) {
            aviso(getString(R.string.sin_dispositivos));
        }
    }

    private void pedirPermisosBluetooth() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return;                       // Android 11 o menos: permisos al instalar
        }
        List<String> faltan = new ArrayList<>();
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT)
                != PackageManager.PERMISSION_GRANTED) {
            faltan.add(Manifest.permission.BLUETOOTH_CONNECT);
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN)
                != PackageManager.PERMISSION_GRANTED) {
            faltan.add(Manifest.permission.BLUETOOTH_SCAN);
        }
        if (!faltan.isEmpty()) {
            requestPermissions(faltan.toArray(new String[0]), CODIGO_PERMISOS);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permisos,
                                           @NonNull int[] resultados) {
        super.onRequestPermissionsResult(requestCode, permisos, resultados);
        if (requestCode == CODIGO_PERMISOS) {
            cargarDispositivos();
        }
    }

    // ---------------------------------------------------------------
    //  ControladorConexion.Observador
    // ---------------------------------------------------------------

    @Override
    public void onEstadoConexion(String texto, boolean conectado) {
        enHiloUi(() -> {
            txtEstadoConexion.setText(texto);
            txtEstadoConexion.setTextColor(ContextCompat.getColor(this,
                    conectado ? R.color.estado_bradicardia : R.color.ekyvra_texto_suave));
            btnConectar.setEnabled(true);
            btnConectar.setText(conectado ? R.string.desconectar : R.string.conectar);
            actualizarControles();
        });
    }

    // ---------------------------------------------------------------
    //  ControladorMedicion.Observador
    // ---------------------------------------------------------------

    @Override
    public void onProgreso(int bpm, int latidos, int restantes,
                           EstadoMedicion estado, ControladorMedicion.Fase fase) {
        enHiloUi(() -> {
            actualizarControles();
            boolean enProceso = fase != ControladorMedicion.Fase.INACTIVA;
            getWindow().getDecorView().setKeepScreenOn(enProceso);
            txtBpm.setText(bpm > 0 ? String.valueOf(bpm) : "--");
            progressTiempo.setProgress(fase == ControladorMedicion.Fase.MIDIENDO ? restantes : 0);
            if (enProceso) {
                txtRestantes.setText(fase == ControladorMedicion.Fase.ESPERANDO_INICIO
                        ? "-- s" : getString(R.string.segundos_restantes, restantes));
                int etiqueta = switch (fase) {
                    case ESPERANDO_INICIO -> R.string.esperando_inicio;
                    case CALIBRANDO -> R.string.calibrando;
                    case ESPERANDO_RESULTADO -> R.string.esperando_arduino;
                    default -> bpm > 0 ? R.string.midiendo_parcial : R.string.midiendo;
                };
                pintarBadge(txtEstadoMedicion, getString(etiqueta), R.color.estado_proceso);
            } else if (estado == EstadoMedicion.EN_PROCESO) {
                txtRestantes.setText(R.string.sin_progreso);
                pintarBadge(txtEstadoMedicion, getString(R.string.sin_progreso), R.color.estado_senal);
            } else {
                txtRestantes.setText(R.string.toma_finalizada);
                pintarBadge(txtEstadoMedicion, estado.getEtiqueta(), colorDe(estado));
            }
        });
    }

    @Override
    public void onOnda(int[] muestras) {
        enHiloUi(() -> ondaView.agregarMuestras(muestras));
    }

    @Override
    public void onDisponibilidadOnda(boolean disponible) {
        enHiloUi(() -> ondaView.setDisponible(disponible));
    }

    @Override
    public void onResultadoPendiente(Medicion medicionGuardable, String detalle) {
        enHiloUi(() -> {
            if (medicionGuardable == null) {
                btnGuardar.setEnabled(false);
                txtResultado.setVisibility(View.GONE);
                return;
            }
            // El resultado es el paso 7 del flujo: se muestra siempre, aunque
            // el usuario este en la pestana Configurar
            irAPestana(PESTANA_MEDICION);
            StringBuilder texto = new StringBuilder()
                    .append("Resultado: ").append(medicionGuardable.getBpm())
                    .append(" bpm - ")
                    .append(medicionGuardable.getEstado().getEtiqueta());
            if (detalle != null) {
                texto.append("\n").append(detalle);
            }
            btnGuardar.setEnabled(true);
            txtResultado.setVisibility(View.VISIBLE);
            txtResultado.setText(texto.toString());
        });
    }

    @Override
    public void onMensaje(String mensaje) {
        enHiloUi(() -> aviso(mensaje));
    }

    // ---------------------------------------------------------------
    //  ControladorConfiguracion.Observador
    // ---------------------------------------------------------------

    @Override
    public void onConfiguracionActualizada(Configuracion nueva) {
        enHiloUi(() -> pintarConfiguracion(nueva));
    }

    public static int textoEstado(ControladorConfiguracion.Estado estado) {
        switch (estado) {
            case PROBANDO: return R.string.probando_ble;
            case SIN_RESPUESTA: return R.string.sin_respuesta;
            case ESPERANDO_PARAM: return R.string.esperando_rango;
            case ESPERANDO_ONDA: return R.string.esperando_onda;
            case RANGO_AGOTADO: return R.string.rango_agotado;
            case ONDA_AGOTADA: return R.string.onda_agotada;
            case SIN_ONDA: return R.string.sin_onda;
            case LISTO: return R.string.rango_y_onda;
            default: return R.string.sin_confirmar;
        }
    }

    private void pintarConfiguracion(Configuracion actual) {
        String rango = getString(R.string.rango, actual.getUmbralBajo(), actual.getUmbralAlto(),
                getString(textoEstado(configuracion.getEstado())));
        if (conexion.conectado()) {
            boolean lista = configuracion.getEstado() == ControladorConfiguracion.Estado.LISTO;
            txtEstadoConexion.setTextColor(ContextCompat.getColor(this,
                    lista ? R.color.estado_normal : R.color.estado_bradicardia));
            if (!lista && !medicion.enProceso()) ondaView.setDisponible(false);
        }
        txtConfigActual.setText(actual.getEtiqueta() + "\n" + rango);
        TextView indicador = findViewById(R.id.txtRango);
        indicador.setText(rango);
        indicador.setTextColor(ContextCompat.getColor(this, R.color.ekyvra_texto));
        actualizarControles();
        int color = ContextCompat.getColor(this, actual.esPredeterminado()
                ? R.color.estado_senal : R.color.ekyvra_acento);
        Drawable fondo = txtConfigActual.getBackground().mutate();
        fondo.setTint(color);
        txtConfigActual.setBackground(fondo);
    }

    private void actualizarControles() {
        boolean libre = !medicion.enProceso() && !configuracion.ocupada();
        chkParciales.setEnabled(!medicion.enProceso());
        btnReiniciar.setEnabled(libre && configuracion.confirmada());
        findViewById(R.id.btnAplicar).setEnabled(libre);
        findViewById(R.id.btnReset).setEnabled(libre);
        findViewById(R.id.btnSincronizar).setVisibility(libre && conexion.conectado()
                && !configuracion.confirmada() ? View.VISIBLE : View.GONE);
    }

    // ---------------------------------------------------------------
    //  HistorialFifo.Observador
    // ---------------------------------------------------------------

    @Override
    public void onHistorialCambiado(List<Medicion> mediciones) {
        enHiloUi(() -> pintarHistorial(mediciones));
    }

    private void pintarHistorial(List<Medicion> mediciones) {
        adaptadorHistorial.setMediciones(mediciones);
        boolean vacio = mediciones.isEmpty();
        txtHistoricoVacio.setVisibility(vacio ? View.VISIBLE : View.GONE);
        recyclerHistorial.setVisibility(vacio ? View.GONE : View.VISIBLE);
        txtContador.setText(mediciones.size() + "/" + HistorialFifo.CAPACIDAD_MAXIMA);
    }

    // ---------------------------------------------------------------
    //  Utilidades
    // ---------------------------------------------------------------

    /** Los callbacks del Bluetooth llegan en hilos propios: la vista se pinta en el hilo UI. */
    private void enHiloUi(Runnable tarea) {
        if (isFinishing()) {
            return;
        }
        runOnUiThread(tarea);
    }

    private void aviso(String mensaje) {
        Toast.makeText(this, mensaje, Toast.LENGTH_SHORT).show();
    }

    private void pintarBadge(TextView vista, String texto, int colorRecurso) {
        vista.setText(texto);
        Drawable fondo = vista.getBackground().mutate();
        fondo.setTint(ContextCompat.getColor(this, colorRecurso));
        vista.setBackground(fondo);
    }

    private int colorDe(EstadoMedicion estado) {
        switch (estado) {
            case NORMAL:
                return R.color.estado_normal;
            case BRADICARDIA:
                return R.color.estado_bradicardia;
            case TAQUICARDIA:
                return R.color.estado_taquicardia;
            case BAJO_EDAD:
                return R.color.estado_bradicardia;   // esta por debajo: mismo aviso
            case ALTO_EDAD:
                return R.color.estado_taquicardia;   // esta por encima: mismo aviso
            case EN_PROCESO:
                return R.color.estado_proceso;
            default:
                return R.color.estado_senal;
        }
    }

    /** Colores de la categoria de IMC (mismos limites que la guia clinica). */
    private int colorDe(CategoriaImc categoria) {
        switch (categoria) {
            case BAJO_PESO:
                return R.color.estado_proceso;
            case NORMOPESO:
                return R.color.estado_normal;
            case SOBREPESO:
                return R.color.estado_bradicardia;
            default:
                return R.color.estado_taquicardia;
        }
    }
}
