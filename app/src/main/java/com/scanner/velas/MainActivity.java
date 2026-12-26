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
import android.text.InputType;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {
    private static final int REQ_MEDIA_PROJECTION = 1001;
    private static final int REQ_NOTIF = 1002;

    // Estes nomes precisam ser iguais aos usados no ScannerService.
    private static final String PREFS_CONFIG = "kestrel_config";
    private static final String PREF_GEMINI_KEY = "gemini_api_key";

    private MediaProjectionManager mpm;
    private TextView txtStatus;
    private EditText edtGeminiKey;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        mpm = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setBackgroundColor(Color.parseColor("#0E131A"));
        root.setPadding(32, 36, 32, 36);

        TextView titulo = new TextView(this);
        titulo.setText("SCANNER PRO");
        titulo.setTextColor(Color.parseColor("#00E676"));
        titulo.setTextSize(26);
        titulo.setTypeface(null, Typeface.BOLD);
        titulo.setGravity(Gravity.CENTER);

        TextView sub = new TextView(this);
        sub.setText("Análise de tendência, suporte/resistência e retração");
        sub.setTextColor(Color.parseColor("#90A4AE"));
        sub.setTextSize(13);
        sub.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.setMargins(0, 12, 0, 28);
        root.addView(titulo);
        root.addView(sub, subLp);

        TextView lblKey = new TextView(this);
        lblKey.setText("CHAVE DA API GEMINI");
        lblKey.setTextColor(Color.WHITE);
        lblKey.setTextSize(13);
        lblKey.setTypeface(null, Typeface.BOLD);
        root.addView(lblKey);

        edtGeminiKey = new EditText(this);
        edtGeminiKey.setSingleLine(true);
        edtGeminiKey.setTextColor(Color.WHITE);
        edtGeminiKey.setHintTextColor(Color.parseColor("#90A4AE"));
        edtGeminiKey.setHint("Cole sua chave Gemini aqui");
        edtGeminiKey.setTextSize(14);
        edtGeminiKey.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        edtGeminiKey.setPadding(16, 12, 16, 12);
        edtGeminiKey.setBackground(fundo("#182330", 14, "#344454", 1));
        LinearLayout.LayoutParams keyLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        keyLp.setMargins(0, 8, 0, 10);
        root.addView(edtGeminiKey, keyLp);

        boolean chaveSalva = !getChaveSalva().isEmpty();
        TextView dica = new TextView(this);
        dica.setText(chaveSalva
                ? "Já existe uma chave salva. Digite outra somente se quiser substituí-la."
                : "Nenhuma chave salva. Cadastre a chave para habilitar a análise pela IA.");
        dica.setTextColor(Color.parseColor("#90A4AE"));
        dica.setTextSize(11);
        root.addView(dica);

        Button btnSalvar = criarBotao("SALVAR CHAVE GEMINI", "#1565C0", Color.WHITE);
        LinearLayout.LayoutParams salvarLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        salvarLp.setMargins(0, 16, 0, 10);
        root.addView(btnSalvar, salvarLp);
        btnSalvar.setOnClickListener(v -> salvarChaveGemini());

        Button btnIniciar = criarBotao("INICIAR PAINEL FLUTUANTE", "#00E676", Color.BLACK);
        LinearLayout.LayoutParams iniciarLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        iniciarLp.setMargins(0, 8, 0, 0);
        root.addView(btnIniciar, iniciarLp);
        btnIniciar.setOnClickListener(v -> verificarPermissoesEIniciar());

        txtStatus = new TextView(this);
        txtStatus.setText("Salve sua chave Gemini e toque em iniciar para abrir o painel.");
        txtStatus.setTextColor(Color.parseColor("#CFD8DC"));
        txtStatus.setTextSize(12);
        txtStatus.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stLp.setMargins(0, 28, 0, 0);
        root.addView(txtStatus, stLp);

        setContentView(root);
        pedirPermissaoNotificacao();
    }

    private String getChaveSalva() {
        return getSharedPreferences(PREFS_CONFIG, MODE_PRIVATE)
                .getString(PREF_GEMINI_KEY, "");
    }

    private void salvarChaveGemini() {
        String chave = edtGeminiKey.getText().toString().trim();
        if (chave.isEmpty()) {
            Toast.makeText(this, "Cole a chave Gemini antes de salvar.", Toast.LENGTH_LONG).show();
            return;
        }

        boolean salva = getSharedPreferences(PREFS_CONFIG, MODE_PRIVATE)
                .edit()
                .putString(PREF_GEMINI_KEY, chave)
                .commit();

        if (salva) {
            edtGeminiKey.setText("");
            edtGeminiKey.setHint("Chave salva. Cole outra para substituir.");
            txtStatus.setText("Chave Gemini salva neste aparelho.");
            Toast.makeText(this, "Chave Gemini salva com sucesso.", Toast.LENGTH_LONG).show();
        } else {
            Toast.makeText(this, "Não foi possível salvar a chave.", Toast.LENGTH_LONG).show();
        }
    }

    private void pedirPermissaoNotificacao() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
            }
        }
    }

    private void verificarPermissoesEIniciar() {
        if (getChaveSalva().isEmpty()) {
            txtStatus.setText("Cadastre primeiro sua chave da API Gemini.");
            Toast.makeText(this, "Salve a chave Gemini antes de iniciar.", Toast.LENGTH_LONG).show();
            return;
        }

        if (!Settings.canDrawOverlays(this)) {
            txtStatus.setText("Ative 'Aparecer sobre outros apps' e volte aqui.");
            Toast.makeText(this, "Ative a permissão de sobreposição para o Scanner",
                    Toast.LENGTH_LONG).show();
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

    private Button criarBotao(String texto, String corFundo, int corTexto) {
        Button botao = new Button(this);
        botao.setText(texto);
        botao.setTextColor(corTexto);
        botao.setTextSize(14);
        botao.setTypeface(null, Typeface.BOLD);
        botao.setAllCaps(false);
        botao.setBackground(fundo(corFundo, 18, null, 0));
        botao.setPadding(20, 18, 20, 18);
        return botao;
    }

    private GradientDrawable fundo(String cor, int raio, String borda, int largura) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(cor));
        gd.setCornerRadius(raio);
        if (borda != null && largura > 0) {
            gd.setStroke(largura, Color.parseColor(borda));
        }
        return gd;
    }
}
