package com.scanner.velas;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.util.Base64;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

public class ScannerService extends Service {

    private static final String GEMINI_API_KEY = "AQ.Ab8RN6K5ITwk_JZPgN4HdzU9qyALGMRKH-6eBMONKM_irkdP0g";
    private static final String CHANNEL_ID = "kestrel_scanner_channel";

    private WindowManager windowManager;
    private LinearLayout rootView;
    private LinearLayout corpoExpansivel;
    private WindowManager.LayoutParams windowParams;

    private MediaProjection mediaProjection;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private HandlerThread captureThread;
    private Handler captureHandler;
    private Handler mainHandler;

    private int screenWidth = 1080;
    private int screenHeight = 2400;
    private int screenDensity = 420;

    // UI Elements
    private TextView txtPlacar;
    private Button btnModoPlacar;
    private Button btnMinimizar;
    private Button btnMercado;
    private TextView txtSubModo;
    private TextView txtStatusPrincipal;
    private TextView txtSubStatus;
    private TextView txtPorcentagemForca;
    private ProgressBar barraForca;
    private TextView txtRelogio;
    private TextView txtInfoIA;
    private TextView txtTrendVal;
    private TextView txtVelaAtualVal;
    private TextView txtEstrategiaVal;
    private TextView txtQualidadeVal;
    private Button btnAuto;
    private Button btn10s;
    private Button btnM1;
    private Button btnM5;

    // Estados operacionais
    private int wins = 0;
    private int losses = 0;
    private boolean placarAutomatico = false; // Manual por padrao conforme solicitado
    private boolean painelMinimizado = false;
    private boolean escaneandoAuto = true;
    private boolean mercadoAberto = false; // false = OTC, true = ABERTO
    private String timeframeAtual = "10s"; // "10s", "M1", "M5"

    // Controle de tempo e sinais
    private long ultimoSinalTimestamp = 0;
    private long sinalAtivoAte = 0;
    private String sinalAtivoTexto = "";
    private String sinalAtivoDetalhe = "";
    private int sinalAtivoCor = Color.WHITE;

    // Cache IA
    private long ultimaChamadaIA = 0;
    private String iaDirecaoCache = "NEUTRO";
    private String iaMotivoCache = "Varredura Micro-Tendencia";
    private int iaConfiancaCache = 0;
    private boolean iaEmExecucao = false;

    // Monitoramento de operacao para modo AUTO opcional
    private boolean operacaoAtiva = false;
    private String direcaoOperacao = "";
    private float precoEntradaY = 0f;
    private long fimOperacaoTimestamp = 0;

    // Estrutura de Vela
    private static class VelaInfo {
        int xCentro;
        int topoPavio;
        int basePavio;
        int topoCorpo;
        int baseCorpo;
        boolean verde;
        float forcaCorpo;
        float pavioSuperiorPct;
        float pavioInferiorPct;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        mainHandler = new Handler(Looper.getMainLooper());
        captureThread = new HandlerThread("KestrelCaptureThread");
        captureThread.start();
        captureHandler = new Handler(captureThread.getLooper());

        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        DisplayMetrics metrics = new DisplayMetrics();
        if (windowManager != null) {
            windowManager.getDefaultDisplay().getRealMetrics(metrics);
            if (metrics.widthPixels > 0 && metrics.heightPixels > 0) {
                screenWidth = metrics.widthPixels;
                screenHeight = metrics.heightPixels;
                screenDensity = metrics.densityDpi;
            }
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        iniciarNotificacao();

        if (rootView == null) {
            construirPainelFlutuante();
            iniciarLoopRelogioEScan();
        }

        if (intent != null && mediaProjection == null) {
            int resultCode = intent.getIntExtra("RESULT_CODE", intent.getIntExtra("resultCode", -1));
            Intent data = intent.getParcelableExtra("DATA");
            if (data == null) data = intent.getParcelableExtra("DATA_INTENT");
            if (data == null) data = intent.getParcelableExtra("data");

            if (resultCode == android.app.Activity.RESULT_OK && data != null) {
                try {
                    MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
                    if (mpm != null) {
                        mediaProjection = mpm.getMediaProjection(resultCode, data);
                        configurarCapturaTela();
                    }
                } catch (Exception e) {
                    atualizarVisorErro("Erro MediaProjection: " + e.getMessage());
                }
            }
        }

        return START_STICKY;
    }

