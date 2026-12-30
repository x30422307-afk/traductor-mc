package com.xander.traductor;

import android.app.Activity;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;
import android.widget.*;

public class MainActivity extends Activity {
    static boolean visible;
    TextView texto;
    EditText clave;
    EditText yo;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout caja = new LinearLayout(this);
        caja.setOrientation(LinearLayout.VERTICAL);
        caja.setPadding(40, 80, 40, 40);
        Button empezar = new Button(this);
        empezar.setText("Empezar");
        empezar.setOnClickListener(v -> {
            if (!android.provider.Settings.canDrawOverlays(this)) {
                startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    android.net.Uri.parse("package:" + getPackageName())));
                return;
            }
            startActivityForResult(
                getSystemService(MediaProjectionManager.class).createScreenCaptureIntent(), 1);
        });
        Button parar = new Button(this);
        parar.setText("Parar");
        parar.setOnClickListener(v -> stopService(new Intent(this, Lector.class)));
        texto = new TextView(this);
        texto.setTextSize(18);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(texto);
        caja.addView(empezar);
        caja.addView(parar);
        caja.addView(scroll);
        clave = new EditText(this);
        clave.setHint("Clave de Groq");
        clave.setSingleLine();
        clave.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        clave.setText(getSharedPreferences("p", 0).getString("clave", ""));
        caja.addView(clave, 0);
        yo = new EditText(this);
        yo.setHint("Mi nombre en Minecraft");
        yo.setSingleLine();
        yo.setText(getSharedPreferences("p", 0).getString("yo", ""));
        caja.addView(yo, 1);
        setContentView(caja);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (res == RESULT_OK)
            startForegroundService(new Intent(this, Lector.class).putExtra("res", res).putExtra("data", data));
    }

    @Override
    protected void onResume() {
        super.onResume();
        visible = true;
        texto.setText("MENSAJES:\n" + Lector.mensajes + "\nÚLTIMA LECTURA:\n" + Lector.crudo);
    }

    @Override
    protected void onPause() {
        super.onPause();
        visible = false;
        getSharedPreferences("p", 0).edit().putString("yo", yo.getText().toString().trim()).apply();
        getSharedPreferences("p", 0).edit().putString("clave", clave.getText().toString().trim()).apply();
    }
}
