package com.scanner.velas;

import android.app.Activity;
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
import android.os.IBinder;
import android.os.Looper;
import android.util.Base64;
import android.util.DisplayMetrics;
import android.util.SparseIntArray;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.Scanner;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

public class ScannerService extends Service {

    private static final String GEMINI_API_KEY = "AQ.Ab8RN6K5ITwk_JZPgN4HdzU9qyALGMRKH-6eBMONKM_irkdP0g";

    private WindowManager windowManager;
    private LinearLayout rootView, visorBox;
    private TextView txtRelogio, txtLiveBadge, txtWins, txtLosses;
    private TextView txtPrincipal, txtSub, txtForcaValor, txtWeakTag;
    private TextView txtTrend, txtLastCandle, txtPattern, txtQuality, txtInfoMercado;
    private Button btnAuto, btnScan, btn10s, btnM1, btnM5;
    private Button btnMercado, btnModoPlacar, btnAddWin, btnAddLoss, btnZerar;
    private ProgressBar barraForca;

    private MediaProjection mediaProjection;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private int screenWidth, screenHeight, screenDensity;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService iaExecutor = Executors.newSingleThreadExecutor();

    private int painelPosX = 18;
    private int painelPosY = 120;
    private final int PAINEL_LARGURA = 540;

    private boolean escaneandoAuto = false;
    private boolean sinalTravado = false;
    private boolean emCooldown = false;
    private int segundosRestantes = 0;
    private int segundosCooldown = 0;
    private int tempoExpiracaoAtual = 60;
    private String modoTempo = "M1";

    private boolean mercadoAberto = false;
    private boolean placarAuto = true;

    private int wins = 0;
    private int losses = 0;
    private int linhaPrecoEntradaY = 0;
    private String direcaoOperacaoAtual = "";
    private boolean jaContabilizouOperacao = false;

