package com.ekyvra.app.view;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.View;

import androidx.core.content.ContextCompat;

import com.ekyvra.app.R;

import java.util.ArrayDeque;

/**
 * Lienzo de la onda del pulso. Recibe los lotes de muestras del Arduino y pinta
 * una polilinea autoescalada (el rango 0..1023 del sensor se ajusta al alto del
 * vista). Si el modulo no transmite la onda, muestra el motivo.
 */
public final class OndaView extends View {

    /** Puntos maximos en pantalla: mas de esto no se distinguen a 160 dp. */
    private static final int MAX_PUNTOS = 200;

    private final ArrayDeque<Integer> valores = new ArrayDeque<>();
    private final Path trazo = new Path();
    private final Paint pintaLinea = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pintaBase = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pintaTexto = new Paint(Paint.ANTI_ALIAS_FLAG);

    private boolean disponible = false;
    private String aviso = "Conecta el modulo para ver la onda";

    public OndaView(Context context) {
        this(context, null);
    }

    public OndaView(Context context, AttributeSet attrs) {
        super(context, attrs);
        pintaLinea.setStyle(Paint.Style.STROKE);
        pintaLinea.setStrokeWidth(dp(2));
        pintaLinea.setStrokeCap(Paint.Cap.ROUND);
        pintaLinea.setColor(ContextCompat.getColor(context, R.color.ekyvra_onda));

        pintaBase.setStyle(Paint.Style.STROKE);
        pintaBase.setStrokeWidth(dp(1));
        pintaBase.setColor(ContextCompat.getColor(context, R.color.ekyvra_linea));

        pintaTexto.setTextAlign(Paint.Align.CENTER);
        pintaTexto.setTextSize(dp(12));
        pintaTexto.setColor(ContextCompat.getColor(context, R.color.ekyvra_texto_suave));
    }

    /** Envia un lote de muestras (0..1023) al lienzo. */
    public void agregarMuestras(int[] muestras) {
        if (muestras == null) {
            return;
        }
        for (int muestra : muestras) {
            valores.addLast(muestra);
            while (valores.size() > MAX_PUNTOS) {
                valores.removeFirst();
            }
        }
        invalidate();
    }

    /** true si el Arduino confirmo que transmite la onda (evento "onda"). */
    public void setDisponible(boolean disponible) {
        this.disponible = disponible;
        this.aviso = disponible
                ? "Esperando la onda..."
                : "Onda no disponible:\nel firmware no la transmite\n(ENVIAR_ONDA = 0)";
        if (!disponible) {
            valores.clear();
        }
        invalidate();
    }

    /** Limpia el trazo (al reiniciar la medicion). */
    public void limpiar() {
        valores.clear();
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int ancho = getWidth();
        int alto = getHeight();

        // linea de referencia central
        float centro = alto / 2f;
        canvas.drawLine(0, centro, ancho, centro, pintaBase);

        if (valores.isEmpty()) {
            dibujarAviso(canvas, ancho, alto);
            return;
        }

        // autoescalado segun el minimo y maximo del lote visible
        int minimo = Integer.MAX_VALUE;
        int maximo = Integer.MIN_VALUE;
        for (int valor : valores) {
            minimo = Math.min(minimo, valor);
            maximo = Math.max(maximo, valor);
        }
        int rango = Math.max(1, maximo - minimo);
        float margen = dp(8);

        trazo.reset();
        int n = valores.size();
        int i = 0;
        for (int valor : valores) {
            float x = (n == 1) ? 0 : (ancho - 1) * (i / (float) (n - 1));
            float relacion = (valor - minimo) / (float) rango;   // 0..1
            float y = alto - margen - relacion * (alto - 2 * margen);
            if (i == 0) {
                trazo.moveTo(x, y);
            } else {
                trazo.lineTo(x, y);
            }
            i++;
        }
        canvas.drawPath(trazo, pintaLinea);
    }

    private void dibujarAviso(Canvas canvas, int ancho, int alto) {
        String[] lineas = aviso.split("\n");
        float y = alto / 2f - (lineas.length - 1) * dp(9);
        for (String linea : lineas) {
            canvas.drawText(linea, ancho / 2f, y, pintaTexto);
            y += dp(18);
        }
    }

    private float dp(float valor) {
        return valor * getResources().getDisplayMetrics().density;
    }
}
