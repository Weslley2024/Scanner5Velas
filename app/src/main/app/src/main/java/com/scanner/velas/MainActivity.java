package com.scanner.velas;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {
    private static final int REQ_OVERLAY = 1001;
    private static final int REQ_CAPTURE = 1002;
    private TextView txtStatus;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(Color.parseColor("#0B0F15"));
        root.setPadding(60, 60, 60, 60);

        TextView titulo = new TextView(this);
        titulo.setText("SCANNER PRO • VELAS");
        titulo.setTextColor(Color.parseColor("#00E676"));
        titulo.setTextSize(22);
        titulo.setTypeface(null, Typeface.BOLD);
        titulo.setGravity(Gravity.CENTER);

        txtStatus = new TextView(this);
        txtStatus.setText("Toque no botão abaixo para liberar a sobreposição e iniciar a leitura do gráfico.");
        txtStatus.setTextColor(Color.parseColor("#90A4AE"));
        txtStatus.setTextSize(14);
        txtStatus.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        stLp.setMargins(0, 30, 0, 50);
        txtStatus.setLayoutParams(stLp);

        Button btnIniciar = new Button(this);
        btnIniciar.setText("INICIAR PAINEL FLUTUANTE");
        btnIniciar.setTextColor(Color.BLACK);
        btnIniciar.setTextSize(15);
        btnIniciar.setTypeface(null, Typeface.BOLD);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#00E676"));
        bg.setCornerRadius(24);
        btnIniciar.setBackground(bg);
        btnIniciar.setPadding(40, 35, 40, 35);

        btnIniciar.setOnClickListener(v -> verificarPermissoesEIniciar());

        root.addView(titulo);
        root.addView(txtStatus);
        root.addView(btnIniciar);
        setContentView(root);
    }

    private void verificarPermissoesEIniciar() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            txtStatus.setText("Ative 'Sobrepor a outros apps' e volte aqui para tocar em Iniciar.");
            Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivityForResult(intent, REQ_OVERLAY);
            return;
        }
        MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        if (mpm != null) {
            startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_OVERLAY) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && Settings.canDrawOverlays(this)) {
                txtStatus.setText("Permissão liberada! Agora toque em INICIAR PAINEL FLUTUANTE.");
            } else {
                Toast.makeText(this, "Permissão de sobreposição necessária.", Toast.LENGTH_SHORT).show();
            }
        } else if (requestCode == REQ_CAPTURE) {
            if (resultCode == RESULT_OK && data != null) {
                Intent serviceIntent = new Intent(this, ScannerService.class);
                serviceIntent.putExtra("RESULT_CODE", resultCode);
                serviceIntent.putExtra("DATA", data);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(serviceIntent);
                } else {
                    startService(serviceIntent);
                }
                moveTaskToBack(true);
            } else {
                Toast.makeText(this, "Captura de tela cancelada.", Toast.LENGTH_SHORT).show();
            }
        }
    }
}
