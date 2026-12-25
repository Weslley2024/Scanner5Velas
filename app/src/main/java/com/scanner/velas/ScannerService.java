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
    private TextView txtRelogio, txtLiveBadge, txtWins, txtLosses, txtAtivo;
    private TextView txtPrincipal, txtSub, txtForcaValor;
    private TextView txtTrend, txtLastCandle, txtPattern, txtQuality;
    private Button btnAuto, btnScan, btn10s, btnM1, btnM5, btnMercado, btnPlacarModo;
    private ProgressBar barraForca;

    private MediaProjection mediaProjection;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private int screenWidth, screenHeight, screenDensity;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService iaExecutor = Executors.newSingleThreadExecutor();

    private boolean escaneandoAuto = false;
    private boolean sinalTravado = false;
    private boolean emCooldown = false;
    private boolean mercadoAberto = false;
    private boolean placarAutomatico = true;

    private int segundosRestantes = 0;
    private int segundosCooldown = 0;
    private int tempoExpiracaoAtual = 60;
    private String modoTempo = "M1";

    private int wins = 0;
    private int losses = 0;
    private int precoEntradaY = 0;
    private String direcaoOperacaoAtual = "";
    private boolean jaContabilizouOperacao = false;

    private int framesConfirmados = 0;
    private String direcaoCandidata = "";
    private int scanStep = 0;
    private String parecerIACloud = "";
    private String corretoraDetectada = "UNIVERSAL";
    private String parDetectado = "DETECTANDO PAR...";
    private long ultimaChamadaIAMs = 0;

    private int chartX = 0, chartY = 0, chartW = 0, chartH = 0;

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
        NotificationChannel channel = new NotificationChannel("scanner_kestrel", "Kestrel AI Universal", NotificationManager.IMPORTANCE_LOW);
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
        Notification notification = new Notification.Builder(this, "scanner_kestrel")
                .setContentTitle("KESTREL IA UNIVERSAL ATIVO")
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
        if (imageReader != null) imageReader.close();
        if (virtualDisplay != null) virtualDisplay.release();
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

        int larguraPainel = 510;

        // CARD SUPERIOR: PLACAR + CONTROLE AUTO/MANUAL
        LinearLayout cardPlacar = new LinearLayout(this);
        cardPlacar.setOrientation(LinearLayout.VERTICAL);
        cardPlacar.setBackground(criarCard("#F20B1317", "#1B3B3B", 22));
        cardPlacar.setPadding(12, 8, 12, 8);
        LinearLayout.LayoutParams cardPlacarLp = new LinearLayout.LayoutParams(larguraPainel, LinearLayout.LayoutParams.WRAP_CONTENT);
        cardPlacarLp.setMargins(0, 0, 0, 6);
        cardPlacar.setLayoutParams(cardPlacarLp);

        LinearLayout rowNumeros = new LinearLayout(this);
        rowNumeros.setOrientation(LinearLayout.HORIZONTAL);
        rowNumeros.setGravity(Gravity.CENTER_VERTICAL);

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

        rowNumeros.addView(colWins);
        rowNumeros.addView(divisor);
        rowNumeros.addView(colLosses);
        cardPlacar.addView(rowNumeros);

        // Botoes do placar: +WIN | +LOSS | AUTO/MANUAL | ZERAR
        LinearLayout rowBotoesPlacar = new LinearLayout(this);
        rowBotoesPlacar.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rbpLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rbpLp.setMargins(0, 6, 0, 0);
        rowBotoesPlacar.setLayoutParams(rbpLp);

        Button btnAddWin = criarBotaoPequeno("+WIN", "#0F3D28", "#00E676");
        btnAddWin.setOnClickListener(v -> { wins++; atualizarPlacar(); });

        Button btnAddLoss = criarBotaoPequeno("+LOSS", "#42141B", "#FF5252");
        btnAddLoss.setOnClickListener(v -> { losses++; atualizarPlacar(); });

        btnPlacarModo = criarBotaoPequeno("PLACAR:AUTO", "#122B36", "#00E5FF");
        btnPlacarModo.setOnClickListener(v -> {
            placarAutomatico = !placarAutomatico;
            btnPlacarModo.setText(placarAutomatico ? "PLACAR:AUTO" : "PLACAR:MAN");
            btnPlacarModo.setBackground(criarCard(placarAutomatico ? "#122B36" : "#332810", placarAutomatico ? "#00E5FF" : "#FFD600", 8));
        });

        Button btnZerar = criarBotaoPequeno("ZERAR", "#1B2832", "#455A64");
        btnZerar.setOnClickListener(v -> { wins = 0; losses = 0; atualizarPlacar(); });

        LinearLayout.LayoutParams bp1 = new LinearLayout.LayoutParams(0, 40, 1f);
        LinearLayout.LayoutParams bp2 = new LinearLayout.LayoutParams(0, 40, 1f);
        bp2.setMargins(4, 0, 4, 0);
        LinearLayout.LayoutParams bp3 = new LinearLayout.LayoutParams(0, 40, 1.35f);
        LinearLayout.LayoutParams bp4 = new LinearLayout.LayoutParams(0, 40, 1f);
        bp4.setMargins(4, 0, 0, 0);

        rowBotoesPlacar.addView(btnAddWin, bp1);
        rowBotoesPlacar.addView(btnAddLoss, bp2);
        rowBotoesPlacar.addView(btnPlacarModo, bp3);
        rowBotoesPlacar.addView(btnZerar, bp4);
        cardPlacar.addView(rowBotoesPlacar);
        rootView.addView(cardPlacar);

        // CARD PRINCIPAL
        LinearLayout painel = new LinearLayout(this);
        painel.setOrientation(LinearLayout.VERTICAL);
        painel.setBackground(criarCard("#F20B1317", "#1B3B3B", 24));
        painel.setPadding(14, 10, 14, 12);
        painel.setLayoutParams(new LinearLayout.LayoutParams(larguraPainel, LinearLayout.LayoutParams.WRAP_CONTENT));

        // TOPO: KESTREL + LIVE + BOTAO X VERMELHO
        LinearLayout topo = new LinearLayout(this);
        topo.setOrientation(LinearLayout.HORIZONTAL);
        topo.setGravity(Gravity.CENTER_VERTICAL);

        TextView marca = new TextView(this);
        marca.setText("KESTREL IA");
        marca.setTextColor(Color.WHITE);
        marca.setTextSize(10);
        marca.setTypeface(null, Typeface.BOLD);
        marca.setSingleLine(true);
        marca.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        txtLiveBadge = new TextView(this);
        txtLiveBadge.setText("AO VIVO");
        txtLiveBadge.setTextColor(Color.parseColor("#00E676"));
        txtLiveBadge.setTextSize(8);
        txtLiveBadge.setTypeface(null, Typeface.BOLD);
        txtLiveBadge.setBackground(criarCard("#0B2920", "#00E676", 8));
        txtLiveBadge.setPadding(8, 3, 8, 3);

        Button btnFechar = new Button(this);
        btnFechar.setText("X");
        btnFechar.setTextColor(Color.WHITE);
        btnFechar.setTextSize(11);
        btnFechar.setPadding(0, 0, 0, 0);
        btnFechar.setTypeface(null, Typeface.BOLD);
        btnFechar.setBackground(criarCard("#6E1420", "#FF5252", 10));
        LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(48, 44);
        fLp.setMargins(8, 0, 0, 0);
        btnFechar.setLayoutParams(fLp);
        btnFechar.setOnClickListener(v -> stopSelf());

        topo.addView(marca);
        topo.addView(txtLiveBadge);
        topo.addView(btnFechar);
        painel.addView(topo);

        // ABA SEPARADA EXCLUSIVA PARA O PAR DE MOEDA E CORRETORA
        LinearLayout abaAtivo = new LinearLayout(this);
        abaAtivo.setOrientation(LinearLayout.HORIZONTAL);
        abaAtivo.setGravity(Gravity.CENTER_VERTICAL);
        abaAtivo.setBackground(criarCard("#10222B", "#1E3F4F", 10));
        abaAtivo.setPadding(10, 5, 10, 5);
        LinearLayout.LayoutParams aaLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        aaLp.setMargins(0, 6, 0, 6);
        abaAtivo.setLayoutParams(aaLp);

        txtAtivo = new TextView(this);
        txtAtivo.setText("ATIVO: DETECTANDO PAR...");
        txtAtivo.setTextColor(Color.parseColor("#00E5FF"));
        txtAtivo.setTextSize(9);
        txtAtivo.setTypeface(null, Typeface.BOLD);
        txtAtivo.setSingleLine(true);
        abaAtivo.addView(txtAtivo);
        painel.addView(abaAtivo);

        // VISOR CENTRAL (PRE-ALERTA / COMPRA / VENDA / AGUARDANDO)
        visorBox = new LinearLayout(this);
        visorBox.setOrientation(LinearLayout.VERTICAL);
        visorBox.setGravity(Gravity.CENTER);
        visorBox.setBackground(criarGradiente("#0E2A32", "#123D46", "#00E5FF", 16));
        visorBox.setPadding(10, 12, 10, 12);

        txtPrincipal = new TextView(this);
        txtPrincipal.setText("AGUARDANDO");
        txtPrincipal.setTextColor(Color.WHITE);
        txtPrincipal.setTextSize(19);
        txtPrincipal.setTypeface(null, Typeface.BOLD);
        txtPrincipal.setGravity(Gravity.CENTER);
        txtPrincipal.setSingleLine(true);

        txtSub = new TextView(this);
        txtSub.setText("Analisando fluxo e suporte/resistencia...");
        txtSub.setTextColor(Color.parseColor("#B0C4CE"));
        txtSub.setTextSize(9);
        txtSub.setGravity(Gravity.CENTER);

        visorBox.addView(txtPrincipal);
        visorBox.addView(txtSub);
        painel.addView(visorBox);

        // BARRA DE FORCA DO SINAL
        LinearLayout rowForca = new LinearLayout(this);
        rowForca.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rfLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rfLp.setMargins(2, 7, 2, 2);
        rowForca.setLayoutParams(rfLp);

        TextView lblForca = new TextView(this);
        lblForca.setText("Forca da vela / sinal");
        lblForca.setTextColor(Color.parseColor("#8FA3B0"));
        lblForca.setTextSize(8);
        lblForca.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        txtForcaValor = new TextView(this);
        txtForcaValor.setText("0%");
        txtForcaValor.setTextColor(Color.parseColor("#00E676"));
        txtForcaValor.setTextSize(9);
        txtForcaValor.setTypeface(null, Typeface.BOLD);

        rowForca.addView(lblForca);
        rowForca.addView(txtForcaValor);
        painel.addView(rowForca);

        barraForca = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        barraForca.setMax(100);
        barraForca.setProgress(0);
        painel.addView(barraForca);

        // RELOGIO EM DESTAQUE LOGO ABAIXO DA FORCA DA VELA
        LinearLayout boxRelogio = new LinearLayout(this);
        boxRelogio.setOrientation(LinearLayout.HORIZONTAL);
        boxRelogio.setGravity(Gravity.CENTER);
        boxRelogio.setBackground(criarCard("#0D242E", "#00E5FF", 10));
        boxRelogio.setPadding(8, 4, 8, 4);
        LinearLayout.LayoutParams brLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        brLp.setMargins(0, 5, 0, 5);
        boxRelogio.setLayoutParams(brLp);

        txtRelogio = new TextView(this);
        txtRelogio.setText("RELOGIO: 00:00:00");
        txtRelogio.setTextColor(Color.parseColor("#00E5FF"));
        txtRelogio.setTextSize(11);
        txtRelogio.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        boxRelogio.addView(txtRelogio);
        painel.addView(boxRelogio);

        // GRADE 2x2 DIAGNOSTICO
        LinearLayout grid1 = new LinearLayout(this);
        grid1.setOrientation(LinearLayout.HORIZONTAL);
        txtTrend = criarCardDiagnostico(grid1, "Tendencia", "Neutra");
        txtLastCandle = criarCardDiagnostico(grid1, "Ultima vela", "--");
        painel.addView(grid1);

        LinearLayout grid2 = new LinearLayout(this);
        grid2.setOrientation(LinearLayout.HORIZONTAL);
        txtPattern = criarCardDiagnostico(grid2, "Padrao", "Nenhum");
        txtQuality = criarCardDiagnostico(grid2, "Qualidade", "Baixa");
        painel.addView(grid2);

        // BOTOES: ESCANEAR + AUTO
        LinearLayout rowBotoes = new LinearLayout(this);
        rowBotoes.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rbLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rbLp.setMargins(0, 8, 0, 6);
        rowBotoes.setLayoutParams(rbLp);

        btnScan = new Button(this);
        btnScan.setText("ESCANEAR");
        btnScan.setTextColor(Color.WHITE);
        btnScan.setTextSize(10);
        btnScan.setPadding(0, 0, 0, 0);
        btnScan.setTypeface(null, Typeface.BOLD);
        btnScan.setBackground(criarGradiente("#11404A", "#195B69", "#00E5FF", 14));
        btnScan.setLayoutParams(new LinearLayout.LayoutParams(0, 60, 1.3f));
        btnScan.setOnClickListener(v -> {
            sinalTravado = false;
            emCooldown = false;
            framesConfirmados = 0;
            direcaoCandidata = "";
            parecerIACloud = "";
            exibirEstadoScanning("Escaneando grafico agora...");
            capturarEAnalisar(true);
        });

        btnAuto = new Button(this);
        btnAuto.setText("AUTO: OFF");
        btnAuto.setTextColor(Color.WHITE);
        btnAuto.setTextSize(9);
        btnAuto.setPadding(0, 0, 0, 0);
        btnAuto.setTypeface(null, Typeface.BOLD);
        btnAuto.setBackground(criarCard("#16232B", "#2B404E", 14));
        LinearLayout.LayoutParams autoLp = new LinearLayout.LayoutParams(0, 60, 1f);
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
                exibirEstadoWait("Modo automatico pausado.");
            }
        });

        rowBotoes.addView(btnScan);
        rowBotoes.addView(btnAuto);
        painel.addView(rowBotoes);

        // BARRA DE TIMEFRAME + SELETOR OTC / MERCADO ABERTO
        LinearLayout rowTempo = new LinearLayout(this);
        rowTempo.setOrientation(LinearLayout.HORIZONTAL);
        btn10s = criarBotaoTempo("10s", false);
        btnM1 = criarBotaoTempo("M1", true);
        btnM5 = criarBotaoTempo("M5", false);
        btnMercado = criarBotaoPequeno("OTC", "#132029", "#00E5FF");

        btn10s.setOnClickListener(v -> selecionarTempo("10s", 10));
        btnM1.setOnClickListener(v -> selecionarTempo("M1", obterExpiracaoM1()));
        btnM5.setOnClickListener(v -> selecionarTempo("M5", 300));
        btnMercado.setOnClickListener(v -> {
            mercadoAberto = !mercadoAberto;
            btnMercado.setText(mercadoAberto ? "ABERTO" : "OTC");
            btnMercado.setBackground(criarCard(mercadoAberto ? "#33260D" : "#132029", mercadoAberto ? "#FFD600" : "#00E5FF", 8));
            if (modoTempo.equals("M1")) {
                tempoExpiracaoAtual = obterExpiracaoM1();
                String avisoM1 = (tempoExpiracaoAtual == 120) ? "M1 ABERTO (Pocket 2 min)" : "M1 ABERTO (1 min)";
                exibirEstadoWait(avisoM1);
            }
        });

        LinearLayout.LayoutParams tp1 = new LinearLayout.LayoutParams(0, 44, 1f);
        LinearLayout.LayoutParams tp2 = new LinearLayout.LayoutParams(0, 44, 1f);
        tp2.setMargins(4, 0, 4, 0);
        LinearLayout.LayoutParams tp3 = new LinearLayout.LayoutParams(0, 44, 1f);
        LinearLayout.LayoutParams tp4 = new LinearLayout.LayoutParams(0, 44, 1.25f);
        tp4.setMargins(6, 0, 0, 0);

        rowTempo.addView(btn10s, tp1);
        rowTempo.addView(btnM1, tp2);
        rowTempo.addView(btnM5, tp3);
        rowTempo.addView(btnMercado, tp4);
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
        params.x = 16;
        params.y = 110;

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

    private int obterExpiracaoM1() {
        if (!mercadoAberto) return 60;
        if (corretoraDetectada.contains("POCKET")) return 120;
        return 60;
    }

    private Button criarBotaoPequeno(String texto, String fundo, String borda) {
        Button b = new Button(this);
        b.setText(texto);
        b.setTextColor(Color.WHITE);
        b.setTextSize(8);
        b.setPadding(0, 0, 0, 0);
        b.setTypeface(null, Typeface.BOLD);
        b.setBackground(criarCard(fundo, borda, 8));
        return b;
    }

    private TextView criarCardDiagnostico(LinearLayout linha, String titulo, String valorInicial) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(criarCard("#111D24", "#1C313D", 12));
        box.setPadding(8, 5, 8, 5);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(2, 4, 2, 0);
        box.setLayoutParams(lp);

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

        box.addView(lbl);
        box.addView(val);
        linha.addView(box);
        return val;
    }

    private Button criarBotaoTempo(String texto, boolean ativo) {
        Button b = new Button(this);
        b.setText(texto);
        b.setTextSize(9);
        b.setPadding(0, 0, 0, 0);
        b.setTypeface(null, Typeface.BOLD);
        b.setTextColor(ativo ? Color.BLACK : Color.WHITE);
        b.setBackground(criarCard(ativo ? "#00E676" : "#132029", "#243B4A", 8));
        return b;
    }

    private void selecionarTempo(String modo, int segundosExpiracao) {
        modoTempo = modo;
        tempoExpiracaoAtual = segundosExpiracao;
        sinalTravado = false;
        emCooldown = false;
        framesConfirmados = 0;
        direcaoCandidata = "";

        btn10s.setBackground(criarCard(modo.equals("10s") ? "#00E676" : "#132029", "#243B4A", 8));
        btn10s.setTextColor(modo.equals("10s") ? Color.BLACK : Color.WHITE);

        btnM1.setBackground(criarCard(modo.equals("M1") ? "#00E676" : "#132029", "#243B4A", 8));
        btnM1.setTextColor(modo.equals("M1") ? Color.BLACK : Color.WHITE);

        btnM5.setBackground(criarCard(modo.equals("M5") ? "#00E676" : "#132029", "#243B4A", 8));
        btnM5.setTextColor(modo.equals("M5") ? Color.BLACK : Color.WHITE);

        String info = modoTempo.equals("M1") && tempoExpiracaoAtual == 120
                ? "M1 Aberto (Pocket 2 min)"
                : "Modo " + modoTempo + " pronto";
        exibirEstadoWait(info);
    }

    private void atualizarPlacar() {
        txtWins.setText(String.valueOf(wins));
        txtLosses.setText(String.valueOf(losses));
    }

    private void exibirEstadoScanning(String detalhe) {
        visorBox.setBackground(criarGradiente("#0D2B33", "#113C44", "#00E5FF", 16));
        String pontos = (scanStep % 3 == 0) ? "." : ((scanStep % 3 == 1) ? ".." : "...");
        scanStep++;
        txtPrincipal.setText("ESCANEANDO" + pontos);
        txtPrincipal.setTextColor(Color.parseColor("#00E5FF"));
        txtSub.setText(detalhe);
    }

    private void exibirEstadoPreAlerta(String direcao, int segFaltando, String motivo) {
        visorBox.setBackground(criarGradiente("#382A08", "#5E470D", "#FFD600", 16));
        txtPrincipal.setText("PREPARE " + direcao);
        txtPrincipal.setTextColor(Color.parseColor("#FFD600"));
        txtSub.setText(motivo + " - Entre em 00:0" + Math.max(1, segFaltando));
    }

    private void exibirEstadoWait(String motivo) {
        visorBox.setBackground(criarCard("#121C24", "#243846", 16));
        txtPrincipal.setText("AGUARDANDO");
        txtPrincipal.setTextColor(Color.parseColor("#CFD8DC"));
        txtSub.setText(motivo);
        barraForca.setProgress(0);
        txtForcaValor.setText("0%");
        txtPattern.setText("Nenhum");
        txtQuality.setText("Baixa");
        txtQuality.setTextColor(Color.parseColor("#90A4AE"));
    }

    private void iniciarRelogioEControle() {
        final SimpleDateFormat sdf = new SimpleDateFormat("HH:mm:ss", Locale.getDefault());
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (txtRelogio != null) {
                    txtRelogio.setText("RELOGIO: " + sdf.format(new Date()));
                }

                if (sinalTravado && segundosRestantes > 0) {
                    segundosRestantes--;
                    if (segundosRestantes > tempoExpiracaoAtual) {
                        int aviso = segundosRestantes - tempoExpiracaoAtual;
                        txtSub.setText("Entre em 00:0" + aviso + " (" + tempoExpiracaoAtual + "s)");
                    } else {
                        txtSub.setText("Operacao (" + modoTempo + ") - " + segundosRestantes + "s");
                    }

                    if (segundosRestantes == 0) {
                        if (placarAutomatico) {
                            verificarResultadoOperacaoUniversal();
                        }
                        sinalTravado = false;
                        emCooldown = true;
                        segundosCooldown = modoTempo.equals("M5") ? 25 : (modoTempo.equals("M1") ? 12 : 5);
                        exibirEstadoWait("Pausa " + segundosCooldown + "s - evitando ruido");
                    }
                } else if (emCooldown && segundosCooldown > 0) {
                    segundosCooldown--;
                    txtSub.setText("Aguardando proxima vela (" + segundosCooldown + "s)...");
                    if (segundosCooldown == 0) {
                        emCooldown = false;
                        framesConfirmados = 0;
                        direcaoCandidata = "";
                        exibirEstadoWait("Analisando fluxo e suporte/resistencia...");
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
        if (rootView == null || rootView.getWidth() == 0) return false;
        int[] loc = new int[2];
        rootView.getLocationOnScreen(loc);
        return (px >= loc[0] - 8 && px <= loc[0] + rootView.getWidth() + 8
                && py >= loc[1] - 8 && py <= loc[1] + rootView.getHeight() + 8);
    }

    // Detector universal de cores de vela (funciona em Pocket Option, Quotex, IQ Option, Exnova, Binomo)
    private int classificarCorVela(int r, int g, int b) {
        // Verde / Ciano / Turquesa (Alta)
        if ((g > r + 22 && g > b + 15) || (g > r + 25 && b > r + 20 && (g + b) > 170)) {
            return 1;
        }
        // Vermelho / Rosa / Laranja intenso (Baixa)
        if ((r > g + 22 && r > b + 15) || (r > g + 25 && b > g + 15 && r > 130)) {
            return -1;
        }
        return 0;
    }

    // Auto-detecta a area real do grafico em modo Retrato (em pe) ou Paisagem (deitado)
    private void detectarAreaGraficoUniversal(Bitmap full) {
        int fw = full.getWidth();
        int fh = full.getHeight();
        boolean retrato = fh > fw;

        int xIni = retrato ? (int) (fw * 0.04) : (int) (fw * 0.05);
        int xFim = retrato ? (int) (fw * 0.88) : (int) (fw * 0.72);
        int yIni = retrato ? (int) (fh * 0.22) : (int) (fh * 0.16);
        int yFim = retrato ? (int) (fh * 0.74) : (int) (fh * 0.82);

        int minX = xFim, maxX = xIni, minY = yFim, maxY = yIni;
        int encontrados = 0;

        for (int x = xIni; x < xFim; x += 6) {
            for (int y = yIni; y < yFim; y += 6) {
                if (estaDentroDoPainel(x, y)) continue;
                int p = full.getPixel(x, y);
                if (classificarCorVela(Color.red(p), Color.green(p), Color.blue(p)) != 0) {
                    if (x < minX) minX = x;
                    if (x > maxX) maxX = x;
                    if (y < minY) minY = y;
                    if (y > maxY) maxY = y;
                    encontrados++;
                }
            }
        }

        if (encontrados > 25 && (maxX - minX) > 120 && (maxY - minY) > 120) {
            chartX = Math.max(xIni, minX - 16);
            chartY = Math.max(yIni, minY - 24);
            chartW = Math.min(xFim - chartX, (maxX - minX) + 32);
            chartH = Math.min(yFim - chartY, (maxY - minY) + 48);
        } else {
            chartX = xIni;
            chartY = yIni;
            chartW = xFim - xIni;
            chartH = yFim - yIni;
        }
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

            detectarAreaGraficoUniversal(fullBitmap);

            if (chartW > 60 && chartH > 60) {
                Bitmap recorte = Bitmap.createBitmap(fullBitmap, chartX, chartY, chartW, chartH);
                analisarGraficoUniversal(fullBitmap, recorte, leituraManual);
                recorte.recycle();
            }
            fullBitmap.recycle();
        } finally {
            image.close();
        }
    }

    private int[] medirUltimaVelaY(Bitmap full) {
        if (chartW <= 0 || chartH <= 0) return new int[]{0, 0};
        int xIni = chartX + (int) (chartW * 0.72);
        int xFim = chartX + chartW;
        int yIni = chartY;
        int yFim = chartY + chartH;

        int somaY = 0, count = 0, pxV = 0, pxR = 0;
        for (int x = xIni; x < xFim; x += 2) {
            for (int y = yIni; y < yFim; y += 2) {
                if (estaDentroDoPainel(x, y)) continue;
                int p = full.getPixel(x, y);
                int tipo = classificarCorVela(Color.red(p), Color.green(p), Color.blue(p));
                if (tipo != 0) {
                    if (tipo == 1) pxV++; else pxR++;
                    somaY += y;
                    count++;
                }
            }
        }
        int mediaY = count > 0 ? (somaY / count) : 0;
        int corDominante = (pxV >= pxR) ? 1 : -1;
        return new int[]{mediaY, corDominante};
    }

    private void verificarResultadoOperacaoUniversal() {
        if (jaContabilizouOperacao || precoEntradaY == 0 || imageReader == null) return;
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

            int[] leitura = medirUltimaVelaY(fullBitmap);
            int precoSaidaY = leitura[0];
            int corVelaFinal = leitura[1];
            fullBitmap.recycle();

            if (precoSaidaY == 0) return;

            jaContabilizouOperacao = true;
            if (direcaoOperacaoAtual.equals("COMPRA")) {
                if (precoSaidaY < precoEntradaY - 2 || (Math.abs(precoSaidaY - precoEntradaY) <= 4 && corVelaFinal == 1)) {
                    wins++;
                } else {
                    losses++;
                }
            } else if (direcaoOperacaoAtual.equals("VENDA")) {
                if (precoSaidaY > precoEntradaY + 2 || (Math.abs(precoSaidaY - precoEntradaY) <= 4 && corVelaFinal == -1)) {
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

    private void analisarGraficoUniversal(Bitmap fullScreen, Bitmap area, boolean leituraManual) {
        int largura = area.getWidth();
        int altura = area.getHeight();
        int colunas = 18;
        int fatia = Math.max(1, largura / colunas);

        SparseIntArray dir = new SparseIntArray();
        SparseIntArray centroY = new SparseIntArray();
        SparseIntArray topoY = new SparseIntArray();
        SparseIntArray fundoY = new SparseIntArray();

        int resistenciaY = altura;
        int suporteY = 0;
        int colunasAtivas = 0;

        for (int i = 0; i < colunas; i++) {
            int pxV = 0, pxR = 0, somaY = 0, totalPx = 0;
            int minY = altura, maxY = 0;

            for (int x = i * fatia + 1; x < Math.min(largura, (i + 1) * fatia - 1); x += 2) {
                for (int y = 4; y < altura - 4; y += 2) {
                    if (estaDentroDoPainel(chartX + x, chartY + y)) continue;
                    int p = area.getPixel(x, y);
                    int tipo = classificarCorVela(Color.red(p), Color.green(p), Color.blue(p));

                    if (tipo != 0) {
                        if (tipo == 1) pxV++;
                        else pxR++;
                        somaY += y;
                        totalPx++;
                        if (y < minY) minY = y;
                        if (y > maxY) maxY = y;
                    }
                }
            }

            if (totalPx > 4) {
                colunasAtivas++;
                dir.put(i, (pxV >= pxR) ? 1 : -1);
                centroY.put(i, somaY / totalPx);
                topoY.put(i, minY);
                fundoY.put(i, maxY);

                if (i < colunas - 2) {
                    if (minY < resistenciaY) resistenciaY = minY;
                    if (maxY > suporteY) suporteY = maxY;
                }
            }
        }

        // Consulta IA Cloud para detectar Corretora + Par de Moeda e validar padrao
        if (GEMINI_API_KEY != null && !GEMINI_API_KEY.trim().isEmpty()) {
            long agora = System.currentTimeMillis();
            if (agora - ultimaChamadaIAMs > 10000 || leituraManual) {
                ultimaChamadaIAMs = agora;
                consultarGeminiUniversal(fullScreen, direcaoCandidata, modoTempo);
            }
        }

        if (colunasAtivas < 5) {
            exibirEstadoWait("Grafico nao localizado - abra a corretora");
            return;
        }

        // Conta toques fortes em Suporte e Resistencia
        int margemSR = (int) (altura * 0.075);
        int toquesRes = 0, toquesSup = 0;
        for (int i = 0; i < colunas - 2; i++) {
            if (topoY.get(i) > 0 && Math.abs(topoY.get(i) - resistenciaY) <= margemSR) toquesRes++;
            if (fundoY.get(i) > 0 && Math.abs(fundoY.get(i) - suporteY) <= margemSR) toquesSup++;
        }

        // Tendencia Macro
        int yIni = 0, cIni = 0;
        for (int i = 2; i <= 6; i++) {
            if (centroY.get(i) > 0) { yIni += centroY.get(i); cIni++; }
        }
        int yFim = 0, cFim = 0;
        for (int i = 11; i <= 15; i++) {
            if (centroY.get(i) > 0) { yFim += centroY.get(i); cFim++; }
        }
        int inclinacao = (cIni > 0 && cFim > 0) ? (yIni / cIni) - (yFim / cFim) : 0;

        String trendStr = "Neutra";
        if (inclinacao > (altura * 0.055)) trendStr = "Alta Forte";
        else if (inclinacao < -(altura * 0.055)) trendStr = "Baixa Forte";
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
        boolean altaVolatilidade = alturaVelaAtual > (altura * 0.42);

        txtLastCandle.setText(dirAtual == 1 ? "Alta" : (dirAtual == -1 ? "Baixa" : "--"));
        txtLastCandle.setTextColor(dirAtual == 1 ? Color.parseColor("#00E676") : Color.parseColor("#FF5252"));

        Calendar cal = Calendar.getInstance();
        int seg = cal.get(Calendar.SECOND);
        int min = cal.get(Calendar.MINUTE);

        String direcaoEncontrada = "";
        String padrao = "Nenhum";
        int score = 0;
        boolean gatilhoImediato = false;
        int segFaltandoPreAlerta = 0;

        if (modoTempo.equals("10s")) {
            if (!altaVolatilidade && trendStr.equals("Alta Forte") && dirAtual == 1 && dirAnt == 1 && dirAnt2 == 1) {
                direcaoEncontrada = "COMPRA";
                padrao = "Fluxo 10s Alta";
                score = 90;
                gatilhoImediato = true;
            } else if (!altaVolatilidade && trendStr.equals("Baixa Forte") && dirAtual == -1 && dirAnt == -1 && dirAnt2 == -1) {
                direcaoEncontrada = "VENDA";
                padrao = "Fluxo 10s Baixa";
                score = 90;
                gatilhoImediato = true;
            }
        } else if (modoTempo.equals("M1")) {
            tempoExpiracaoAtual = obterExpiracaoM1();
            boolean tocouSupForte = (atualFundo > 0 && Math.abs(atualFundo - suporteY) <= margemSR && toquesSup >= 2);
            boolean tocouResForte = (atualTopo > 0 && Math.abs(atualTopo - resistenciaY) <= margemSR && toquesRes >= 2);

            if (seg >= 2 && seg <= 30) {
                if (tocouSupForte && (atualFundo - atualY) > (alturaVelaAtual * 0.35)) {
                    direcaoEncontrada = "COMPRA";
                    padrao = "Retracao S/R Forte";
                    score = 91;
                    gatilhoImediato = true;
                } else if (tocouResForte && (atualY - atualTopo) > (alturaVelaAtual * 0.35)) {
                    direcaoEncontrada = "VENDA";
                    padrao = "Retracao S/R Forte";
                    score = 91;
                    gatilhoImediato = true;
                }
            }

            if (direcaoEncontrada.isEmpty() && !altaVolatilidade) {
                if (trendStr.equals("Alta Forte") && dirAtual == 1 && dirAnt == 1) {
                    direcaoEncontrada = "COMPRA";
                    padrao = "Fluxo Limpo M1";
                    score = 87;
                } else if (trendStr.equals("Baixa Forte") && dirAtual == -1 && dirAnt == -1) {
                    direcaoEncontrada = "VENDA";
                    padrao = "Fluxo Limpo M1";
                    score = 87;
                }

                if (!direcaoEncontrada.isEmpty()) {
                    if (seg >= 52 && seg <= 56) {
                        segFaltandoPreAlerta = 57 - seg;
                    } else if (seg >= 57 || leituraManual) {
                        gatilhoImediato = true;
                    }
                }
            }
        } else if (modoTempo.equals("M5")) {
            int restoMin = min % 5;
            boolean tocouSupForte = (atualFundo > 0 && Math.abs(atualFundo - suporteY) <= margemSR && toquesSup >= 2);
            boolean tocouResForte = (atualTopo > 0 && Math.abs(atualTopo - resistenciaY) <= margemSR && toquesRes >= 2);

            if (tocouSupForte && (atualFundo - atualY) > (alturaVelaAtual * 0.35)) {
                direcaoEncontrada = "COMPRA";
                padrao = "Retracao Sup. M5";
                score = 92;
            } else if (tocouResForte && (atualY - atualTopo) > (alturaVelaAtual * 0.35)) {
                direcaoEncontrada = "VENDA";
                padrao = "Retracao Res. M5";
                score = 92;
            } else if (trendStr.equals("Alta Forte") && dirAtual == 1 && dirAnt == -1 && atualFundo <= (suporteY + margemSR * 2)) {
                direcaoEncontrada = "COMPRA";
                padrao = "Pullback Alta M5";
                score = 89;
            } else if (trendStr.equals("Baixa Forte") && dirAtual == -1 && dirAnt == 1 && atualTopo >= (resistenciaY - margemSR * 2)) {
                direcaoEncontrada = "VENDA";
                padrao = "Pullback Baixa M5";
                score = 89;
            } else if (!altaVolatilidade && trendStr.equals("Alta Forte") && dirAtual == 1 && dirAnt == 1) {
                direcaoEncontrada = "COMPRA";
                padrao = "Vela Forca M5";
                score = 86;
            } else if (!altaVolatilidade && trendStr.equals("Baixa Forte") && dirAtual == -1 && dirAnt == -1) {
                direcaoEncontrada = "VENDA";
                padrao = "Vela Forca M5";
                score = 86;
            }

            if (!direcaoEncontrada.isEmpty()) {
                int tempoFaltandoM5 = ((4 - restoMin) * 60) + (60 - seg);
                if (tempoFaltandoM5 >= 45 || leituraManual) {
                    gatilhoImediato = true;
                    tempoExpiracaoAtual = Math.max(60, tempoFaltandoM5);
                } else if (tempoFaltandoM5 <= 8 && tempoFaltandoM5 >= 3) {
                    segFaltandoPreAlerta = tempoFaltandoM5;
                }
            }
        }

        if (!direcaoEncontrada.isEmpty() && parecerIACloud.equals("NO")) {
            exibirEstadoWait("IA bloqueou sinal de risco - aguardando");
            return;
        } else if (!direcaoEncontrada.isEmpty() && parecerIACloud.equals("YES")) {
            score = Math.min(97, score + 4);
        }

        if (direcaoEncontrada.isEmpty() || score < 80) {
            framesConfirmados = 0;
            direcaoCandidata = "";
            exibirEstadoWait(altaVolatilidade ? "Alta volatilidade - evitando loss" : "Aguardando S/R forte ou fluxo limpo...");
            return;
        }

        direcaoCandidata = direcaoEncontrada;
        txtPattern.setText(padrao);
        txtQuality.setText(score >= 90 ? "Alta" : "Media");
        txtQuality.setTextColor(score >= 90 ? Color.parseColor("#00E676") : Color.parseColor("#FFD600"));
        barraForca.setProgress(score);
        txtForcaValor.setText(score + "%");

        if (segFaltandoPreAlerta > 0 && !gatilhoImediato) {
            exibirEstadoPreAlerta(direcaoEncontrada, segFaltandoPreAlerta, padrao);
            return;
        }

        if (!gatilhoImediato) {
            exibirEstadoScanning("Confirmado " + padrao + " - aguardando janela");
            return;
        }

        // DISPARA SINAL DEFINITIVO E REGISTRA ENTRADA
        sinalTravado = true;
        direcaoOperacaoAtual = direcaoEncontrada;
        jaContabilizouOperacao = false;
        precoEntradaY = chartY + atualY;
        segundosRestantes = tempoExpiracaoAtual + 2;

        if (direcaoEncontrada.equals("COMPRA")) {
            visorBox.setBackground(criarGradiente("#083B24", "#0F6B3E", "#00E676", 16));
            txtPrincipal.setText("COMPRA");
            txtPrincipal.setTextColor(Color.parseColor("#00E676"));
        } else {
            visorBox.setBackground(criarGradiente("#3B0D14", "#6E1824", "#FF5252", 16));
            txtPrincipal.setText("VENDA");
            txtPrincipal.setTextColor(Color.parseColor("#FF5252"));
        }
        txtSub.setText(padrao + " - Entre em 00:02 (" + tempoExpiracaoAtual + "s)");
    }

    private void consultarGeminiUniversal(Bitmap fullScreen, String direcaoSugerida, String timeframe) {
        Bitmap copy = fullScreen.copy(Bitmap.Config.ARGB_8888, false);
        iaExecutor.execute(() -> {
            try {
                Bitmap reduzida = Bitmap.createScaledBitmap(copy, 480, 320, true);
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                reduzida.compress(Bitmap.CompressFormat.JPEG, 72, baos);
                String base64Img = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);
                reduzida.recycle();
                copy.recycle();

                String prompt = "Inspect this binary options trading screen. "
                        + "1) Identify the broker name (e.g. Pocket Option, Quotex, IQ Option, Exnova, Binomo) and the currency pair/asset name (e.g. EUR/USD OTC). "
                        + "2) Is a " + direcaoSugerida + " entry on " + timeframe + " safe without strong noise or immediate reversal? "
                        + "Reply strictly in this single line format: BROKER|ASSET|YES or BROKER|ASSET|NO";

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

                String host = "generativelanguage.googleapis.com";
                String path = "/v1beta/models/gemini-2.5-flash:generateContent?key=";
                URL url = new URL("https://" + host + path + GEMINI_API_KEY.trim());
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setConnectTimeout(4500);
                conn.setReadTimeout(4500);
                conn.setDoOutput(true);

                try (OutputStream os = conn.getOutputStream()) {
                    os.write(body.toString().getBytes(StandardCharsets.UTF_8));
                }

                if (conn.getResponseCode() == 200) {
                    Scanner sc = new Scanner(conn.getInputStream(), StandardCharsets.UTF_8.name());
                    String delim = String.valueOf((char) 92) + "A";
                    String resp = sc.useDelimiter(delim).hasNext() ? sc.next() : "";
                    sc.close();

                    JSONObject jsonResp = new JSONObject(resp);
                    String aiText = jsonResp.getJSONArray("candidates")
                            .getJSONObject(0)
                            .getJSONObject("content")
                            .getJSONArray("parts")
                            .getJSONObject(0)
                            .getString("text").trim().toUpperCase(Locale.ROOT);

                    String[] tokens = aiText.split("\\|");
                    if (tokens.length >= 2) {
                        corretoraDetectada = tokens[0].trim();
                        parDetectado = tokens[1].trim();
                        handler.post(() -> txtAtivo.setText(corretoraDetectada + " | " + parDetectado));
                    }
                    if (aiText.contains("NO")) {
                        parecerIACloud = "NO";
                    } else if (aiText.contains("YES")) {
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
