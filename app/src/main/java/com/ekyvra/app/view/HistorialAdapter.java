package com.ekyvra.app.view;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.ekyvra.app.R;
import com.ekyvra.app.model.EstadoMedicion;
import com.ekyvra.app.model.Medicion;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Filas del historico. Recibe siempre la lista ya ordenada (lo mas reciente
 * primero) y la pinta: fecha, BPM, estado y como afecto esa medicion.
 */
public final class HistorialAdapter extends RecyclerView.Adapter<HistorialAdapter.Fila> {

    private final List<Medicion> mediciones = new ArrayList<>();
    private final SimpleDateFormat formato =
            new SimpleDateFormat("dd/MM/yyyy  HH:mm", Locale.getDefault());

    public void setMediciones(List<Medicion> nuevas) {
        mediciones.clear();
        if (nuevas != null) {
            mediciones.addAll(nuevas);
        }
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public Fila onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View vista = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_historial, parent, false);
        return new Fila(vista);
    }

    @Override
    public void onBindViewHolder(@NonNull Fila holder, int position) {
        Medicion medicion = mediciones.get(position);

        holder.fecha.setText(formato.format(new Date(medicion.getFechaMillis())));
        holder.bpm.setText(medicion.getBpm() + " bpm");
        holder.estado.setText(medicion.getEstado().getEtiqueta());
        holder.efecto.setText(medicion.getEfectoDetallado());

        int color = ContextCompat.getColor(holder.itemView.getContext(), colorDe(medicion.getEstado()));
        holder.estado.setTextColor(color);
        holder.punto.getBackground().setTint(color);
    }

    @Override
    public int getItemCount() {
        return mediciones.size();
    }

    private static int colorDe(EstadoMedicion estado) {
        switch (estado) {
            case NORMAL:
                return R.color.estado_normal;
            case BRADICARDIA:
                return R.color.estado_bradicardia;
            case TAQUICARDIA:
                return R.color.estado_taquicardia;
            case BAJO_EDAD:
                return R.color.estado_bradicardia;
            case ALTO_EDAD:
                return R.color.estado_taquicardia;
            case EN_PROCESO:
                return R.color.estado_proceso;
            default:
                return R.color.estado_senal;
        }
    }

    static final class Fila extends RecyclerView.ViewHolder {
        final TextView fecha;
        final TextView bpm;
        final TextView estado;
        final TextView efecto;
        final View punto;

        Fila(@NonNull View itemView) {
            super(itemView);
            fecha = itemView.findViewById(R.id.txtFechaFila);
            bpm = itemView.findViewById(R.id.txtBpmFila);
            estado = itemView.findViewById(R.id.txtEstadoFila);
            efecto = itemView.findViewById(R.id.txtEfectoFila);
            punto = itemView.findViewById(R.id.vistaPunto);
        }
    }
}
