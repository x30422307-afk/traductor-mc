package com.xander.traductor;

import android.content.Context;
import android.media.MediaPlayer;
import android.os.Handler;
import android.speech.tts.TextToSpeech;
import java.io.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import okhttp3.*;
import okio.ByteString;
import org.json.*;

class Voz {
    static final String TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4";
    final Context c;
    final Handler h;
    final OkHttpClient http = new OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build();
    final ExecutorService cola = Executors.newSingleThreadExecutor();
    final TextToSpeech respaldo;

    Voz(Context c, Handler h) {
        this.c = c;
        this.h = h;
        respaldo = new TextToSpeech(c, s -> {});
    }

    volatile int turno;

    void callar() {
        turno++;
        respaldo.stop();
    }

    void decir(String quien, String en) {
        final int n = turno;
        cola.execute(() -> {
            if (n != turno) return;
            String es;
            try {
                es = traducir(en);
            } catch (Exception e) {
                anotar("• " + quien + ": " + en + "\n  ERROR al traducir: " + e.getMessage());
                return;
            }
            if (es.replaceAll("[^A-Za-z]", "").equalsIgnoreCase("NADA")) return;
            if (n != turno) return;
            anotar("• " + quien + ": " + en + "\n  → " + es);
            String nombre = quien.replaceAll("[0-9_]+", " ").trim();
            es = (nombre.isEmpty() ? quien : nombre) + " dice: " + es;
            final String frase = es;
            try {
                byte[] audio = dalia(frase);
                if (n != turno) return;
                reproducir(audio);
            } catch (Exception e) {
                anotar("  ERROR Dalia: " + e.getMessage());
                if (n != turno) return;
                respaldo.setLanguage(new Locale("es", "MX"));
                respaldo.speak(frase, TextToSpeech.QUEUE_ADD, null, "r");
            }
        });
    }

    void anotar(String s) {
        h.post(() -> Lector.mensajes += s + "\n");
    }

    static final String[] MODELOS = {"openai/gpt-oss-120b", "openai/gpt-oss-20b", "qwen/qwen3.8-27b"};
    final com.google.mlkit.nl.translate.Translator local = com.google.mlkit.nl.translate.Translation.getClient(
        new com.google.mlkit.nl.translate.TranslatorOptions.Builder()
            .setSourceLanguage("en").setTargetLanguage("es").build());
    final com.google.android.gms.tasks.Task<Void> descarga = local.downloadModelIfNeeded();

    String traducir(String en) throws Exception {
        String error = "";
        for (String modelo : MODELOS) {
            try {
                return groq(modelo, en);
            } catch (Exception e) {
                error = e.getMessage();
            }
        }
        anotar("  (traductor del celular, Groq: " + error + ")");
        com.google.android.gms.tasks.Tasks.await(local.downloadModelIfNeeded(), 20, TimeUnit.SECONDS);
        return com.google.android.gms.tasks.Tasks.await(local.translate(en), 10, TimeUnit.SECONDS);
    }

    String groq(String modelo, String en) throws Exception {
        JSONObject cuerpo = new JSONObject()
            .put("model", modelo)
            .put("messages", new JSONArray()
                .put(new JSONObject().put("role", "system").put("content",
                    "Traduce al español latino este mensaje del chat de Minecraft. Viene de leer la pantalla: "
                    + "corrige letras mal leídas (ej. pup = pvp). No cambies nombres de juegos ni de jugadores. Responde solo con la traducción, sin preguntar ni comentar. Si el mensaje no está en inglés (la jerga de juegos cuenta como inglés) o no se entiende, responde solo NADA."))
                .put(new JSONObject().put("role", "user").put("content", en)));
        if (modelo.startsWith("openai/")) cuerpo.put("reasoning_effort", "low");
        Request r = new Request.Builder()
            .url("https://api.groq.com/openai/v1/chat/completions")
            .header("Authorization", "Bearer " + c.getSharedPreferences("p", 0).getString("clave", ""))
            .post(RequestBody.create(cuerpo.toString(), MediaType.parse("application/json")))
            .build();
        try (Response res = http.newCall(r).execute()) {
            if (!res.isSuccessful()) throw new IOException("código " + res.code());
            return new JSONObject(res.body().string()).getJSONArray("choices")
                .getJSONObject(0).getJSONObject("message").getString("content").replaceAll("(?s)<think>.*?</think>", "").trim();
        }
    }

