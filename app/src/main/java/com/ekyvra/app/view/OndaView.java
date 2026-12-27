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
 * una curva suave autoescalada que pasa por cada muestra (el rango 0..1023 del
 * sensor se ajusta al alto de la vista). Si el modulo no transmite la onda, muestra el motivo.
 */
public final class OndaView extends View {

    /** Puntos maximos en pantalla: mas de esto no se distinguen a 160 dp. */
    private static final int MAX_PUNTOS = 100;

    private final ArrayDeque<Integer> valores = new ArrayDeque<>();
    private final float[] alturas = new float[MAX_PUNTOS];
    private final Path trazo = new Path();
    private final Paint pintaLinea = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pintaBase = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pintaTexto = new Paint(Paint.ANTI_ALIAS_FLAG);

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
        this.aviso = disponible
                ? "Esperando la onda..."
                : "Onda no disponible";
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
        // No amplificar ruido de unos pocos pasos del ADC hasta llenar la gráfica.
        float medio = (maximo + minimo) / 2f;
        int rango = Math.max(50, maximo - minimo);
        float margen = dp(8);

        int n = 0;
        for (int valor : valores) {
            float relacion = 0.5f + (valor - medio) / rango;
            alturas[n++] = alto - margen - relacion * (alto - 2 * margen);
        }
        float paso = (ancho - 1) / (float) (MAX_PUNTOS - 1);
        trazo.reset();
        trazo.moveTo(0, alturas[0]);
        for (int i = 1; i < n; i++) {
            float y0 = alturas[i - 1];
            float y1 = alturas[i];
            float x0 = (i - 1) * paso;
            trazo.cubicTo(x0 + paso / 3, acotar(y0 + pendiente(i - 1, n) / 3, y0, y1),
                    x0 + 2 * paso / 3, acotar(y1 - pendiente(i, n) / 3, y0, y1),
                    x0 + paso, y1);
        }
        canvas.drawPath(trazo, pintaLinea);
    }

    /** Inclinacion de la curva en un punto, segun sus vecinos. */
    private float pendiente(int i, int n) {
        int previo = Math.max(0, i - 1);
        int siguiente = Math.min(n - 1, i + 1);
        return (alturas[siguiente] - alturas[previo]) / (siguiente - previo);
    }

    /** La curva no sale del tramo entre dos muestras: no inventa picos. */
    private static float acotar(float y, float a, float b) {
        return Math.max(Math.min(a, b), Math.min(Math.max(a, b), y));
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