    private int framesConfirmados = 0;
    private String direcaoCandidata = "";
    private int scanStep = 0;
    private String parecerIACloud = "";
    private long ultimaChamadaIAMs = 0;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        criarNotificacao();
        if (rootView == null) {
            iniciarJanelaFlutuante();
            iniciarRelogioEControle();
        }
        if (intent != null && mediaProjection == null) {
            int resultCode = intent.getIntExtra("RESULT_CODE", Activity.RESULT_CANCELED);
            Intent data = intent.getParcelableExtra("DATA");
            if (data != null) {
                MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
                mediaProjection = mpm.getMediaProjection(resultCode, data);
                if (mediaProjection != null) {
                    mediaProjection.registerCallback(new MediaProjection.Callback() {
                        @Override
                        public void onStop() {
                            stopSelf();
                        }
                    }, handler);
                    configurarCaptura();
                }
            }
        }
        return START_NOT_STICKY;
    }

    private void criarNotificacao() {
        NotificationChannel channel = new NotificationChannel("scanner_kestrel", "Kestrel AI Scanner", NotificationManager.IMPORTANCE_LOW);
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
        Notification notification = new Notification.Builder(this, "scanner_kestrel")
                .setContentTitle("KESTREL SCANNER IA - Ativo")
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .build();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(1, notification);
        }
    }

    private void configurarCaptura() {
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        screenWidth = metrics.widthPixels;
        screenHeight = metrics.heightPixels;
        screenDensity = metrics.densityDpi;
        imageReader = ImageReader.newInstance(screenWidth, screenHeight, PixelFormat.RGBA_8888, 2);
        virtualDisplay = mediaProjection.createVirtualDisplay("ScreenCapture",
                screenWidth, screenHeight, screenDensity,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                imageReader.getSurface(), null, null);
    }

    private GradientDrawable criarCard(String corFundo, String corBorda, int raio) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(corFundo));
        gd.setStroke(2, Color.parseColor(corBorda));
        gd.setCornerRadius(raio);
        return gd;
    }

    private GradientDrawable criarGradiente(String cor1, String cor2, String corBorda, int raio) {
        GradientDrawable gd = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Color.parseColor(cor1), Color.parseColor(cor2)});
        gd.setStroke(2, Color.parseColor(corBorda));
        gd.setCornerRadius(raio);
        return gd;
    }

    private void iniciarJanelaFlutuante() {
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        rootView = new LinearLayout(this);
        rootView.setOrientation(LinearLayout.VERTICAL);

        // CARD SUPERIOR: PLACAR + CONTROLE AUTO/MANUAL
        LinearLayout cardPlacar = new LinearLayout(this);
        cardPlacar.setOrientation(LinearLayout.VERTICAL);
        cardPlacar.setBackground(criarCard("#F20B1317", "#1B3B3B", 22));
        cardPlacar.setPadding(14, 10, 14, 10);
        LinearLayout.LayoutParams cardPlacarLp = new LinearLayout.LayoutParams(PAINEL_LARGURA, LinearLayout.LayoutParams.WRAP_CONTENT);
        cardPlacarLp.setMargins(0, 0, 0, 8);
        cardPlacar.setLayoutParams(cardPlacarLp);

        LinearLayout linhaNumeros = new LinearLayout(this);
        linhaNumeros.setOrientation(LinearLayout.HORIZONTAL);
        linhaNumeros.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout colWins = new LinearLayout(this);
        colWins.setOrientation(LinearLayout.VERTICAL);
        colWins.setGravity(Gravity.CENTER);
        colWins.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView lblWins = new TextView(this);
        lblWins.setText("VITORIAS");
        lblWins.setTextColor(Color.parseColor("#8FA3B0"));
        lblWins.setTextSize(8);
        lblWins.setTypeface(null, Typeface.BOLD);
        txtWins = new TextView(this);
        txtWins.setText("0");
        txtWins.setTextColor(Color.parseColor("#00E676"));
        txtWins.setTextSize(22);
        txtWins.setTypeface(null, Typeface.BOLD);
        colWins.addView(lblWins);
        colWins.addView(txtWins);

        View divisor = new View(this);
        divisor.setBackgroundColor(Color.parseColor("#1A2D36"));
        divisor.setLayoutParams(new LinearLayout.LayoutParams(2, 42));

        LinearLayout colLosses = new LinearLayout(this);
        colLosses.setOrientation(LinearLayout.VERTICAL);
        colLosses.setGravity(Gravity.CENTER);
        colLosses.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView lblLosses = new TextView(this);
        lblLosses.setText("DERROTAS");
        lblLosses.setTextColor(Color.parseColor("#8FA3B0"));
        lblLosses.setTextSize(8);
        lblLosses.setTypeface(null, Typeface.BOLD);
        txtLosses = new TextView(this);
        txtLosses.setText("0");
        txtLosses.setTextColor(Color.parseColor("#FF5252"));
        txtLosses.setTextSize(22);
        txtLosses.setTypeface(null, Typeface.BOLD);
        colLosses.addView(lblLosses);
        colLosses.addView(txtLosses);

        btnModoPlacar = new Button(this);
        btnModoPlacar.setText("PLACAR: AUTO");
        btnModoPlacar.setTextColor(Color.BLACK);
        btnModoPlacar.setTextSize(8);
        btnModoPlacar.setPadding(8, 0, 8, 0);
        btnModoPlacar.setTypeface(null, Typeface.BOLD);
        btnModoPlacar.setBackground(criarCard("#00E676", "#00E676", 10));
        btnModoPlacar.setOnClickListener(v -> {
            placarAuto = !placarAuto;
            btnModoPlacar.setText(placarAuto ? "PLACAR: AUTO" : "PLACAR: MANUAL");
            btnModoPlacar.setBackground(criarCard(placarAuto ? "#00E676" : "#FFD600", "#2A4250", 10));
        });

        linhaNumeros.addView(colWins);
        linhaNumeros.addView(divisor);
        linhaNumeros.addView(colLosses);
        linhaNumeros.addView(btnModoPlacar, new LinearLayout.LayoutParams(150, 48));
        cardPlacar.addView(linhaNumeros);

        LinearLayout linhaBotoesPlacar = new LinearLayout(this);
        linhaBotoesPlacar.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lbpLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lbpLp.setMargins(0, 6, 0, 0);
        linhaBotoesPlacar.setLayoutParams(lbpLp);

        btnAddWin = new Button(this);
        btnAddWin.setText("+ WIN");
        btnAddWin.setTextColor(Color.parseColor("#00E676"));
        btnAddWin.setTextSize(8);
        btnAddWin.setPadding(0, 0, 0, 0);
        btnAddWin.setTypeface(null, Typeface.BOLD);
        btnAddWin.setBackground(criarCard("#0D2920", "#00E676", 10));
        btnAddWin.setOnClickListener(v -> {
            wins++;
            atualizarPlacar();
        });

        btnAddLoss = new Button(this);
        btnAddLoss.setText("+ LOSS");
        btnAddLoss.setTextColor(Color.parseColor("#FF5252"));
        btnAddLoss.setTextSize(8);
        btnAddLoss.setPadding(0, 0, 0, 0);
        btnAddLoss.setTypeface(null, Typeface.BOLD);
        btnAddLoss.setBackground(criarCard("#2D1116", "#FF5252", 10));
        btnAddLoss.setOnClickListener(v -> {
            losses++;
            atualizarPlacar();
        });

        btnZerar = new Button(this);
        btnZerar.setText("ZERAR");
        btnZerar.setTextColor(Color.WHITE);
        btnZerar.setTextSize(8);
        btnZerar.setPadding(0, 0, 0, 0);
        btnZerar.setTypeface(null, Typeface.BOLD);
        btnZerar.setBackground(criarCard("#182630", "#2D4250", 10));
        btnZerar.setOnClickListener(v -> {
            wins = 0;
            losses = 0;
            atualizarPlacar();
        });

        LinearLayout.LayoutParams bWinLp = new LinearLayout.LayoutParams(0, 42, 1f);
        LinearLayout.LayoutParams bLossLp = new LinearLayout.LayoutParams(0, 42, 1f);
        bLossLp.setMargins(6, 0, 6, 0);
        LinearLayout.LayoutParams bZerLp = new LinearLayout.LayoutParams(0, 42, 1f);

        linhaBotoesPlacar.addView(btnAddWin, bWinLp);
        linhaBotoesPlacar.addView(btnAddLoss, bLossLp);
        linhaBotoesPlacar.addView(btnZerar, bZerLp);
        cardPlacar.addView(linhaBotoesPlacar);
        rootView.addView(cardPlacar);

        // CARD PRINCIPAL: KESTREL IA
        LinearLayout painel = new LinearLayout(this);
        painel.setOrientation(LinearLayout.VERTICAL);
        painel.setBackground(criarCard("#F20B1317", "#1B3B3B", 24));
        painel.setPadding(16, 12, 16, 12);
        painel.setLayoutParams(new LinearLayout.LayoutParams(PAINEL_LARGURA, LinearLayout.LayoutParams.WRAP_CONTENT));

        // TOPO: KESTREL + MERCADO (OTC/ABERTO) + LIVE + BOTAO X
        LinearLayout topo = new LinearLayout(this);
        topo.setOrientation(LinearLayout.HORIZONTAL);
        topo.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams topoLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        topoLp.setMargins(0, 0, 0, 8);
        topo.setLayoutParams(topoLp);

        TextView marca = new TextView(this);
        marca.setText("KESTREL IA");
        marca.setTextColor(Color.WHITE);
        marca.setTextSize(10);
        marca.setTypeface(null, Typeface.BOLD);
        marca.setSingleLine(true);
        marca.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        btnMercado = new Button(this);
        btnMercado.setText("OTC");
        btnMercado.setTextColor(Color.parseColor("#00E5FF"));
        btnMercado.setTextSize(8);
        btnMercado.setPadding(6, 0, 6, 0);
        btnMercado.setTypeface(null, Typeface.BOLD);
        btnMercado.setBackground(criarCard("#122631", "#00E5FF", 8));
        btnMercado.setOnClickListener(v -> {
            mercadoAberto = !mercadoAberto;
            btnMercado.setText(mercadoAberto ? "ABERTO" : "OTC");
            btnMercado.setTextColor(mercadoAberto ? Color.parseColor("#FFD600") : Color.parseColor("#00E5FF"));
            btnMercado.setBackground(criarCard(mercadoAberto ? "#2B2410" : "#122631", mercadoAberto ? "#FFD600" : "#00E5FF", 8));
            atualizarRegraCorretora();
        });

        txtLiveBadge = new TextView(this);
        txtLiveBadge.setText("AO VIVO");
        txtLiveBadge.setTextColor(Color.parseColor("#00E676"));
        txtLiveBadge.setTextSize(8);
        txtLiveBadge.setTypeface(null, Typeface.BOLD);
        txtLiveBadge.setBackground(criarCard("#0B2920", "#00E676", 8));
        txtLiveBadge.setPadding(8, 4, 8, 4);
        LinearLayout.LayoutParams liveLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        liveLp.setMargins(6, 0, 8, 0);
        txtLiveBadge.setLayoutParams(liveLp);

        Button btnFechar = new Button(this);
        btnFechar.setText("X");
        btnFechar.setTextColor(Color.WHITE);
        btnFechar.setTextSize(11);
        btnFechar.setPadding(0, 0, 0, 0);
        btnFechar.setTypeface(null, Typeface.BOLD);
        btnFechar.setBackground(criarCard("#5C1822", "#FF5252", 10));
        btnFechar.setOnClickListener(v -> stopSelf());

        topo.addView(marca);
        topo.addView(btnMercado, new LinearLayout.LayoutParams(96, 44));
        topo.addView(txtLiveBadge);
        topo.addView(btnFechar, new LinearLayout.LayoutParams(48, 48));
        painel.addView(topo);

        // AVISO DE REGRA DA CORRETORA (OTC vs MERCADO ABERTO)
        txtInfoMercado = new TextView(this);
        txtInfoMercado.setText("OTC: M1 expira em 1 min (primeiros 30s retracao/fluxo)");
        txtInfoMercado.setTextColor(Color.parseColor("#90A4AE"));
        txtInfoMercado.setTextSize(8);
        txtInfoMercado.setGravity(Gravity.CENTER);
        txtInfoMercado.setPadding(0, 0, 0, 6);
        painel.addView(txtInfoMercado);

        // VISOR CENTRAL
        visorBox = new LinearLayout(this);
        visorBox.setOrientation(LinearLayout.VERTICAL);
        visorBox.setGravity(Gravity.CENTER);
        visorBox.setBackground(criarGradiente("#0E2A32", "#123D46", "#00E5FF", 18));
        visorBox.setPadding(12, 14, 12, 14);

        txtPrincipal = new TextView(this);
        txtPrincipal.setText("AGUARDANDO");
        txtPrincipal.setTextColor(Color.WHITE);
        txtPrincipal.setTextSize(20);
        txtPrincipal.setTypeface(null, Typeface.BOLD);
        txtPrincipal.setGravity(Gravity.CENTER);
        txtPrincipal.setSingleLine(true);

        txtSub = new TextView(this);
        txtSub.setText("Sem sinal claro - aguardando...");
        txtSub.setTextColor(Color.parseColor("#B0C4CE"));
        txtSub.setTextSize(9);
        txtSub.setGravity(Gravity.CENTER);

        visorBox.addView(txtPrincipal);
        visorBox.addView(txtSub);
        painel.addView(visorBox);

        // BARRA DE FORCA + RELOGIO VISIVEL LOGO ABAIXO
        LinearLayout rowForca = new LinearLayout(this);
        rowForca.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rfLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rfLp.setMargins(2, 8, 2, 2);
        rowForca.setLayoutParams(rfLp);

        TextView lblForca = new TextView(this);
        lblForca.setText("Forca da vela / sinal");
        lblForca.setTextColor(Color.parseColor("#8FA3B0"));
        lblForca.setTextSize(9);
        lblForca.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        txtForcaValor = new TextView(this);
        txtForcaValor.setText("0%");
        txtForcaValor.setTextColor(Color.parseColor("#00E676"));
        txtForcaValor.setTextSize(10);
        txtForcaValor.setTypeface(null, Typeface.BOLD);

        rowForca.addView(lblForca);
        rowForca.addView(txtForcaValor);
        painel.addView(rowForca);

        barraForca = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        barraForca.setMax(100);
        barraForca.setProgress(0);
        painel.addView(barraForca);

        // RELOGIO DESTACADO ABAIXO DA BARRA DE FORCA
        LinearLayout rowRelogio = new LinearLayout(this);
        rowRelogio.setOrientation(LinearLayout.HORIZONTAL);
        rowRelogio.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rrLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rrLp.setMargins(2, 4, 2, 4);
        rowRelogio.setLayoutParams(rrLp);

        txtRelogio = new TextView(this);
        txtRelogio.setText("00:00:00");
        txtRelogio.setTextColor(Color.parseColor("#00E5FF"));
        txtRelogio.setTextSize(12);
        txtRelogio.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        txtRelogio.setBackground(criarCard("#0D232B", "#00E5FF", 8));
        txtRelogio.setPadding(10, 2, 10, 2);

        View espaco = new View(this);
        espaco.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1f));

        txtWeakTag = new TextView(this);
        txtWeakTag.setText("minimo 78%");
        txtWeakTag.setTextColor(Color.parseColor("#78909C"));
        txtWeakTag.setTextSize(8);

        rowRelogio.addView(txtRelogio);
        rowRelogio.addView(espaco);
        rowRelogio.addView(txtWeakTag);
        painel.addView(rowRelogio);

        // GRADE 2x2: Tendencia, Ultima vela, Padrao/SR, Qualidade
        LinearLayout grid1 = new LinearLayout(this);
        grid1.setOrientation(LinearLayout.HORIZONTAL);
        txtTrend = criarCardComIcone(grid1, "T", "#00E676", "Tendencia", "Neutra");
        txtLastCandle = criarCardComIcone(grid1, "V", "#FF5252", "Ultima vela", "--");
        painel.addView(grid1);

        LinearLayout grid2 = new LinearLayout(this);
        grid2.setOrientation(LinearLayout.HORIZONTAL);
        txtPattern = criarCardComIcone(grid2, "P", "#00E5FF", "Analise / S&R", "Sem padrao");
        txtQuality = criarCardComIcone(grid2, "Q", "#B388FF", "Qualidade", "Baixa");
        painel.addView(grid2);

        // BOTOES: ESCANEAR + AUTO ON/OFF
        LinearLayout rowAcoes = new LinearLayout(this);
        rowAcoes.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams raLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        raLp.setMargins(0, 8, 0, 6);
        rowAcoes.setLayoutParams(raLp);

        btnScan = new Button(this);
        btnScan.setText("ESCANEAR");
        btnScan.setTextColor(Color.WHITE);
        btnScan.setTextSize(10);
        btnScan.setPadding(0, 0, 0, 0);
        btnScan.setTypeface(null, Typeface.BOLD);
        btnScan.setBackground(criarGradiente("#11404A", "#195B69", "#00E5FF", 14));
        btnScan.setLayoutParams(new LinearLayout.LayoutParams(0, 66, 1.3f));
        btnScan.setOnClickListener(v -> {
            sinalTravado = false;
            emCooldown = false;
            framesConfirmados = 0;
            direcaoCandidata = "";
            parecerIACloud = "";
            exibirEstadoScanning("Escaneando grafico e IA...");
            handler.postDelayed(() -> capturarEAnalisar(true), 120);
        });

        btnAuto = new Button(this);
        btnAuto.setText("AUTO: OFF");
        btnAuto.setTextColor(Color.WHITE);
        btnAuto.setTextSize(10);
        btnAuto.setPadding(0, 0, 0, 0);
        btnAuto.setTypeface(null, Typeface.BOLD);
        btnAuto.setBackground(criarCard("#16232B", "#2B404E", 14));
        LinearLayout.LayoutParams autoLp = new LinearLayout.LayoutParams(0, 66, 1f);
        autoLp.setMargins(6, 0, 0, 0);
        btnAuto.setLayoutParams(autoLp);
        btnAuto.setOnClickListener(v -> {
            escaneandoAuto = !escaneandoAuto;
            btnAuto.setText(escaneandoAuto ? "AUTO: ON" : "AUTO: OFF");
            btnAuto.setBackground(criarCard(escaneandoAuto ? "#00E676" : "#16232B", "#2B404E", 14));
            btnAuto.setTextColor(escaneandoAuto ? Color.BLACK : Color.WHITE);
            if (escaneandoAuto) {
                loopAuto();
            } else if (!sinalTravado) {
                exibirEstadoWait("Modo automatico pausado");
            }
        });

        rowAcoes.addView(btnScan);
        rowAcoes.addView(btnAuto);
        painel.addView(rowAcoes);

        // SELETOR DE TEMPO: 10s | M1 | M5
        LinearLayout rowTempo = new LinearLayout(this);
        rowTempo.setOrientation(LinearLayout.HORIZONTAL);
        btn10s = criarBotaoTempo("10s", false);
        btnM1 = criarBotaoTempo("M1", true);
        btnM5 = criarBotaoTempo("M5", false);

        btn10s.setOnClickListener(v -> selecionarTempo("10s", 10));
        btnM1.setOnClickListener(v -> selecionarTempo("M1", 60));
        btnM5.setOnClickListener(v -> selecionarTempo("M5", 300));

        LinearLayout.LayoutParams tp2 = new LinearLayout.LayoutParams(0, 44, 1f);
        tp2.setMargins(6, 0, 6, 0);
        rowTempo.addView(btn10s, new LinearLayout.LayoutParams(0, 44, 1f));
        rowTempo.addView(btnM1, tp2);
        rowTempo.addView(btnM5, new LinearLayout.LayoutParams(0, 44, 1f));
        painel.addView(rowTempo);

        rootView.addView(painel);

        int layoutFlag = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                layoutFlag,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.END;
        params.x = painelPosX;
        params.y = painelPosY;

        View.OnTouchListener dragListener = new View.OnTouchListener() {
            private int initialX, initialY;
            private float initialTouchX, initialTouchY;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        initialX = params.x;
                        initialY = params.y;
                        initialTouchX = event.getRawX();
                        initialTouchY = event.getRawY();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        params.x = initialX - (int) (event.getRawX() - initialTouchX);
                        params.y = initialY + (int) (event.getRawY() - initialTouchY);
                        painelPosX = params.x;
                        painelPosY = params.y;
                        windowManager.updateViewLayout(rootView, params);
                        return true;
                }
                return false;
            }
        };

        cardPlacar.setOnTouchListener(dragListener);
        painel.setOnTouchListener(dragListener);
        windowManager.addView(rootView, params);
    }

    private TextView criarCardComIcone(LinearLayout linha, String icone, String corIcone, String titulo, String valorInicial) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setBackground(criarCard("#111D24", "#1C313D", 14));
        box.setPadding(8, 6, 8, 6);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(3, 4, 3, 0);
        box.setLayoutParams(lp);

        TextView tvIcon = new TextView(this);
        tvIcon.setText(icone);
        tvIcon.setTextColor(Color.parseColor(corIcone));
        tvIcon.setTextSize(10);
        tvIcon.setTypeface(null, Typeface.BOLD);
        tvIcon.setGravity(Gravity.CENTER);
        tvIcon.setBackground(criarCard("#172731", "#253E4D", 14));
        LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(32, 32);
        icLp.setMargins(0, 0, 6, 0);
        box.addView(tvIcon, icLp);

        LinearLayout textos = new LinearLayout(this);
        textos.setOrientation(LinearLayout.VERTICAL);
        TextView lbl = new TextView(this);
        lbl.setText(titulo);
        lbl.setTextColor(Color.parseColor("#78909C"));
        lbl.setTextSize(7);

        TextView val = new TextView(this);
        val.setText(valorInicial);
        val.setTextColor(Color.WHITE);
        val.setTextSize(9);
        val.setTypeface(null, Typeface.BOLD);
        val.setSingleLine(true);

        textos.addView(lbl);
        textos.addView(val);
        box.addView(textos);
        linha.addView(box);
        return val;
    }

    private Button criarBotaoTempo(String texto, boolean ativo) {
        Button b = new Button(this);
        b.setText(texto);
        b.setTextSize(10);
        b.setPadding(0, 0, 0, 0);
        b.setTypeface(null, Typeface.BOLD);
        b.setTextColor(ativo ? Color.BLACK : Color.WHITE);
        b.setBackground(criarCard(ativo ? "#00E676" : "#132029", "#243B4A", 10));
        return b;
    }

    private void atualizarRegraCorretora() {
        if (modoTempo.equals("M1")) {
            if (mercadoAberto) {
                tempoExpiracaoAtual = 120;
                btnM1.setText("M1 (2m)");
                txtInfoMercado.setText("MERCADO ABERTO: M1 usa expiracao de 2 min na corretora!");
                txtInfoMercado.setTextColor(Color.parseColor("#FFD600"));
            } else {
                tempoExpiracaoAtual = 60;
                btnM1.setText("M1 (1m)");
                txtInfoMercado.setText("OTC: M1 expira em 1 min (retracao nos primeiros 30s)");
                txtInfoMercado.setTextColor(Color.parseColor("#90A4AE"));
            }
        } else if (modoTempo.equals("M5")) {
            tempoExpiracaoAtual = 300;
            btnM1.setText(mercadoAberto ? "M1 (2m)" : "M1");
            txtInfoMercado.setText("M5: Suporte/Resistencia Forte, Pullback e Retracao mesma vela");
            txtInfoMercado.setTextColor(Color.parseColor("#00E5FF"));
        } else {
            tempoExpiracaoAtual = 10;
            btnM1.setText(mercadoAberto ? "M1 (2m)" : "M1");
            txtInfoMercado.setText("10s: Exige fluxo forte continuo (bloqueia lateralidade)");
            txtInfoMercado.setTextColor(Color.parseColor("#90A4AE"));
        }
    }

    private void selecionarTempo(String modo, int segundosBase) {
        modoTempo = modo;
        tempoExpiracaoAtual = segundosBase;
        sinalTravado = false;
        emCooldown = false;
        framesConfirmados = 0;
        direcaoCandidata = "";

        btn10s.setBackground(criarCard(modo.equals("10s") ? "#00E676" : "#132029", "#243B4A", 10));
        btn10s.setTextColor(modo.equals("10s") ? Color.BLACK : Color.WHITE);

        btnM1.setBackground(criarCard(modo.equals("M1") ? "#00E676" : "#132029", "#243B4A", 10));
        btnM1.setTextColor(modo.equals("M1") ? Color.BLACK : Color.WHITE);

        btnM5.setBackground(criarCard(modo.equals("M5") ? "#00E676" : "#132029", "#243B4A", 10));
        btnM5.setTextColor(modo.equals("M5") ? Color.BLACK : Color.WHITE);

        atualizarRegraCorretora();
        exibirEstadoWait("Modo " + modoTempo + " pronto - aguardando...");
    }

    private void atualizarPlacar() {
        txtWins.setText(String.valueOf(wins));
        txtLosses.setText(String.valueOf(losses));
    }

    private void exibirEstadoScanning(String detalhe) {
        visorBox.setBackground(criarGradiente("#0D2B33", "#113C44", "#00E5FF", 18));
        String pontos = (scanStep % 3 == 0) ? "." : ((scanStep % 3 == 1) ? ".." : "...");
        scanStep++;
        txtPrincipal.setText("ESCANEANDO" + pontos);
        txtPrincipal.setTextColor(Color.parseColor("#00E5FF"));
        txtSub.setText(detalhe);
    }

    private void exibirEstadoWait(String motivo) {
        visorBox.setBackground(criarCard("#121C24", "#243846", 18));
        txtPrincipal.setText("AGUARDANDO");
        txtPrincipal.setTextColor(Color.parseColor("#CFD8DC"));
        txtSub.setText(motivo);
        barraForca.setProgress(0);
        txtForcaValor.setText("0%");
        txtPattern.setText("Sem padrao");
        txtQuality.setText("Baixa");
        txtQuality.setTextColor(Color.parseColor("#90A4AE"));
    }

    private void iniciarRelogioEControle() {
        final SimpleDateFormat sdf = new SimpleDateFormat("HH:mm:ss", Locale.getDefault());
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (txtRelogio != null) {
                    txtRelogio.setText(sdf.format(new Date()));
                }

                if (sinalTravado && segundosRestantes > 0) {
                    segundosRestantes--;
                    txtSub.setText("Operacao (" + modoTempo + ") - Fecha em " + segundosRestantes + "s");

                    if (segundosRestantes == 0) {
                        if (placarAuto) {
                            verificarResultadoOperacaoCorrigido();
                        }
                        sinalTravado = false;
                        emCooldown = true;
                        segundosCooldown = modoTempo.equals("M5") ? 25 : (modoTempo.equals("M1") ? 12 : 5);
                        exibirEstadoWait("Aguardando proxima vela (" + segundosCooldown + "s)...");
                    }
                } else if (emCooldown && segundosCooldown > 0) {
                    segundosCooldown--;
                    txtSub.setText("Filtrando abertura (" + segundosCooldown + "s)...");
                    if (segundosCooldown == 0) {
                        emCooldown = false;
                        framesConfirmados = 0;
                        direcaoCandidata = "";
                        exibirEstadoWait("Sem sinal claro - aguardando...");
                    }
                }

                handler.postDelayed(this, 1000);
            }
        }, 250);
    }

    private void loopAuto() {
        if (!escaneandoAuto) return;
        if (!sinalTravado && !emCooldown) {
            capturarEAnalisar(false);
        }
        handler.postDelayed(this::loopAuto, 700);
    }

    private boolean estaDentroDoPainel(int px, int py) {
        int left = screenWidth - PAINEL_LARGURA - painelPosX - 15;
        int right = screenWidth - painelPosX + 15;
        int top = painelPosY - 15;
        int bottom = painelPosY + 660;
        return (px >= left && px <= right && py >= top && py <= bottom);
    }

    private void capturarEAnalisar(boolean leituraManual) {
        if (imageReader == null) return;
        Image image = imageReader.acquireLatestImage();
        if (image == null) return;
        try {
            Image.Plane plane = (Image.Plane) Arrays.asList(image.getPlanes()).get(0);
            ByteBuffer buffer = plane.getBuffer();
            int pixelStride = plane.getPixelStride();
            int rowStride = plane.getRowStride();
            int rowPadding = rowStride - pixelStride * screenWidth;

            Bitmap fullBitmap = Bitmap.createBitmap(screenWidth + rowPadding / pixelStride, screenHeight, Bitmap.Config.ARGB_8888);
            fullBitmap.copyPixelsFromBuffer(buffer);

            int x = (int) (screenWidth * 0.04);
            int y = (int) (screenHeight * 0.15);
            int w = (int) (screenWidth * 0.65);
            int h = (int) (screenHeight * 0.64);

            if (w > 40 && h > 40) {
                Bitmap recorte = Bitmap.createBitmap(fullBitmap, x, y, w, h);
                analisarGraficoProfundo(recorte, fullBitmap, x, y, leituraManual);
                recorte.recycle();
            }
            fullBitmap.recycle();
        } finally {
            image.close();
        }
    }

    // Mede a posicao exata da linha azul/branca de preco atual na escala direita da corretora
    private int detectarLinhaPrecoCorretoraY(Bitmap fullBitmap) {
        int xScaleIni = (int) (screenWidth * 0.88);
        int xScaleFim = (int) (screenWidth * 0.99);
        int yIni = (int) (screenHeight * 0.15);
        int yFim = (int) (screenHeight * 0.80);

        int melhorY = 0;
        int maiorBrilhoAzul = 0;

        for (int y = yIni; y < yFim; y += 2) {
            int pontosLinha = 0;
            for (int x = xScaleIni; x < xScaleFim; x += 2) {
                if (estaDentroDoPainel(x, y)) continue;
                int p = fullBitmap.getPixel(x, y);
                int r = Color.red(p), g = Color.green(p), b = Color.blue(p);
                // Marcador azul ou branco vivo da cotacao atual na Pocket Option
                if ((b > r + 45 && b > 140) || (r > 210 && g > 210 && b > 210)) {
                    pontosLinha++;
                }
            }
            if (pontosLinha > maiorBrilhoAzul && pontosLinha >= 6) {
                maiorBrilhoAzul = pontosLinha;
                melhorY = y;
            }
        }
        return melhorY;
    }

    private void verificarResultadoOperacaoCorrigido() {
        if (jaContabilizouOperacao || imageReader == null) return;
        Image image = imageReader.acquireLatestImage();
        if (image == null) return;
        try {
            Image.Plane plane = (Image.Plane) Arrays.asList(image.getPlanes()).get(0);
            ByteBuffer buffer = plane.getBuffer();
            int pixelStride = plane.getPixelStride();
            int rowStride = plane.getRowStride();
            int rowPadding = rowStride - pixelStride * screenWidth;

            Bitmap fullBitmap = Bitmap.createBitmap(screenWidth + rowPadding / pixelStride, screenHeight, Bitmap.Config.ARGB_8888);
            fullBitmap.copyPixelsFromBuffer(buffer);

            int linhaPrecoSaidaY = detectarLinhaPrecoCorretoraY(fullBitmap);
            fullBitmap.recycle();

            if (linhaPrecoEntradaY == 0 || linhaPrecoSaidaY == 0) return;
            int diffY = linhaPrecoEntradaY - linhaPrecoSaidaY;
            if (Math.abs(diffY) < 3) return;

            jaContabilizouOperacao = true;
            // No Android: Y=0 fica no TOPO. Se o preco SUBIU, linhaPrecoSaidaY < linhaPrecoEntradaY
            if (direcaoOperacaoAtual.equals("COMPRA")) {
                if (linhaPrecoSaidaY < linhaPrecoEntradaY) {
                    wins++;
                } else {
                    losses++;
                }
            } else if (direcaoOperacaoAtual.equals("VENDA")) {
                if (linhaPrecoSaidaY > linhaPrecoEntradaY) {
                    wins++;
                } else {
                    losses++;
                }
            }
            atualizarPlacar();
        } finally {
            image.close();
        }
    }

    private void analisarGraficoProfundo(Bitmap area, Bitmap fullBitmap, int offsetX, int offsetY, boolean leituraManual) {
        int largura = area.getWidth();
        int altura = area.getHeight();
        int colunas = 18;
        int fatia = largura / colunas;

        SparseIntArray dir = new SparseIntArray();
        SparseIntArray centroY = new SparseIntArray();
        SparseIntArray topoY = new SparseIntArray();
        SparseIntArray fundoY = new SparseIntArray();
        SparseIntArray corpoPx = new SparseIntArray();

        int resistenciaY = altura;
        int suporteY = 0;
        int toquesResistencia = 0;
        int toquesSuporte = 0;
        int colunasAtivas = 0;

        for (int i = 0; i < colunas; i++) {
            int pxV = 0, pxR = 0, somaY = 0, totalPx = 0;
            int minY = altura, maxY = 0;

            for (int x = i * fatia + 2; x < (i + 1) * fatia - 2; x += 2) {
                for (int y = 4; y < altura - 4; y += 2) {
                    if (estaDentroDoPainel(offsetX + x, offsetY + y)) continue;
                    int p = area.getPixel(x, y);
                    int r = Color.red(p), g = Color.green(p), b = Color.blue(p);

                    boolean isVerde = (g > r + 26 && g > b + 26);
                    boolean isVermelho = (r > g + 26 && r > b + 26);

                    if (isVerde || isVermelho) {
                        if (isVerde) pxV++;
                        else pxR++;
                        somaY += y;
                        totalPx++;
                        if (y < minY) minY = y;
                        if (y > maxY) maxY = y;
                    }
                }
            }

            if (totalPx > 6) {
                colunasAtivas++;
                dir.put(i, (pxV >= pxR) ? 1 : -1);
                centroY.put(i, somaY / totalPx);
                topoY.put(i, minY);
                fundoY.put(i, maxY);
                corpoPx.put(i, totalPx);

                if (i < colunas - 2) {
                    if (minY < resistenciaY) resistenciaY = minY;
                    if (maxY > suporteY) suporteY = maxY;
                }
            }
        }

        if (colunasAtivas < 6) {
            exibirEstadoWait("Grafico nao detectado - aguardando...");
            return;
        }

        // Conta quantas vezes o preco testou o topo (resistencia) e o fundo (suporte)
        int zonaSR = (int) (altura * 0.08);
        for (int i = 0; i < colunas - 2; i++) {
            if (topoY.get(i) > 0 && Math.abs(topoY.get(i) - resistenciaY) <= zonaSR) toquesResistencia++;
            if (fundoY.get(i) > 0 && Math.abs(fundoY.get(i) - suporteY) <= zonaSR) toquesSuporte++;
        }

        // Filtro Anti-Ruido (alternancia de cores)
        int alternancias = 0;
        int dirAntLoop = 0;
        for (int i = colunas - 8; i < colunas; i++) {
            int d = dir.get(i);
            if (d != 0) {
                if (dirAntLoop != 0 && d != dirAntLoop) alternancias++;
                dirAntLoop = d;
            }
        }

        // Tendencia Macro (comparando terco inicial e terco final)
        int yIni = 0, cIni = 0;
        for (int i = 2; i <= 7; i++) {
            if (centroY.get(i) > 0) { yIni += centroY.get(i); cIni++; }
        }
        int yFim = 0, cFim = 0;
        for (int i = 11; i <= 16; i++) {
            if (centroY.get(i) > 0) { yFim += centroY.get(i); cFim++; }
        }
        int inclinacao = (cIni > 0 && cFim > 0) ? (yIni / cIni) - (yFim / cFim) : 0;

        String trendStr = "Neutra";
        boolean forteAlta = inclinacao > (altura * 0.075);
        boolean forteBaixa = inclinacao < -(altura * 0.075);

        if (forteAlta) trendStr = "Forte Alta";
        else if (inclinacao > (altura * 0.04)) trendStr = "Alta";
        else if (forteBaixa) trendStr = "Forte Baixa";
        else if (inclinacao < -(altura * 0.04)) trendStr = "Baixa";
        txtTrend.setText(trendStr);

        int idxAtual = colunas - 1;
        int idxAnt = colunas - 2;
        int idxAnt2 = colunas - 3;

        int dirAtual = dir.get(idxAtual);
        int dirAnt = dir.get(idxAnt);
        int dirAnt2 = dir.get(idxAnt2);

        int atualY = centroY.get(idxAtual);
        int atualTopo = topoY.get(idxAtual);
        int atualFundo = fundoY.get(idxAtual);
        int alturaVelaAtual = Math.max(1, atualFundo - atualTopo);

        txtLastCandle.setText(dirAtual == 1 ? "Alta (Verde)" : (dirAtual == -1 ? "Baixa (Verm)" : "--"));
        txtLastCandle.setTextColor(dirAtual == 1 ? Color.parseColor("#00E676") : Color.parseColor("#FF5252"));

        Calendar cal = Calendar.getInstance();
        int seg = cal.get(Calendar.SECOND);
        int min = cal.get(Calendar.MINUTE);

        String direcaoEncontrada = "";
        String padrao = "Sem padrao";
        int score = 0;
        int expiracaoFinal = tempoExpiracaoAtual;

        // ==========================================================
        // REGRA 1: TEMPO 10s (Exige fluxo forte continuo sem ruido)
        // ==========================================================
        if (modoTempo.equals("10s")) {
            expiracaoFinal = 10;
            if (alternancias >= 4) {
                exibirEstadoWait("10s com ruido lateral - aguardando...");
                return;
            }
            if (forteAlta && dirAtual == 1 && dirAnt == 1 && dirAnt2 == 1) {
                direcaoEncontrada = "COMPRA";
                padrao = "Fluxo Forte Alta";
                score = 86;
            } else if (forteBaixa && dirAtual == -1 && dirAnt == -1 && dirAnt2 == -1) {
                direcaoEncontrada = "VENDA";
                padrao = "Fluxo Forte Baixa";
                score = 86;
            }
        }
        // ==========================================================
        // REGRA 2: GRAFICO M1 (Retracao nos primeiros 30s + Mercado Aberto = 2 min)
        // ==========================================================
        else if (modoTempo.equals("M1")) {
            expiracaoFinal = mercadoAberto ? 120 : (60 - seg);
            if (!mercadoAberto && expiracaoFinal < 25) expiracaoFinal = 60;

            // Somente gera sinal dentro dos primeiros 30 segundos da vela (:02 a :30)
            if (!leituraManual && (seg < 2 || seg > 30)) {
                exibirEstadoWait("M1: Aguardando abertura (00s a 30s)...");
                return;
            }

            if (alternancias >= 5) {
                exibirEstadoWait("M1 com muito ruido - aguardando...");
                return;
            }

            boolean tocouSuporte = (atualFundo > 0 && Math.abs(atualFundo - suporteY) <= zonaSR);
            boolean tocouResistencia = (atualTopo > 0 && Math.abs(atualTopo - resistenciaY) <= zonaSR);
            boolean pavioInferiorForte = (atualFundo - atualY) > (alturaVelaAtual * 0.36);
            boolean pavioSuperiorForte = (atualY - atualTopo) > (alturaVelaAtual * 0.36);

            // Retracao dentro dos primeiros 30s em suporte/resistencia ou a favor da tendencia forte
            if (tocouSuporte && pavioInferiorForte && (forteAlta || trendStr.equals("Alta") || toquesSuporte >= 2)) {
                direcaoEncontrada = "COMPRA";
                padrao = mercadoAberto ? "Retracao Sup (2m)" : "Retracao Sup (M1)";
                score = forteAlta ? 92 : 84;
            } else if (tocouResistencia && pavioSuperiorForte && (forteBaixa || trendStr.equals("Baixa") || toquesResistencia >= 2)) {
                direcaoEncontrada = "VENDA";
                padrao = mercadoAberto ? "Retracao Res (2m)" : "Retracao Res (M1)";
                score = forteBaixa ? 92 : 84;
            } else if (forteAlta && dirAtual == 1 && dirAnt == 1 && seg <= 20) {
                direcaoEncontrada = "COMPRA";
                padrao = mercadoAberto ? "Impulso Alta (2m)" : "Impulso Alta (M1)";
                score = 83;
            } else if (forteBaixa && dirAtual == -1 && dirAnt == -1 && seg <= 20) {
                direcaoEncontrada = "VENDA";
                padrao = mercadoAberto ? "Impulso Baixa (2m)" : "Impulso Baixa (M1)";
                score = 83;
            }
        }
        // ==========================================================
        // REGRA 3: GRAFICO M5 (S/R Forte, Pullback, Vela de Forca, Retracao)
        // ==========================================================
        else if (modoTempo.equals("M5")) {
            int restoMin = min % 5;
            int segsRestantesVelaM5 = ((4 - restoMin) * 60) + (60 - seg);
            expiracaoFinal = segsRestantesVelaM5;

            if (!leituraManual && (segsRestantesVelaM5 < 75 || segsRestantesVelaM5 > 275)) {
                exibirEstadoWait("M5: Fora da janela ideal da vela...");
                return;
            }

            boolean tocouSuporteForte = (toquesSuporte >= 2 && atualFundo > 0 && Math.abs(atualFundo - suporteY) <= zonaSR);
            boolean tocouResistenciaForte = (toquesResistencia >= 2 && atualTopo > 0 && Math.abs(atualTopo - resistenciaY) <= zonaSR);
            boolean pavioInferior = (atualFundo - atualY) > (alturaVelaAtual * 0.34);
            boolean pavioSuperior = (atualY - atualTopo) > (alturaVelaAtual * 0.34);
            boolean velaForca = corpoPx.get(idxAtual) > (corpoPx.get(idxAnt) * 1.35);

            // 1. Retracao em Suporte/Resistencia Forte
            if (tocouSuporteForte && pavioInferior) {
                direcaoEncontrada = "COMPRA";
                padrao = "S&R Forte + Retracao";
                score = 91;
            } else if (tocouResistenciaForte && pavioSuperior) {
                direcaoEncontrada = "VENDA";
                padrao = "S&R Forte + Retracao";
                score = 91;
            }
            // 2. Pullback a favor da tendencia forte
            else if (forteAlta && dirAnt == -1 && dirAtual == 1 && pavioInferior) {
                direcaoEncontrada = "COMPRA";
                padrao = "Pullback Alta M5";
                score = 87;
            } else if (forteBaixa && dirAnt == 1 && dirAtual == -1 && pavioSuperior) {
                direcaoEncontrada = "VENDA";
                padrao = "Pullback Baixa M5";
                score = 87;
            }
            // 3. Vela de Forca rompendo a favor da tendencia
            else if (forteAlta && velaForca && dirAtual == 1 && dirAnt == 1) {
                direcaoEncontrada = "COMPRA";
                padrao = "Vela de Forca Alta";
                score = 84;
            } else if (forteBaixa && velaForca && dirAtual == -1 && dirAnt == -1) {
                direcaoEncontrada = "VENDA";
                padrao = "Vela de Forca Baixa";
                score = 84;
            }
        }

        // Validacao com IA Cloud Online (Gemini)
        if (!direcaoEncontrada.isEmpty() && GEMINI_API_KEY != null && !GEMINI_API_KEY.trim().isEmpty()) {
            long agora = System.currentTimeMillis();
            if (agora - ultimaChamadaIAMs > 10000) {
                ultimaChamadaIAMs = agora;
                consultarGeminiCloud(area, direcaoEncontrada, modoTempo, padrao);
            }
            if (parecerIACloud.equals("NO")) {
                framesConfirmados = 0;
                direcaoCandidata = "";
                exibirEstadoWait("IA bloqueou sinal fraco - aguardando...");
                return;
            } else if (parecerIACloud.equals("YES")) {
                score = Math.min(97, score + 4);
            }
        }

        if (direcaoEncontrada.isEmpty() || score < 78) {
            framesConfirmados = 0;
            direcaoCandidata = "";
            exibirEstadoWait("Sem sinal claro - aguardando...");
            return;
        }

        if (direcaoEncontrada.equals(direcaoCandidata)) {
            framesConfirmados++;
        } else {
            direcaoCandidata = direcaoEncontrada;
            framesConfirmados = 1;
        }

        txtPattern.setText(padrao);
        txtQuality.setText(score >= 88 ? "Muito Alta" : "Alta");
        txtQuality.setTextColor(Color.parseColor("#00E676"));
        barraForca.setProgress(score);
        txtForcaValor.setText(score + "%");

        int exigido = leituraManual ? 1 : 2;
        if (framesConfirmados < exigido) {
            exibirEstadoScanning("Confirmando " + padrao + " (" + framesConfirmados + "/" + exigido + ")");
            return;
        }

        // DISPARA O SINAL E TRAVA O PONTO DE ENTRADA DA CORRETORA
        sinalTravado = true;
        direcaoOperacaoAtual = direcaoEncontrada;
        jaContabilizouOperacao = false;
        linhaPrecoEntradaY = detectarLinhaPrecoCorretoraY(fullBitmap);
        if (linhaPrecoEntradaY == 0) {
            linhaPrecoEntradaY = offsetY + atualY;
        }
        segundosRestantes = expiracaoFinal;

        if (direcaoEncontrada.equals("COMPRA")) {
            visorBox.setBackground(criarGradiente("#083B24", "#0F6B3E", "#00E676", 18));
            txtPrincipal.setText("COMPRA");
            txtPrincipal.setTextColor(Color.parseColor("#00E676"));
        } else {
            visorBox.setBackground(criarGradiente("#3B0D14", "#6E1824", "#FF5252", 18));
            txtPrincipal.setText("VENDA");
            txtPrincipal.setTextColor(Color.parseColor("#FF5252"));
        }
        String infoExp = (modoTempo.equals("M1") && mercadoAberto) ? "Exp: 2 min (Mercado Aberto)" : "Exp: " + expiracaoFinal + "s";
        txtSub.setText("Entre agora - " + infoExp);
    }

    private void consultarGeminiCloud(Bitmap area, String direcaoSugerida, String timeframe, String padrao) {
        Bitmap copy = area.copy(Bitmap.Config.ARGB_8888, false);
        iaExecutor.execute(() -> {
            try {
                Bitmap reduzida = Bitmap.createScaledBitmap(copy, 380, 250, true);
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                reduzida.compress(Bitmap.CompressFormat.JPEG, 72, baos);
                String base64Img = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);
                reduzida.recycle();
                copy.recycle();

                String prompt = "Analyze this candlestick chart on " + timeframe + ". Pattern detected: " + padrao
                        + ". Is a " + direcaoSugerida + " entry safe against noise and false breakout? Reply ONLY YES or NO.";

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

                JSONObject content = new JSONObject();
                content.put("parts", parts);

                JSONArray contents = new JSONArray();
                contents.put(content);

                JSONObject body = new JSONObject();
                body.put("contents", contents);

                String host = "generativelanguage" + ".googleapis.com";
                String path = "/v1beta/models/gemini-2.5-flash:generateContent?key=";
                URL url = new URL("https://" + host + path + GEMINI_API_KEY.trim());
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setConnectTimeout(4000);
                conn.setReadTimeout(4000);
                conn.setDoOutput(true);

                try (OutputStream os = conn.getOutputStream()) {
                    os.write(body.toString().getBytes(StandardCharsets.UTF_8));
                }

                if (conn.getResponseCode() == 200) {
                    Scanner sc = new Scanner(conn.getInputStream(), StandardCharsets.UTF_8.name());
                    String delim = String.valueOf((char) 92) + "A";
                    String resp = sc.useDelimiter(delim).hasNext() ? sc.next() : "";
                    sc.close();
                    String upper = resp.toUpperCase(Locale.ROOT);
                    if (upper.contains("NO")) {
                        parecerIACloud = "NO";
                    } else if (upper.contains("YES")) {
                        parecerIACloud = "YES";
                    }
                }
            } catch (Exception ignored) {
            }
        });
    }

    @Override
    public void onDestroy() {
        escaneandoAuto = false;
        sinalTravado = false;
        iaExecutor.shutdownNow();
        if (rootView != null && windowManager != null) {
            windowManager.removeView(rootView);
        }
        if (virtualDisplay != null) {
            virtualDisplay.release();
        }
        if (mediaProjection != null) {
            mediaProjection.stop();
        }
        super.onDestroy();
    }
}
