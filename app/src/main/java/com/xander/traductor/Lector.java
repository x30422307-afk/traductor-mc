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
        ajustar();
        h.postDelayed(this::leer, 1000);
        return START_NOT_STICKY;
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
        if (img == null || MainActivity.visible) {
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
            if (k.split("\u0001")[0].equals(clave.split("\u0001")[0])
                    && distancia(k, clave) <= (m.length() < 4 ? 0 : Math.max(1, m.length() / 6))) {
                vistos.put(k, ahora);
                return;
            }
        vistos.put(clave, ahora);
        voz.decir(quien, m);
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