    byte[] dalia(String texto) throws Exception {
        String errores = "";
        for (int modo : new int[]{0, 0, 1, 2}) {
            try {
                return pedir(modo, texto);
            } catch (Exception e) {
                errores += " [" + modo + "] " + e.getMessage();
            }
        }
        throw new IOException(errores);
    }

    byte[] pedir(int modo, String texto) throws Exception {
        long t = System.currentTimeMillis() / 1000 + 11644473600L;
        t = (t - t % 300) * 10000000L;
        StringBuilder gec = new StringBuilder();
        for (byte b : MessageDigest.getInstance("SHA-256").digest((t + TOKEN).getBytes("UTF-8")))
            gec.append(String.format("%02X", b));
        String clave = "Ocp-Apim-Subscription-Key=" + TOKEN + "&";
        String extra = modo == 0 ? clave : modo == 1 ? "" : "TrustedClientToken=" + TOKEN + "&" + clave;
        Request.Builder pedido = new Request.Builder()
            .url("wss://api.msedgeservices.com/tts/cognitiveservices/websocket/v1?" + extra
                + "ConnectionId=" + id() + "&Sec-MS-GEC=" + gec + "&Sec-MS-GEC-Version=1-143.0.3650.75")
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                + "(KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36 Edg/143.0.0.0");
        if (modo == 1) pedido.header("Ocp-Apim-Subscription-Key", TOKEN);
        if (modo != 1)
            pedido.header("Origin", "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold")
                .header("Cookie", "muid=" + id().toUpperCase() + ";");
        Request r = pedido.build();
        String config = "Content-Type:application/json; charset=utf-8\r\nPath:speech.config\r\n\r\n"
            + "{\"context\":{\"synthesis\":{\"audio\":{\"outputFormat\":\"audio-24khz-48kbitrate-mono-mp3\"}}}}";
        String limpio = texto.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        String ssml = "X-RequestId:" + id() + "\r\nContent-Type:application/ssml+xml\r\nPath:ssml\r\n\r\n"
            + "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='es-MX'>"
            + "<voice name='es-MX-DaliaNeural'>" + limpio + "</voice></speak>";
        ByteArrayOutputStream audio = new ByteArrayOutputStream();
        CompletableFuture<byte[]> fin = new CompletableFuture<>();
        WebSocket ws = http.newWebSocket(r, new WebSocketListener() {
            @Override
            public void onOpen(WebSocket w, Response res) {
                w.send(config);
                w.send(ssml);
            }
            @Override
            public void onMessage(WebSocket w, ByteString m) {
                if (m.size() < 2) return;
                int cab = ((m.getByte(0) & 255) << 8) | (m.getByte(1) & 255);
                if (m.size() > cab + 2 && m.substring(2, cab + 2).utf8().contains("Path:audio")) {
                    byte[] d = m.substring(cab + 2).toByteArray();
                    audio.write(d, 0, d.length);
                }
            }
            @Override
            public void onMessage(WebSocket w, String m) {
                if (m.contains("Path:turn.end")) fin.complete(audio.toByteArray());
            }
            @Override
            public void onFailure(WebSocket w, Throwable e, Response res) {
                fin.completeExceptionally(new IOException(res != null ? "código " + res.code() : e.getMessage()));
            }
            @Override
            public void onClosing(WebSocket w, int code, String why) {
                fin.completeExceptionally(new IOException("cerrado " + code));
            }
        });
        try {
            byte[] mp3 = fin.get(15, TimeUnit.SECONDS);
            if (mp3.length == 0) throw new IOException("sin audio");
            return mp3;
        } finally {
            ws.cancel();
        }
    }

    static String id() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    void reproducir(byte[] mp3) throws Exception {
        File f = new File(c.getCacheDir(), "voz.mp3");
        try (FileOutputStream o = new FileOutputStream(f)) {
            o.write(mp3);
        }
        MediaPlayer p = new MediaPlayer();
        try {
            CountDownLatch listo = new CountDownLatch(1);
            p.setDataSource(f.getPath());
            p.setOnCompletionListener(x -> listo.countDown());
            p.prepare();
            p.start();
            int n = turno;
            for (int i = 0; i < 300 && n == turno && !listo.await(100, TimeUnit.MILLISECONDS); i++) { }
        } finally {
            p.release();
        }
    }

    void cerrar() {
        cola.shutdownNow();
        respaldo.shutdown();
    }
}
