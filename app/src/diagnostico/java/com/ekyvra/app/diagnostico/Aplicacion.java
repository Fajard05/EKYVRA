package com.ekyvra.app.diagnostico;

import android.app.Application;
import android.view.View;
import com.ekyvra.app.bluetooth.Hc05BluetoothService;
import com.ekyvra.app.controller.ControladorConfiguracion;
import com.ekyvra.app.controller.ControladorMedicion;
import com.ekyvra.app.view.MainActivity;

public final class Aplicacion extends Application implements MainActivity.Extension {
    @Override public View crearPanel(MainActivity actividad, Hc05BluetoothService servicio,
                                     ControladorConfiguracion configuracion, ControladorMedicion medicion) {
        return new Panel(actividad, servicio, configuracion, medicion);
    }
}