    private void iniciarNotificacao() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    "Kestrel Pocket IA Scanner",
                    NotificationManager.IMPORTANCE_LOW
            );
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) {
                manager.createNotificationChannel(channel);
            }
        }

        Notification.Builder builder = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);

        Notification notif = builder
                .setContentTitle("Kestrel Pocket IA Ativo")
                .setContentText("Varredura de micro-tendencia em tempo real")
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .build();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(1, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(1, notif);
        }
    }

    private void configurarCapturaTela() {
        if (mediaProjection == null) return;
        try {
            mediaProjection.registerCallback(new MediaProjection.Callback() {
                @Override
                public void onStop() {
                    super.onStop();
                    liberarCaptura();
                }
            }, captureHandler);

            imageReader = ImageReader.newInstance(screenWidth, screenHeight, PixelFormat.RGBA_8888, 2);
            virtualDisplay = mediaProjection.createVirtualDisplay(
                    "KestrelPocketCapture",
                    screenWidth,
                    screenHeight,
                    screenDensity,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    imageReader.getSurface(),
                    null,
                    captureHandler
            );
        } catch (Exception e) {
            atualizarVisorErro("Falha VirtualDisplay: " + e.getMessage());
        }
    }

    private void liberarCaptura() {
        try {
            if (virtualDisplay != null) {
                virtualDisplay.release();
                virtualDisplay = null;
            }
            if (imageReader != null) {
                imageReader.close();
                imageReader = null;
            }
            if (mediaProjection != null) {
                mediaProjection.stop();
                mediaProjection = null;
            }
        } catch (Exception ignored) {
        }
    }

    private void atualizarVisorErro(final String msg) {
        mainHandler.post(() -> {
            if (txtStatusPrincipal != null) {
                txtStatusPrincipal.setText("SEM CAPTURA");
                txtStatusPrincipal.setTextColor(Color.parseColor("#FFB300"));
                txtSubStatus.setText(msg);
            }
        });
    }

    private GradientDrawable criarFundo(String hexCor, int raio, String hexBorda, int larguraBorda) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(hexCor));
        gd.setCornerRadius(raio);
        if (hexBorda != null && larguraBorda > 0) {
            gd.setStroke(larguraBorda, Color.parseColor(hexBorda));
        }
        return gd;
    }

    private void construirPainelFlutuante() {
        int layoutFlag = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        windowParams = new WindowManager.LayoutParams(
                760,
                WindowManager.LayoutParams.WRAP_CONTENT,
                layoutFlag,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
        );
        windowParams.gravity = Gravity.TOP | Gravity.START;
        windowParams.x = 24;
        windowParams.y = 220;

        rootView = new LinearLayout(this);
        rootView.setOrientation(LinearLayout.VERTICAL);
        rootView.setBackground(criarFundo("#E80B1018", 22, "#263244", 2));
        rootView.setPadding(16, 14, 16, 14);

        // --- BARRA SUPERIOR ARRASTAVEL (PLACAR + CONTROLES + MINIMIZAR + FECHAR) ---
        LinearLayout barraPlacar = new LinearLayout(this);
        barraPlacar.setOrientation(LinearLayout.HORIZONTAL);
        barraPlacar.setGravity(Gravity.CENTER_VERTICAL);
        barraPlacar.setBackground(criarFundo("#131B26", 14, "#1E293B", 2));
        barraPlacar.setPadding(12, 8, 12, 8);

        txtPlacar = new TextView(this);
        txtPlacar.setText("WIN: 0 LOSS: 0");
        txtPlacar.setTextColor(Color.parseColor("#00E676"));
        txtPlacar.setTextSize(11f);
        txtPlacar.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams lpPlacar = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f);
        barraPlacar.addView(txtPlacar, lpPlacar);

        btnModoPlacar = criarBotaoPequeno("MANUAL", "#1E293B", "#38BDF8");
        btnModoPlacar.setOnClickListener(v -> {
            placarAutomatico = !placarAutomatico;
            btnModoPlacar.setText(placarAutomatico ? "AUTO" : "MANUAL");
            btnModoPlacar.setTextColor(placarAutomatico ? Color.parseColor("#00E676") : Color.parseColor("#38BDF8"));
        });
        barraPlacar.addView(btnModoPlacar);

        Button btnAddWin = criarBotaoPequeno("+WIN", "#0F3D24", "#00E676");
        btnAddWin.setOnClickListener(v -> {
            wins++;
            atualizarTextoPlacar();
        });
        barraPlacar.addView(btnAddWin);

        Button btnAddLoss = criarBotaoPequeno("+LOSS", "#3F1219", "#FF5252");
        btnAddLoss.setOnClickListener(v -> {
            losses++;
            atualizarTextoPlacar();
        });
        barraPlacar.addView(btnAddLoss);

        Button btnZerar = criarBotaoPequeno("ZERA", "#1E293B", "#CBD5E1");
        btnZerar.setOnClickListener(v -> {
            wins = 0;
            losses = 0;
            operacaoAtiva = false;
            atualizarTextoPlacar();
        });
        barraPlacar.addView(btnZerar);

        rootView.addView(barraPlacar);

        // --- CABECALHO DE ARRASTO + MERCADO + MINIMIZAR (-) + FECHAR (X) ---
        LinearLayout cabecalho = new LinearLayout(this);
        cabecalho.setOrientation(LinearLayout.HORIZONTAL);
        cabecalho.setGravity(Gravity.CENTER_VERTICAL);
        cabecalho.setPadding(4, 10, 4, 8);

        TextView txtTitulo = new TextView(this);
        txtTitulo.setText(":: KESTREL POCKET IA");
        txtTitulo.setTextColor(Color.WHITE);
        txtTitulo.setTextSize(12f);
        txtTitulo.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams lpTit = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f);
        cabecalho.addView(txtTitulo, lpTit);

        btnMercado = criarBotaoPequeno("OTC", "#0C4A6E", "#38BDF8");
        btnMercado.setOnClickListener(v -> {
            mercadoAberto = !mercadoAberto;
            btnMercado.setText(mercadoAberto ? "ABERTO" : "OTC");
            btnMercado.setBackground(criarFundo(mercadoAberto ? "#14532D" : "#0C4A6E", 10, mercadoAberto ? "#22C55E" : "#38BDF8", 1));
            btnMercado.setTextColor(mercadoAberto ? Color.parseColor("#4ADE80") : Color.parseColor("#38BDF8"));
            atualizarSubModo();
        });
        cabecalho.addView(btnMercado);

        btnMinimizar = criarBotaoPequeno(" - ", "#1E293B", "#FACC15");
        btnMinimizar.setOnClickListener(v -> alternarMinimizar());
        cabecalho.addView(btnMinimizar);

        Button btnFechar = criarBotaoPequeno(" X ", "#450A0A", "#FF5252");
        btnFechar.setOnClickListener(v -> {
            escaneandoAuto = false;
            liberarCaptura();
            if (rootView != null && windowManager != null) {
                windowManager.removeView(rootView);
                rootView = null;
            }
            stopSelf();
        });
        cabecalho.addView(btnFechar);

        rootView.addView(cabecalho);

        // Habilita arrastar o painel livremente pelo cabecalho ou barra de placar
        habilitarArrasto(barraPlacar);
        habilitarArrasto(cabecalho);

        // --- CORPO EXPANSIVEL (OCULTADO AO MINIMIZAR) ---
        corpoExpansivel = new LinearLayout(this);
        corpoExpansivel.setOrientation(LinearLayout.VERTICAL);

        txtSubModo = new TextView(this);
        txtSubModo.setTextColor(Color.parseColor("#38BDF8"));
        txtSubModo.setTextSize(10f);
        txtSubModo.setTypeface(null, Typeface.BOLD);
        txtSubModo.setPadding(6, 2, 6, 8);
        corpoExpansivel.addView(txtSubModo);
        atualizarSubModo();

        // Visor Central de Sinal
        LinearLayout visorSinal = new LinearLayout(this);
        visorSinal.setOrientation(LinearLayout.VERTICAL);
        visorSinal.setGravity(Gravity.CENTER);
        visorSinal.setBackground(criarFundo("#111927", 16, "#1E293B", 2));
        visorSinal.setPadding(14, 18, 14, 18);

        txtStatusPrincipal = new TextView(this);
        txtStatusPrincipal.setText("AGUARDANDO");
        txtStatusPrincipal.setTextColor(Color.WHITE);
        txtStatusPrincipal.setTextSize(21f);
        txtStatusPrincipal.setTypeface(null, Typeface.BOLD);
        txtStatusPrincipal.setGravity(Gravity.CENTER);
        visorSinal.addView(txtStatusPrincipal);

        txtSubStatus = new TextView(this);
        txtSubStatus.setText("Varrendo micro-tendencia e velas atuais...");
        txtSubStatus.setTextColor(Color.parseColor("#94A3B8"));
        txtSubStatus.setTextSize(11f);
        txtSubStatus.setGravity(Gravity.CENTER);
        txtSubStatus.setPadding(0, 6, 0, 0);
        visorSinal.addView(txtSubStatus);

        corpoExpansivel.addView(visorSinal);

        // Linha Forca da Vela / Sinal
        LinearLayout linhaForca = new LinearLayout(this);
        linhaForca.setOrientation(LinearLayout.HORIZONTAL);
        linhaForca.setPadding(4, 12, 4, 4);

        TextView lblForca = new TextView(this);
        lblForca.setText("Forca micro-tendencia / vela");
        lblForca.setTextColor(Color.parseColor("#94A3B8"));
        lblForca.setTextSize(10.5f);
        linhaForca.addView(lblForca, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f));

        txtPorcentagemForca = new TextView(this);
        txtPorcentagemForca.setText("0%");
        txtPorcentagemForca.setTextColor(Color.parseColor("#38BDF8"));
        txtPorcentagemForca.setTextSize(11.5f);
        txtPorcentagemForca.setTypeface(null, Typeface.BOLD);
        linhaForca.addView(txtPorcentagemForca);

        corpoExpansivel.addView(linhaForca);

        barraForca = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        barraForca.setMax(100);
        barraForca.setProgress(0);
        LinearLayout.LayoutParams lpBar = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 12);
        lpBar.setMargins(4, 2, 4, 10);
        corpoExpansivel.addView(barraForca, lpBar);

        // Barra do Relogio em destaque abaixo da forca
        LinearLayout barraRelogio = new LinearLayout(this);
        barraRelogio.setOrientation(LinearLayout.HORIZONTAL);
        barraRelogio.setGravity(Gravity.CENTER_VERTICAL);
        barraRelogio.setBackground(criarFundo("#0C2438", 12, "#0284C7", 2));
        barraRelogio.setPadding(12, 8, 12, 8);

        txtRelogio = new TextView(this);
        txtRelogio.setText("RELOGIO: 00:00:00");
        txtRelogio.setTextColor(Color.parseColor("#38BDF8"));
        txtRelogio.setTextSize(12f);
        txtRelogio.setTypeface(null, Typeface.BOLD);
        barraRelogio.addView(txtRelogio, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f));

        txtInfoIA = new TextView(this);
        txtInfoIA.setText("IA Micro-Tendencia");
        txtInfoIA.setTextColor(Color.parseColor("#7DD3FC"));
        txtInfoIA.setTextSize(10f);
        barraRelogio.addView(txtInfoIA);

        corpoExpansivel.addView(barraRelogio);

        // Grade de 4 Cards Horizontais
        LinearLayout gradeCards = new LinearLayout(this);
        gradeCards.setOrientation(LinearLayout.HORIZONTAL);
        gradeCards.setPadding(0, 10, 0, 10);

        txtTrendVal = adicionarCardDiagnostico(gradeCards, "Micro-Tend", "Neutra");
        txtVelaAtualVal = adicionarCardDiagnostico(gradeCards, "Vela Atual", "--");
        txtEstrategiaVal = adicionarCardDiagnostico(gradeCards, "Leitura", "Varrendo");
        txtQualidadeVal = adicionarCardDiagnostico(gradeCards, "Qualidade", "Media");

        corpoExpansivel.addView(gradeCards);

        // Barra Inferior de Acoes e Timeframes
        LinearLayout barraBotoes = new LinearLayout(this);
        barraBotoes.setOrientation(LinearLayout.HORIZONTAL);
        barraBotoes.setGravity(Gravity.CENTER_VERTICAL);

        Button btnScan = criarBotaoAcao("ESCANEAR", "#0284C7", Color.WHITE);
        btnScan.setOnClickListener(v -> {
            ultimoSinalTimestamp = 0; // Libera leitura imediata ao clicar manualmente
            executarVarreduraCompleta(true);
        });
        barraBotoes.addView(btnScan, new LinearLayout.LayoutParams(0, 68, 1.25f));

        btnAuto = criarBotaoAcao("AUTO: ON", "#065F46", Color.parseColor("#34D399"));
        btnAuto.setOnClickListener(v -> {
            escaneandoAuto = !escaneandoAuto;
            btnAuto.setText(escaneandoAuto ? "AUTO: ON" : "AUTO: OFF");
            btnAuto.setBackground(criarFundo(escaneandoAuto ? "#065F46" : "#1E293B", 12, null, 0));
            btnAuto.setTextColor(escaneandoAuto ? Color.parseColor("#34D399") : Color.parseColor("#94A3B8"));
        });
        LinearLayout.LayoutParams lpAuto = new LinearLayout.LayoutParams(0, 68, 1.15f);
        lpAuto.setMargins(6, 0, 6, 0);
        barraBotoes.addView(btnAuto, lpAuto);

        btn10s = criarBotaoAcao("10s", "#00C853", Color.BLACK);
        btn10s.setOnClickListener(v -> selecionarTimeframe("10s"));
        barraBotoes.addView(btn10s, new LinearLayout.LayoutParams(0, 68, 0.72f));

        btnM1 = criarBotaoAcao("M1", "#1E293B", Color.WHITE);
        btnM1.setOnClickListener(v -> selecionarTimeframe("M1"));
        LinearLayout.LayoutParams lpM1 = new LinearLayout.LayoutParams(0, 68, 0.72f);
        lpM1.setMargins(6, 0, 6, 0);
        barraBotoes.addView(btnM1, lpM1);

        btnM5 = criarBotaoAcao("M5", "#1E293B", Color.WHITE);
        btnM5.setOnClickListener(v -> selecionarTimeframe("M5"));
        barraBotoes.addView(btnM5, new LinearLayout.LayoutParams(0, 68, 0.72f));

        corpoExpansivel.addView(barraBotoes);
        rootView.addView(corpoExpansivel);

        windowManager.addView(rootView, windowParams);
    }

    private void alternarMinimizar() {
        painelMinimizado = !painelMinimizado;
        if (painelMinimizado) {
            corpoExpansivel.setVisibility(View.GONE);
            btnMinimizar.setText(" + ");
            windowParams.width = 580;
        } else {
            corpoExpansivel.setVisibility(View.VISIBLE);
            btnMinimizar.setText(" - ");
            windowParams.width = 760;
        }
        try {
            windowManager.updateViewLayout(rootView, windowParams);
        } catch (Exception ignored) {
        }
    }

    private void habilitarArrasto(View view) {
        view.setOnTouchListener(new View.OnTouchListener() {
            private int initialX;
            private int initialY;
            private float initialTouchX;
            private float initialTouchY;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        initialX = windowParams.x;
                        initialY = windowParams.y;
                        initialTouchX = event.getRawX();
                        initialTouchY = event.getRawY();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        windowParams.x = initialX + (int) (event.getRawX() - initialTouchX);
                        windowParams.y = initialY + (int) (event.getRawY() - initialTouchY);
                        try {
                            windowManager.updateViewLayout(rootView, windowParams);
                        } catch (Exception ignored) {
                        }
                        return true;
                }
                return false;
            }
        });
    }

    private Button criarBotaoPequeno(String texto, String hexBg, String hexTxt) {
        Button b = new Button(this);
        b.setText(texto);
        b.setTextColor(Color.parseColor(hexTxt));
        b.setTextSize(9.5f);
        b.setTypeface(null, Typeface.BOLD);
        b.setBackground(criarFundo(hexBg, 10, "#334155", 1));
        b.setPadding(12, 4, 12, 4);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(44);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        lp.setMargins(5, 0, 0, 0);
        b.setLayoutParams(lp);
        return b;
    }

    private Button criarBotaoAcao(String texto, String hexBg, int corTexto) {
        Button b = new Button(this);
        b.setText(texto);
        b.setTextColor(corTexto);
        b.setTextSize(10f);
        b.setTypeface(null, Typeface.BOLD);
        b.setBackground(criarFundo(hexBg, 12, null, 0));
        b.setPadding(6, 4, 6, 4);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        return b;
    }

    private TextView adicionarCardDiagnostico(LinearLayout parent, String titulo, String valorInicial) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(criarFundo("#111927", 12, "#1E293B", 1));
        card.setPadding(10, 8, 10, 8);

        TextView lbl = new TextView(this);
        lbl.setText(titulo);
        lbl.setTextColor(Color.parseColor("#64748B"));
        lbl.setTextSize(9.5f);
        card.addView(lbl);

        TextView val = new TextView(this);
        val.setText(valorInicial);
        val.setTextColor(Color.WHITE);
        val.setTextSize(10.5f);
        val.setTypeface(null, Typeface.BOLD);
        val.setPadding(0, 3, 0, 0);
        card.addView(val);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f);
        lp.setMargins(3, 0, 3, 0);
        parent.addView(card, lp);
        return val;
    }

    private void selecionarTimeframe(String tf) {
        timeframeAtual = tf;
        ultimoSinalTimestamp = 0;
        sinalAtivoAte = 0;

        btn10s.setBackground(criarFundo(tf.equals("10s") ? "#00C853" : "#1E293B", 12, null, 0));
        btn10s.setTextColor(tf.equals("10s") ? Color.BLACK : Color.WHITE);

        btnM1.setBackground(criarFundo(tf.equals("M1") ? "#00C853" : "#1E293B", 12, null, 0));
        btnM1.setTextColor(tf.equals("M1") ? Color.BLACK : Color.WHITE);

        btnM5.setBackground(criarFundo(tf.equals("M5") ? "#00C853" : "#1E293B", 12, null, 0));
        btnM5.setTextColor(tf.equals("M5") ? Color.BLACK : Color.WHITE);

        atualizarSubModo();
        executarVarreduraCompleta(true);
    }

    private void atualizarSubModo() {
        String merc = mercadoAberto ? "MERCADO ABERTO" : "OTC";
        String expTexto;
        if (timeframeAtual.equals("10s")) {
            expTexto = "10s";
        } else if (timeframeAtual.equals("M1")) {
            expTexto = mercadoAberto ? "2 min (120s)" : "1 min (60s)";
        } else {
            expTexto = "5 min (300s)";
        }
        txtSubModo.setText("MODO: " + timeframeAtual + " " + merc + " | EXP: " + expTexto + " | MICRO-TENDENCIA IA");
    }

    private void atualizarTextoPlacar() {
        txtPlacar.setText("WIN: " + wins + " LOSS: " + losses);
    }

    private void iniciarLoopRelogioEScan() {
        Runnable runnableLoop = new Runnable() {
            @Override
            public void run() {
                if (rootView == null) return;

                String horaAtual = new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date());
                txtRelogio.setText("RELOGIO: " + horaAtual);

                if (escaneandoAuto) {
                    executarVarreduraCompleta(false);
                }

                mainHandler.postDelayed(this, 1000);
            }
        };
        mainHandler.post(runnableLoop);
    }

    private boolean estaDentroDoPainel(int x, int y) {
        if (windowParams == null || rootView == null) return false;
        int w = rootView.getWidth() > 0 ? rootView.getWidth() : windowParams.width;
        int h = rootView.getHeight() > 0 ? rootView.getHeight() : 650;
        int margin = 16;
        return x >= (windowParams.x - margin) && x <= (windowParams.x + w + margin)
                && y >= (windowParams.y - margin) && y <= (windowParams.y + h + margin);
    }

    private Bitmap capturarTelaAtual() {
        if (imageReader == null) return null;
        Image image = null;
        try {
            image = imageReader.acquireLatestImage();
            if (image == null) return null;

            Image.Plane[] planes = image.getPlanes();
            ByteBuffer buffer = planes[0].getBuffer();
            int pixelStride = planes[0].getPixelStride();
            int rowStride = planes[0].getRowStride();
            int rowPadding = rowStride - pixelStride * screenWidth;

            Bitmap bitmap = Bitmap.createBitmap(
                    screenWidth + rowPadding / pixelStride,
                    screenHeight,
                    Bitmap.Config.ARGB_8888
            );
            bitmap.copyPixelsFromBuffer(buffer);
            return Bitmap.createBitmap(bitmap, 0, 0, screenWidth, screenHeight);
        } catch (Exception e) {
            return null;
        } finally {
            if (image != null) {
                image.close();
            }
        }
    }

    private void executarVarreduraCompleta(boolean forcarManual) {
        Bitmap tela = capturarTelaAtual();
        if (tela == null) {
            if (forcarManual) {
                txtSubStatus.setText("Aguardando frame do grafico...");
            }
            return;
        }

        // Foca exclusivamente na janela das VELAS ATUAIS (centro-direita do grafico),
        // ignorando historico antigo da esquerda para nao gerar sinais falsos
        int xInicio = (int) (screenWidth * 0.22f);
        int xFim = (int) (screenWidth * 0.84f);
        int yInicio = (int) (screenHeight * 0.18f);
        int yFim = (int) (screenHeight * 0.68f);

        List<VelaInfo> velasAtuais = extrairVelasAtuais(tela, xInicio, xFim, yInicio, yFim);

        // Mantem apenas as 14 velas mais recentes (micro-tendencia atual)
        if (velasAtuais.size() > 14) {
            velasAtuais = new ArrayList<>(velasAtuais.subList(velasAtuais.size() - 14, velasAtuais.size()));
        }

        if (velasAtuais.size() < 4) {
            tela.recycle();
            return;
        }

        // Verifica resultado automatico apenas se o usuario ativou o modo AUTO no placar
        if (placarAutomatico && operacaoAtiva && System.currentTimeMillis() >= fimOperacaoTimestamp) {
            VelaInfo ultima = velasAtuais.get(velasAtuais.size() - 1);
            float fechamentoY = ultima.verde ? ultima.topoCorpo : ultima.baseCorpo;
            boolean ganhou = direcaoOperacao.equals("COMPRA")
                    ? (fechamentoY < precoEntradaY - 3)
                    : (fechamentoY > precoEntradaY + 3);
            if (ganhou) wins++;
            else losses++;
            operacaoAtiva = false;
            atualizarTextoPlacar();
        }

        // Analise da Micro-Tendencia (sequencia das ultimas velas atuais)
        VelaInfo vAtual = velasAtuais.get(velasAtuais.size() - 1);
        VelaInfo vAnt1 = velasAtuais.get(velasAtuais.size() - 2);
        VelaInfo vAnt2 = velasAtuais.get(velasAtuais.size() - 3);
        VelaInfo vAnt3 = velasAtuais.get(velasAtuais.size() - 4);

        // Regressao linear simples nos centros dos corpos das ultimas 8 velas para medir micro-tendencia
        int nMicro = Math.min(8, velasAtuais.size());
        List<VelaInfo> janelaMicro = velasAtuais.subList(velasAtuais.size() - nMicro, velasAtuais.size());
        float inclinacaoMicro = calcularInclinacaoMicroTendencia(janelaMicro);

        // Suporte e Resistencia forte nas velas atuais visiveis
        int resistenciaTopo = Integer.MAX_VALUE;
        int suporteFundo = Integer.MIN_VALUE;
        for (int i = 0; i < velasAtuais.size() - 1; i++) {
            VelaInfo v = velasAtuais.get(i);
            if (v.topoPavio < resistenciaTopo) resistenciaTopo = v.topoPavio;
            if (v.basePavio > suporteFundo) suporteFundo = v.basePavio;
        }

        int toquesResistencia = 0;
        int toquesSuporte = 0;
        int toleranciaSR = Math.max(10, (int) ((yFim - yInicio) * 0.025f));
        for (int i = 0; i < velasAtuais.size() - 1; i++) {
            VelaInfo v = velasAtuais.get(i);
            if (Math.abs(v.topoPavio - resistenciaTopo) <= toleranciaSR) toquesResistencia++;
            if (Math.abs(v.basePavio - suporteFundo) <= toleranciaSR) toquesSuporte++;
        }

        String microTendencia = "Neutra";
        int corMicro = Color.parseColor("#CBD5E1");
        if (inclinacaoMicro < -1.8f) {
            microTendencia = "Micro Alta";
            corMicro = Color.parseColor("#00E676");
        } else if (inclinacaoMicro > 1.8f) {
            microTendencia = "Micro Baixa";
            corMicro = Color.parseColor("#FF5252");
        }

        int forcaPct = Math.min(99, Math.max(15, (int) (vAtual.forcaCorpo * 100f)));
        barraForca.setProgress(forcaPct);
        txtPorcentagemForca.setText(forcaPct + "%");

        txtTrendVal.setText(microTendencia);
        txtTrendVal.setTextColor(corMicro);

        txtVelaAtualVal.setText(vAtual.verde ? "Alta (Verd)" : "Baixa (Verm)");
        txtVelaAtualVal.setTextColor(vAtual.verde ? Color.parseColor("#00E676") : Color.parseColor("#FF5252"));

        // Chama a IA Gemini em segundo plano a cada 4 segundos para validar a micro-tendencia futura
        long agora = System.currentTimeMillis();
        if (!iaEmExecucao && (agora - ultimaChamadaIA >= 4000 || forcarManual)) {
            ultimaChamadaIA = agora;
            Bitmap recorteIA = Bitmap.createBitmap(tela, xInicio, yInicio, xFim - xInicio, yFim - yInicio);
            consultarIAMicroTendencia(recorteIA, microTendencia, forcaPct, toquesSuporte, toquesResistencia);
        }

        tela.recycle();

        // Se ja ha um sinal confirmado ativo na tela (mantido por 4.5s para dar tempo de clicar), exibe ele
        if (agora < sinalAtivoAte && !sinalAtivoTexto.isEmpty()) {
            txtStatusPrincipal.setText(sinalAtivoTexto);
            txtStatusPrincipal.setTextColor(sinalAtivoCor);
            txtSubStatus.setText(sinalAtivoDetalhe);
            return;
        }

        int segundoAtual = Integer.parseInt(new SimpleDateFormat("ss", Locale.getDefault()).format(new Date()));
        int minutoAtual = Integer.parseInt(new SimpleDateFormat("mm", Locale.getDefault()).format(new Date()));

        boolean iaAprovaCompra = iaDirecaoCache.equals("COMPRA") && iaConfiancaCache >= 72;
        boolean iaAprovaVenda = iaDirecaoCache.equals("VENDA") && iaConfiancaCache >= 72;
        boolean cooldownLivre = (agora - ultimoSinalTimestamp >= 24000) || forcarManual;

        String acao = "AGUARDANDO";
        String detalhe = "Varrendo micro-tendencia (" + iaMotivoCache + ")";
        String estrategiaLabel = "Varrendo";
        String qualidadeLabel = iaConfiancaCache >= 75 ? "Alta" : "Media";
        int corVisor = Color.WHITE;

        if (timeframeAtual.equals("10s")) {
            int segCiclo10 = segundoAtual % 10;
            boolean fluxoAlta3 = vAtual.verde && vAnt1.verde && vAnt2.verde && vAtual.forcaCorpo >= 0.58f;
            boolean fluxoBaixa3 = !vAtual.verde && !vAnt1.verde && !vAnt2.verde && vAtual.forcaCorpo >= 0.58f;

            // Pre-alerta antecipado (segundos 4 a 7 do ciclo de 10s -> 3 a 6s antes da proxima vela)
            if (cooldownLivre && segCiclo10 >= 4 && segCiclo10 <= 7) {
                int faltam = 10 - segCiclo10;
                if (fluxoAlta3 && microTendencia.equals("Micro Alta") && !iaDirecaoCache.equals("VENDA")) {
                    acao = "PREPARE COMPRA";
                    detalhe = "Entre em 00:0" + faltam + " | Micro Alta + IA (" + iaConfiancaCache + "%)";
                    estrategiaLabel = "Pre-10s IA";
                    corVisor = Color.parseColor("#FACC15");
                } else if (fluxoBaixa3 && microTendencia.equals("Micro Baixa") && !iaDirecaoCache.equals("COMPRA")) {
                    acao = "PREPARE VENDA";
                    detalhe = "Entre em 00:0" + faltam + " | Micro Baixa + IA (" + iaConfiancaCache + "%)";
                    estrategiaLabel = "Pre-10s IA";
                    corVisor = Color.parseColor("#FACC15");
                }
            } else if (cooldownLivre && (segCiclo10 >= 8 || segCiclo10 <= 1 || forcarManual)) {
                if (fluxoAlta3 && microTendencia.equals("Micro Alta") && (iaAprovaCompra || forcarManual)) {
                    acao = "COMPRA";
                    detalhe = "Entrada 10s - Micro Alta + IA (" + iaConfiancaCache + "%)";
                    estrategiaLabel = "Fluxo 10s";
                    qualidadeLabel = "Alta";
                    corVisor = Color.parseColor("#00E676");
                    registrarDisparoSinal(acao, detalhe, corVisor, 10000, vAtual.topoCorpo);
                } else if (fluxoBaixa3 && microTendencia.equals("Micro Baixa") && (iaAprovaVenda || forcarManual)) {
                    acao = "VENDA";
                    detalhe = "Entrada 10s - Micro Baixa + IA (" + iaConfiancaCache + "%)";
                    estrategiaLabel = "Fluxo 10s";
                    qualidadeLabel = "Alta";
                    corVisor = Color.parseColor("#FF5252");
                    registrarDisparoSinal(acao, detalhe, corVisor, 10000, vAtual.baseCorpo);
                }
            }
        } else if (timeframeAtual.equals("M1")) {
            long duracaoExp = mercadoAberto ? 120000L : 60000L;
            boolean volatilidadeBaixa = vAtual.pavioSuperiorPct < 0.35f && vAtual.pavioInferiorPct < 0.35f;
            boolean fluxoLimpoAlta = vAtual.verde && vAnt1.verde && vAnt2.verde && volatilidadeBaixa && microTendencia.equals("Micro Alta");
            boolean fluxoLimpoBaixa = !vAtual.verde && !vAnt1.verde && !vAnt2.verde && volatilidadeBaixa && microTendencia.equals("Micro Baixa");

            // 1. Retracao nos primeiros 30s SOMENTE em Suporte/Resistncia Forte (>= 2 toques confirmados)
            if (cooldownLivre && segundoAtual >= 8 && segundoAtual <= 28) {
                boolean tocouSuporteForte = toquesSuporte >= 2 && Math.abs(vAtual.basePavio - suporteFundo) <= toleranciaSR && vAtual.pavioInferiorPct >= 0.32f;
                boolean tocouResistenciaForte = toquesResistencia >= 2 && Math.abs(vAtual.topoPavio - resistenciaTopo) <= toleranciaSR && vAtual.pavioSuperiorPct >= 0.32f;

                if (tocouSuporteForte && !iaDirecaoCache.equals("VENDA")) {
                    acao = "COMPRA";
                    detalhe = "Retracao M1 Suporte Forte + IA (" + iaConfiancaCache + "%)";
                    estrategiaLabel = "Retracao SR";
                    qualidadeLabel = "Alta";
                    corVisor = Color.parseColor("#00E676");
                    registrarDisparoSinal(acao, detalhe, corVisor, duracaoExp, vAtual.topoCorpo);
                } else if (tocouResistenciaForte && !iaDirecaoCache.equals("COMPRA")) {
                    acao = "VENDA";
                    detalhe = "Retracao M1 Resist. Forte + IA (" + iaConfiancaCache + "%)";
                    estrategiaLabel = "Retracao SR";
                    qualidadeLabel = "Alta";
                    corVisor = Color.parseColor("#FF5252");
                    registrarDisparoSinal(acao, detalhe, corVisor, duracaoExp, vAtual.baseCorpo);
                }
            }

            // 2. Pre-Alerta Antecipado (5 a 7 segundos antes da virada da vela)
            if (acao.equals("AGUARDANDO") && cooldownLivre && segundoAtual >= 53 && segundoAtual <= 57) {
                int faltam = 60 - segundoAtual;
                if (fluxoLimpoAlta && !iaDirecaoCache.equals("VENDA")) {
                    acao = "PREPARE COMPRA";
                    detalhe = "Entre em 00:0" + faltam + " | Micro-Tendencia Alta IA";
                    estrategiaLabel = "Pre-M1 IA";
                    corVisor = Color.parseColor("#FACC15");
                } else if (fluxoLimpoBaixa && !iaDirecaoCache.equals("COMPRA")) {
                    acao = "PREPARE VENDA";
                    detalhe = "Entre em 00:0" + faltam + " | Micro-Tendencia Baixa IA";
                    estrategiaLabel = "Pre-M1 IA";
                    corVisor = Color.parseColor("#FACC15");
                }
            }

            // 3. Gatilho na virada da vela (:58 a :02)
            if (acao.equals("AGUARDANDO") && cooldownLivre && (segundoAtual >= 58 || segundoAtual <= 2 || forcarManual)) {
                if (fluxoLimpoAlta && (iaAprovaCompra || forcarManual)) {
                    acao = "COMPRA";
                    detalhe = "Fluxo Limpo M1 + IA (" + iaConfiancaCache + "%)";
                    estrategiaLabel = "Fluxo M1";
                    qualidadeLabel = "Alta";
                    corVisor = Color.parseColor("#00E676");
                    registrarDisparoSinal(acao, detalhe, corVisor, duracaoExp, vAtual.topoCorpo);
                } else if (fluxoLimpoBaixa && (iaAprovaVenda || forcarManual)) {
                    acao = "VENDA";
                    detalhe = "Fluxo Limpo M1 + IA (" + iaConfiancaCache + "%)";
                    estrategiaLabel = "Fluxo M1";
                    qualidadeLabel = "Alta";
                    corVisor = Color.parseColor("#FF5252");
                    registrarDisparoSinal(acao, detalhe, corVisor, duracaoExp, vAtual.baseCorpo);
                }
            }
        } else if (timeframeAtual.equals("M5")) {
            int minRestantes = 4 - (minutoAtual % 5);
            int segRestantesVelaM5 = (minRestantes * 60) + (60 - segundoAtual);

            // 1. Retracao M5 (quando faltam ate 2m30s = 150s para o termino da vela em S/R forte)
            if (cooldownLivre && segRestantesVelaM5 <= 150 && segRestantesVelaM5 >= 25) {
                boolean emSuporteForteM5 = toquesSuporte >= 2 && Math.abs(vAtual.basePavio - suporteFundo) <= toleranciaSR && vAtual.pavioInferiorPct >= 0.35f;
                boolean emResistenciaForteM5 = toquesResistencia >= 2 && Math.abs(vAtual.topoPavio - resistenciaTopo) <= toleranciaSR && vAtual.pavioSuperiorPct >= 0.35f;

                if (emSuporteForteM5 && !iaDirecaoCache.equals("VENDA")) {
                    acao = "COMPRA";
                    detalhe = "Retracao M5 Suporte (" + segRestantesVelaM5 + "s rest.) + IA";
                    estrategiaLabel = "Retracao M5";
                    qualidadeLabel = "Alta";
                    corVisor = Color.parseColor("#00E676");
                    registrarDisparoSinal(acao, detalhe, corVisor, segRestantesVelaM5 * 1000L, vAtual.topoCorpo);
                } else if (emResistenciaForteM5 && !iaDirecaoCache.equals("COMPRA")) {
                    acao = "VENDA";
                    detalhe = "Retracao M5 Resist. (" + segRestantesVelaM5 + "s rest.) + IA";
                    estrategiaLabel = "Retracao M5";
                    qualidadeLabel = "Alta";
                    corVisor = Color.parseColor("#FF5252");
                    registrarDisparoSinal(acao, detalhe, corVisor, segRestantesVelaM5 * 1000L, vAtual.baseCorpo);
                }
            }

            // 2. Pre-Alerta e Fluxo Vela M5 (sem confundir com S/R)
            boolean semObstaculoTopo = Math.abs(vAtual.topoCorpo - resistenciaTopo) > toleranciaSR * 2;
            boolean semObstaculoFundo = Math.abs(vAtual.baseCorpo - suporteFundo) > toleranciaSR * 2;
            boolean fluxoM5Alta = vAtual.verde && vAnt1.verde && vAnt2.verde && semObstaculoTopo && microTendencia.equals("Micro Alta");
            boolean fluxoM5Baixa = !vAtual.verde && !vAnt1.verde && !vAnt2.verde && semObstaculoFundo && microTendencia.equals("Micro Baixa");

            if (acao.equals("AGUARDANDO") && cooldownLivre && segRestantesVelaM5 <= 8 && segRestantesVelaM5 >= 3) {
                if (fluxoM5Alta) {
                    acao = "PREPARE COMPRA";
                    detalhe = "Entre em 00:0" + segRestantesVelaM5 + " | Fluxo M5 + IA";
                    estrategiaLabel = "Pre-M5 IA";
                    corVisor = Color.parseColor("#FACC15");
                } else if (fluxoM5Baixa) {
                    acao = "PREPARE VENDA";
                    detalhe = "Entre em 00:0" + segRestantesVelaM5 + " | Fluxo M5 + IA";
                    estrategiaLabel = "Pre-M5 IA";
                    corVisor = Color.parseColor("#FACC15");
                }
            } else if (acao.equals("AGUARDANDO") && cooldownLivre && (segRestantesVelaM5 <= 2 || segRestantesVelaM5 >= 297 || forcarManual)) {
                if (fluxoM5Alta && (iaAprovaCompra || forcarManual)) {
                    acao = "COMPRA";
                    detalhe = "Fluxo Vela M5 + IA (" + iaConfiancaCache + "%)";
                    estrategiaLabel = "Fluxo M5";
                    qualidadeLabel = "Alta";
                    corVisor = Color.parseColor("#00E676");
                    registrarDisparoSinal(acao, detalhe, corVisor, 300000L, vAtual.topoCorpo);
                } else if (fluxoM5Baixa && (iaAprovaVenda || forcarManual)) {
                    acao = "VENDA";
                    detalhe = "Fluxo Vela M5 + IA (" + iaConfiancaCache + "%)";
                    estrategiaLabel = "Fluxo M5";
                    qualidadeLabel = "Alta";
                    corVisor = Color.parseColor("#FF5252");
                    registrarDisparoSinal(acao, detalhe, corVisor, 300000L, vAtual.baseCorpo);
                }
            }
        }

        txtStatusPrincipal.setText(acao);
        txtStatusPrincipal.setTextColor(corVisor);
        txtSubStatus.setText(detalhe);
        txtEstrategiaVal.setText(estrategiaLabel);
        txtQualidadeVal.setText(qualidadeLabel);
        txtQualidadeVal.setTextColor(qualidadeLabel.equals("Alta") ? Color.parseColor("#00E676") : Color.parseColor("#CBD5E1"));
    }

    private void registrarDisparoSinal(String acao, String detalhe, int cor, long duracaoOperacaoMs, float precoY) {
        long agora = System.currentTimeMillis();
        ultimoSinalTimestamp = agora;
        sinalAtivoAte = agora + 4500L; // Mantem o sinal visivel por 4.5s para facilitar o clique
        sinalAtivoTexto = acao;
        sinalAtivoDetalhe = detalhe;
        sinalAtivoCor = cor;

        if (placarAutomatico && !operacaoAtiva) {
            operacaoAtiva = true;
            direcaoOperacao = acao;
            precoEntradaY = precoY;
            fimOperacaoTimestamp = agora + duracaoOperacaoMs;
        }
    }

    private float calcularInclinacaoMicroTendencia(List<VelaInfo> velas) {
        int n = velas.size();
        if (n < 2) return 0f;
        float somaX = 0f, somaY = 0f, somaXY = 0f, somaX2 = 0f;
        for (int i = 0; i < n; i++) {
            VelaInfo v = velas.get(i);
            float centroY = (v.topoCorpo + v.baseCorpo) / 2.0f;
            somaX += i;
            somaY += centroY;
            somaXY += i * centroY;
            somaX2 += i * i;
        }
        float divisor = (n * somaX2) - (somaX * somaX);
        if (Math.abs(divisor) < 0.001f) return 0f;
        return ((n * somaXY) - (somaX * somaY)) / divisor;
    }

    private List<VelaInfo> extrairVelasAtuais(Bitmap bmp, int xIni, int xFim, int yIni, int yFim) {
        List<VelaInfo> lista = new ArrayList<>();
        int stepX = 3;
        int stepY = 2;

        boolean emVela = false;
        int colInicio = 0;
        int topoPavio = yFim;
        int basePavio = yIni;
        int topoCorpo = yFim;
        int baseCorpo = yIni;
        int verdes = 0;
        int vermelhas = 0;

        for (int x = xIni; x < xFim; x += stepX) {
            int colVerdes = 0;
            int colVermelhas = 0;
            int colTopo = yFim;
            int colBase = yIni;

            for (int y = yIni; y < yFim; y += stepY) {
                if (estaDentroDoPainel(x, y)) continue;

                int pixel = bmp.getPixel(x, y);
                int r = Color.red(pixel);
                int g = Color.green(pixel);
                int b = Color.blue(pixel);

                boolean ehVerde = (g > 125 && g > r + 28 && g > b + 20);
                boolean ehVermelho = (r > 135 && r > g + 32 && r > b + 25);

                if (ehVerde || ehVermelho) {
                    if (ehVerde) colVerdes++;
                    if (ehVermelho) colVermelhas++;
                    if (y < colTopo) colTopo = y;
                    if (y > colBase) colBase = y;
                }
            }

            int totalCol = colVerdes + colVermelhas;
            if (totalCol >= 3) {
                if (!emVela) {
                    emVela = true;
                    colInicio = x;
                    topoPavio = colTopo;
                    basePavio = colBase;
                    topoCorpo = colTopo;
                    baseCorpo = colBase;
                    verdes = colVerdes;
                    vermelhas = colVermelhas;
                } else {
                    if (colTopo < topoPavio) topoPavio = colTopo;
                    if (colBase > basePavio) basePavio = colBase;
                    if (totalCol >= 6) {
                        if (colTopo < topoCorpo) topoCorpo = colTopo;
                        if (colBase > baseCorpo) baseCorpo = colBase;
                    }
                    verdes += colVerdes;
                    vermelhas += colVermelhas;
                }
            } else if (emVela) {
                int largura = x - colInicio;
                int alturaTotal = Math.max(1, basePavio - topoPavio);
                if (largura >= 4 && alturaTotal >= 8) {
                    VelaInfo v = new VelaInfo();
                    v.xCentro = (colInicio + x) / 2;
                    v.topoPavio = topoPavio;
                    v.basePavio = basePavio;
                    v.topoCorpo = Math.max(topoPavio, topoCorpo);
                    v.baseCorpo = Math.min(basePavio, Math.max(v.topoCorpo + 2, baseCorpo));
                    v.verde = (verdes >= vermelhas);
                    int alturaCorpo = Math.max(1, v.baseCorpo - v.topoCorpo);
                    v.forcaCorpo = Math.min(1.0f, (float) alturaCorpo / (float) alturaTotal);
                    v.pavioSuperiorPct = (float) (v.topoCorpo - v.topoPavio) / (float) alturaTotal;
                    v.pavioInferiorPct = (float) (v.basePavio - v.baseCorpo) / (float) alturaTotal;
                    lista.add(v);
                }
                emVela = false;
            }
        }
        return lista;
    }

    private void consultarIAMicroTendencia(final Bitmap recorte, final String microLocal, final int forcaLocal, final int supToques, final int resToques) {
        iaEmExecucao = true;
        new Thread(() -> {
            try {
                Bitmap reduzido = Bitmap.createScaledBitmap(recorte, 480, 320, true);
                recorte.recycle();

                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                reduzido.compress(Bitmap.CompressFormat.JPEG, 75, baos);
                reduzido.recycle();
                String base64Img = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);

                String prompt = "Analise a micro-tendencia atual deste grafico de opcoes binarias (foco exclusivo nas velas mais recentes a direita). "
                        + "Timeframe: " + timeframeAtual + " | Micro-tendencia local: " + microLocal + " | Forca vela: " + forcaLocal + "% | "
                        + "Toques Suporte: " + supToques + " | Toques Resistencia: " + resToques + ". "
                        + "Avalie se ha continuidade limpa de micro-tendencia ou rejeicao forte para as proximas velas, evitando lateralidade e ruido. "
                        + "Responda APENAS no formato exato: DIRECAO|CONFIANCA_0_A_100|MOTIVO_CURTO_SEM_ACENTO "
                        + "Exemplo: COMPRA|84|Micro alta limpa rompendo topo";

                JSONObject textPart = new JSONObject();
                textPart.put("text", prompt);

                JSONObject inlineData = new JSONObject();
                inlineData.put("mime_type", "image/jpeg");
                inlineData.put("data", base64Img);

                JSONObject imgPart = new JSONObject();
                imgPart.put("inline_data", inlineData);

                JSONArray parts = new JSONArray();
                parts.put(textPart);
                parts.put(imgPart);

                JSONObject contentObj = new JSONObject();
                contentObj.put("parts", parts);

                JSONArray contents = new JSONArray();
                contents.put(contentObj);

                JSONObject bodyObj = new JSONObject();
                bodyObj.put("contents", contents);

                URL url = new URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent?key=" + GEMINI_API_KEY);
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(6000);
                conn.setDoOutput(true);

                try (OutputStream os = conn.getOutputStream()) {
                    os.write(bodyObj.toString().getBytes("UTF-8"));
                }

                if (conn.getResponseCode() == 200) {
                    BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), "UTF-8"));
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = br.readLine()) != null) {
                        sb.append(line);
                    }
                    br.close();

                    JSONObject respJson = new JSONObject(sb.toString());
                    String textoIA = respJson.getJSONArray("candidates")
                            .getJSONObject(0)
                            .getJSONObject("content")
                            .getJSONArray("parts")
                            .getJSONObject(0)
                            .getString("text")
                            .trim();

                    String[] partes = textoIA.split(Pattern.quote("|"));
                    if (partes.length >= 3) {
                        String dir = partes[0].trim().toUpperCase(Locale.ROOT);
                        if (dir.contains("COMPRA") || dir.contains("CALL")) dir = "COMPRA";
                        else if (dir.contains("VENDA") || dir.contains("PUT")) dir = "VENDA";
                        else dir = "NEUTRO";

                        int conf = 70;
                        try {
                            conf = Integer.parseInt(partes[1].replaceAll("[^0-9]", ""));
                        } catch (Exception ignored) {
                        }

                        String mot = partes[2].trim();
                        if (mot.length() > 36) mot = mot.substring(0, 36);

                        final String fDir = dir;
                        final int fConf = conf;
                        final String fMot = mot;

                        mainHandler.post(() -> {
                            iaDirecaoCache = fDir;
                            iaConfiancaCache = fConf;
                            iaMotivoCache = fMot;
                            if (txtInfoIA != null) {
                                txtInfoIA.setText("IA: " + fDir + " (" + fConf + "%)");
                            }
                        });
                    }
                }
            } catch (Exception ignored) {
            } finally {
                iaEmExecucao = false;
            }
        }).start();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        escaneandoAuto = false;
        liberarCaptura();
        if (captureThread != null) {
            captureThread.quitSafely();
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
