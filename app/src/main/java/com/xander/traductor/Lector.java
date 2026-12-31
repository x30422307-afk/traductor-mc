package com.xander.traductor;

import android.app.*;
import android.content.Intent;
import android.graphics.*;
import android.hardware.display.*;
import android.media.*;
import android.media.projection.*;
import android.os.*;
import android.util.DisplayMetrics;
import android.view.Display;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.*;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;
import java.util.*;

public class Lector extends Service {
    static final java.util.regex.Pattern CHAT = java.util.regex.Pattern.compile(
        "^[^A-Za-z0-9]*([A-Za-z0-9_][A-Za-z0-9_ ]{1,19}?) ?[>»›)\\]}][: ]*(.*)$");
    static String mensajes = "", crudo = "";

    final Handler h = new Handler(Looper.getMainLooper());
    final Map<String, Long> vistos = new HashMap<>();
    TextRecognizer ocr;
    Voz voz;
    android.widget.TextView boton;
    boolean pausa, silencio;
    MediaProjection proyeccion;
    VirtualDisplay pantalla;
    ImageReader lector;
    int ancho, alto;

    @Override
    public IBinder onBind(Intent i) { return null; }

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        if (i == null || proyeccion != null) return START_NOT_STICKY;
        getSystemService(NotificationManager.class).createNotificationChannel(
            new NotificationChannel("c", "Lector", NotificationManager.IMPORTANCE_LOW));
        startForeground(1, new Notification.Builder(this, "c")
            .setContentTitle("Leyendo el chat")
            .setSmallIcon(android.R.drawable.ic_menu_view).build());
        proyeccion = getSystemService(MediaProjectionManager.class)
            .getMediaProjection(i.getIntExtra("res", 0), i.getParcelableExtra("data"));
        proyeccion.registerCallback(new MediaProjection.Callback() {
            @Override
            public void onStop() { stopSelf(); }
        }, h);
        ocr = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
        voz = new Voz(this, h);
        ponerBoton();
        ajustar();
        h.postDelayed(this::leer, 1000);
        return START_NOT_STICKY;
    }

    // Botón flotante: tocar = pausa, arrastrar = mover
    void ponerBoton() {
        android.view.WindowManager wm = getSystemService(android.view.WindowManager.class);
        int lado = (int) (48 * getResources().getDisplayMetrics().density);
        android.view.WindowManager.LayoutParams p = new android.view.WindowManager.LayoutParams(lado, lado,
            android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        p.gravity = android.view.Gravity.TOP | android.view.Gravity.END;
        p.x = 300;
        p.y = 10;
        boton = new android.widget.TextView(this);
        boton.setText("⏸");
        boton.setTextSize(22);
        boton.setTextColor(Color.WHITE);
        boton.setGravity(android.view.Gravity.CENTER);
        boton.setBackgroundColor(0xAA000000);
        boton.setOnTouchListener(new android.view.View.OnTouchListener() {
            float x0, y0;
            int px, py;
            boolean movido;

            @Override
            public boolean onTouch(android.view.View v, android.view.MotionEvent e) {
                float dx = e.getRawX() - x0, dy = e.getRawY() - y0;
                if (e.getAction() == android.view.MotionEvent.ACTION_DOWN) {
                    x0 = e.getRawX();
                    y0 = e.getRawY();
                    px = p.x;
                    py = p.y;
                    movido = false;
                } else if (e.getAction() == android.view.MotionEvent.ACTION_MOVE) {
                    if (movido || Math.abs(dx) > 20 || Math.abs(dy) > 20) {
                        movido = true;
                        p.x = px - (int) dx;
                        p.y = py + (int) dy;
                        wm.updateViewLayout(v, p);
                    }
                } else if (e.getAction() == android.view.MotionEvent.ACTION_UP && !movido) {
                    pausa = !pausa;
                    boton.setText(pausa ? "▶" : "⏸");
                    // Al volver, lo que ya está en pantalla no se lee
                    if (pausa) voz.callar();
                    else silencio = true;
                }
                return true;
            }
        });
        wm.addView(boton, p);
    }

    // Se adapta cuando la pantalla gira a horizontal
    void ajustar() {
        DisplayMetrics m = new DisplayMetrics();
        getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(m);
        if (m.widthPixels == ancho && m.heightPixels == alto) return;
        ancho = m.widthPixels;
        alto = m.heightPixels;
        ImageReader viejo = lector;
        lector = ImageReader.newInstance(ancho, alto, PixelFormat.RGBA_8888, 2);
        if (pantalla == null) {
            pantalla = proyeccion.createVirtualDisplay("chat", ancho, alto, m.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, lector.getSurface(), null, h);
        } else {
            pantalla.resize(ancho, alto, m.densityDpi);
            pantalla.setSurface(lector.getSurface());
        }
        if (viejo != null) viejo.close();
    }

    void leer() {
        if (proyeccion == null) return;
        ajustar();
        Image img = lector.acquireLatestImage();
        if (img == null || pausa || MainActivity.visible) {
            if (img != null) img.close();
            h.postDelayed(this::leer, 700);
            return;
        }
        Image.Plane p = img.getPlanes()[0];
        Bitmap todo = Bitmap.createBitmap(p.getRowStride() / p.getPixelStride(), alto, Bitmap.Config.ARGB_8888);
        todo.copyPixelsFromBuffer(p.getBuffer());
        img.close();
        // Solo la zona del chat: arriba a la izquierda
        Bitmap zona = Bitmap.createBitmap(todo, 0, 0, ancho / 2, alto * 6 / 10);
        ocr.process(InputImage.fromBitmap(zona, 0))
            .addOnSuccessListener(this::procesar)
            .addOnCompleteListener(t -> h.postDelayed(this::leer, 700));
    }

    void procesar(Text t) {
        if (pausa) return;
        List<Text.Line> lineas = new ArrayList<>();
        for (Text.TextBlock b : t.getTextBlocks()) lineas.addAll(b.getLines());
        lineas.removeIf(l -> l.getBoundingBox() == null);
        lineas.sort(Comparator.comparingInt(l -> l.getBoundingBox().top));
        if (!t.getText().isEmpty()) crudo = t.getText();
        StringBuilder msg = null;
        int abajo = 0;
        for (Text.Line l : lineas) {
            Rect r = l.getBoundingBox();
            String s = l.getText().trim();
            java.util.regex.Matcher c = CHAT.matcher(s);
            if (c.matches()) {
                guardar(msg);
                msg = new StringBuilder(c.group(1).trim() + "\u0001" + c.group(2));
                abajo = r.bottom;
            } else if (msg != null && !s.startsWith("<") && !s.contains(">") && r.top - abajo < r.height()) {
                msg.append(' ').append(s);
                abajo = r.bottom;
            } else {
                guardar(msg);
                msg = null;
            }
        }
        guardar(msg);
        silencio = false;
    }

    // Cada mensaje se anota una sola vez mientras siga en pantalla
    void guardar(StringBuilder sb) {
        if (sb == null || sb.length() == 0) return;
        String[] partes = sb.toString().split("\u0001", 2);
        if (partes.length < 2 || partes[1].trim().isEmpty()) return;
        String quien = partes[0], m = partes[1].trim(), clave = m.toLowerCase();
        String yo = getSharedPreferences("p", 0).getString("yo", "").toLowerCase();
        if (!yo.isEmpty() && distancia(quien.toLowerCase(), yo) <= Math.max(2, yo.length() / 4)) return;
        clave = quien.toLowerCase() + "\u0001" + clave;
        if (clave.contains("se ha unido") || clave.contains("ha salido")
            || clave.contains("joined the game") || clave.contains("left the game")) return;
        long ahora = System.currentTimeMillis();
        vistos.values().removeIf(v -> ahora - v > 15000);
        for (String k : vistos.keySet())
            if (distancia(k.split("\u0001")[0], clave.split("\u0001")[0]) <= 2
                    && distancia(k.split("\u0001", 2)[1], clave.split("\u0001", 2)[1]) <= (m.length() < 4 ? 0 : Math.max(1, m.length() / 6))) {
                vistos.put(k, ahora);
                return;
            }
        vistos.put(clave, ahora);
        if (!silencio) voz.decir(quien, m);
    }

    static int distancia(String a, String b) {
        int[] d = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) d[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            int diag = d[0];
            d[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int arriba = d[j];
                d[j] = Math.min(Math.min(d[j] + 1, d[j - 1] + 1),
                    diag + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
                diag = arriba;
            }
        }
        return d[b.length()];
    }

    @Override
    public void onDestroy() {
        h.removeCallbacksAndMessages(null);
        if (boton != null) getSystemService(android.view.WindowManager.class).removeView(boton);
        boton = null;
        if (voz != null) voz.cerrar();
        if (pantalla != null) pantalla.release();
        if (proyeccion != null) {
            MediaProjection p = proyeccion;
            proyeccion = null;
            p.stop();
        }
        super.onDestroy();
    }
}
