
package com.scanner.velas;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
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
    private static final int REQ_MEDIA_PROJECTION = 1001;
    private static final int REQ_NOTIF = 1002;
    private MediaProjectionManager mpm;
    private TextView txtStatus;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        mpm = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(Color.parseColor("#0E131A"));
        root.setPadding(60, 60, 60, 60);

        TextView titulo = new TextView(this);
        titulo.setText("SCANNER PRO");
        titulo.setTextColor(Color.parseColor("#00E676"));
        titulo.setTextSize(26);
        titulo.setTypeface(null, Typeface.BOLD);
        titulo.setGravity(Gravity.CENTER);

        TextView sub = new TextView(this);
        sub.setText("Análise de Tendência, Suporte/Resistência e Retração");
        sub.setTextColor(Color.parseColor("#90A4AE"));
        sub.setTextSize(13);
        sub.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        subLp.setMargins(0, 12, 0, 50);
        sub.setLayoutParams(subLp);

        GradientDrawable btnBg = new GradientDrawable();
        btnBg.setColor(Color.parseColor("#00E676"));
        btnBg.setCornerRadius(24);

        Button btnIniciar = new Button(this);
        btnIniciar.setText("INICIAR PAINEL FLUTUANTE");
        btnIniciar.setTextColor(Color.BLACK);
        btnIniciar.setTextSize(15);
        btnIniciar.setTypeface(null, Typeface.BOLD);
        btnIniciar.setBackground(btnBg);
        btnIniciar.setPadding(40, 30, 40, 30);
        btnIniciar.setOnClickListener(v -> verificarPermissoesEIniciar());

        txtStatus = new TextView(this);
        txtStatus.setText("Toque no botão acima para ativar a sobreposição e leitura da tela.");
        txtStatus.setTextColor(Color.parseColor("#CFD8DC"));
        txtStatus.setTextSize(12);
        txtStatus.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        stLp.setMargins(0, 36, 0, 0);
        txtStatus.setLayoutParams(stLp);

        root.addView(titulo);
        root.addView(sub);
        root.addView(btnIniciar);
        root.addView(txtStatus);

        setContentView(root);
        pedirPermissaoNotificacao();
    }

    private void pedirPermissaoNotificacao() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
            }
        }
    }

    private void verificarPermissoesEIniciar() {
        if (!Settings.canDrawOverlays(this)) {
            txtStatus.setText("Ative 'Aparecer sobre outros apps' e volte aqui.");
            Toast.makeText(this, "Ative a permissão de sobreposição para o Scanner", Toast.LENGTH_LONG).show();
            Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(intent);
            return;
        }
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_MEDIA_PROJECTION);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_MEDIA_PROJECTION) {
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
                txtStatus.setText("Permissão de gravação de tela recusada. Tente novamente.");
            }
        }
    }
}
