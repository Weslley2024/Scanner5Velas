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
    private WindowManager.LayoutParams windowParams;
    private TextView txtRelogio, txtLiveBadge, txtWins, txtLosses;
    private TextView txtPrincipal, txtSub, txtForcaValor, txtWeakTag;
    private TextView txtTrend, txtLastCandle, txtPattern, txtQuality;
    private Button btnAuto, btnScan, btn10s, btnM1, btnM2, btnM5;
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

        // 1. CARD SUPERIOR: VITORIAS / DERROTAS + BOTOES MANUAIS (+W, +L, ZERAR)
        LinearLayout cardPlacar = new LinearLayout(this);
        cardPlacar.setOrientation(LinearLayout.VERTICAL);
        cardPlacar.setBackground(criarCard("#F20B1317", "#1B3B3B", 22));
        cardPlacar.setPadding(16, 10, 16, 10);
        LinearLayout.LayoutParams cardPlacarLp = new LinearLayout.LayoutParams(540, LinearLayout.LayoutParams.WRAP_CONTENT);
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
        lblWins.setTextSize(9);
        lblWins.setTypeface(null, Typeface.BOLD);
        txtWins = new TextView(this);
        txtWins.setText("0");
        txtWins.setTextColor(Color.parseColor("#00E676"));
        txtWins.setTextSize(24);
        txtWins.setTypeface(null, Typeface.BOLD);
        colWins.addView(lblWins);
        colWins.addView(txtWins);

        View divisor = new View(this);
        divisor.setBackgroundColor(Color.parseColor("#1A2D36"));
        divisor.setLayoutParams(new LinearLayout.LayoutParams(2, 46));

        LinearLayout colLosses = new LinearLayout(this);
        colLosses.setOrientation(LinearLayout.VERTICAL);
        colLosses.setGravity(Gravity.CENTER);
        colLosses.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView lblLosses = new TextView(this);
        lblLosses.setText("DERROTAS");
        lblLosses.setTextColor(Color.parseColor("#8FA3B0"));
        lblLosses.setTextSize(9);
        lblLosses.setTypeface(null, Typeface.BOLD);
        txtLosses = new TextView(this);
        txtLosses.setText("0");
        txtLosses.setTextColor(Color.parseColor("#FF5252"));
        txtLosses.setTextSize(24);
        txtLosses.setTypeface(null, Typeface.BOLD);
        colLosses.addView(lblLosses);
        colLosses.addView(txtLosses);

        linhaNumeros.addView(colWins);
        linhaNumeros.addView(divisor);
        linhaNumeros.addView(colLosses);
        cardPlacar.addView(linhaNumeros);

        // Linha de botoes manuais do placar: +VITORIA | +DERROTA | ZERAR
        LinearLayout linhaBotoesPlacar = new LinearLayout(this);
        linhaBotoesPlacar.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lbpLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lbpLp.setMargins(0, 6, 0, 0);
        linhaBotoesPlacar.setLayoutParams(lbpLp);

        Button btnAddWin = new Button(this);
        btnAddWin.setText("+ VITORIA");
        btnAddWin.setTextColor(Color.parseColor("#00E676"));
        btnAddWin.setTextSize(9);
        btnAddWin.setPadding(0, 0, 0, 0);
        btnAddWin.setTypeface(null, Typeface.BOLD);
        btnAddWin.setBackground(criarCard("#0D2B22", "#00E676", 10));
        btnAddWin.setOnClickListener(v -> {
            wins++;
            atualizarPlacar();
        });

        Button btnAddLoss = new Button(this);
        btnAddLoss.setText("+ DERROTA");
        btnAddLoss.setTextColor(Color.parseColor("#FF5252"));
        btnAddLoss.setTextSize(9);
        btnAddLoss.setPadding(0, 0, 0, 0);
        btnAddLoss.setTypeface(null, Typeface.BOLD);
        btnAddLoss.setBackground(criarCard("#2E1216", "#FF5252", 10));
        btnAddLoss.setOnClickListener(v -> {
            losses++;
            atualizarPlacar();
        });

        Button btnZerar = new Button(this);
        btnZerar.setText("ZERAR");
        btnZerar.setTextColor(Color.WHITE);
        btnZerar.setTextSize(9);
        btnZerar.setPadding(0, 0, 0, 0);
        btnZerar.setTypeface(null, Typeface.BOLD);
        btnZerar.setBackground(criarCard("#1B2832", "#354F60", 10));
        btnZerar.setOnClickListener(v -> {
            wins = 0;
            losses = 0;
            atualizarPlacar();
        });

        LinearLayout.LayoutParams pBtn1 = new LinearLayout.LayoutParams(0, 42, 1f);
        LinearLayout.LayoutParams pBtn2 = new LinearLayout.LayoutParams(0, 42, 1f);
        pBtn2.setMargins(6, 0, 6, 0);
        LinearLayout.LayoutParams pBtn3 = new LinearLayout.LayoutParams(0, 42, 0.9f);

        linhaBotoesPlacar.addView(btnAddWin, pBtn1);
        linhaBotoesPlacar.addView(btnAddLoss, pBtn2);
        linhaBotoesPlacar.addView(btnZerar, pBtn3);
        cardPlacar.addView(linhaBotoesPlacar);
        rootView.addView(cardPlacar);

        // 2. CARD PRINCIPAL: KESTREL SCANNER
        LinearLayout painel = new LinearLayout(this);
        painel.setOrientation(LinearLayout.VERTICAL);
        painel.setBackground(criarCard("#F20B1317", "#1B3B3B", 24));
        painel.setPadding(16, 14, 16, 14);
        painel.setLayoutParams(new LinearLayout.LayoutParams(540, LinearLayout.LayoutParams.WRAP_CONTENT));

        // TOPO: KESTREL + RELOGIO + LIVE + BOTAO X VISIVEL
        LinearLayout topo = new LinearLayout(this);
        topo.setOrientation(LinearLayout.HORIZONTAL);
        topo.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams topoLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        topoLp.setMargins(0, 0, 0, 10);
        topo.setLayoutParams(topoLp);

        TextView marca = new TextView(this);
        marca.setText("KESTREL");
        marca.setTextColor(Color.WHITE);
        marca.setTextSize(10);
        marca.setTypeface(null, Typeface.BOLD);
        marca.setSingleLine(true);
        marca.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        txtRelogio = new TextView(this);
        txtRelogio.setText("00:00:00");
        txtRelogio.setTextColor(Color.parseColor("#00E5FF"));
        txtRelogio.setTextSize(12);
        txtRelogio.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        txtRelogio.setBackground(criarCard("#10252E", "#00E5FF", 10));
        txtRelogio.setPadding(10, 4, 10, 4);
        LinearLayout.LayoutParams relLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        relLp.setMargins(4, 0, 6, 0);
        txtRelogio.setLayoutParams(relLp);

        txtLiveBadge = new TextView(this);
        txtLiveBadge.setText("AO VIVO");
        txtLiveBadge.setTextColor(Color.parseColor("#00E676"));
        txtLiveBadge.setTextSize(8);
        txtLiveBadge.setTypeface(null, Typeface.BOLD);
        txtLiveBadge.setBackground(criarCard("#0B2920", "#00E676", 10));
        txtLiveBadge.setPadding(8, 4, 8, 4);

        Button btnFechar = new Button(this);
        btnFechar.setText("X");
        btnFechar.setTextColor(Color.WHITE);
        btnFechar.setTextSize(11);
        btnFechar.setPadding(0, 0, 0, 0);
        btnFechar.setTypeface(null, Typeface.BOLD);
        btnFechar.setBackground(criarCard("#3B1219", "#FF5252", 10));
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(46, 46);
        closeLp.setMargins(6, 0, 0, 0);
        btnFechar.setOnClickListener(v -> stopSelf());

        topo.addView(marca);
        topo.addView(txtRelogio);
        topo.addView(txtLiveBadge);
        topo.addView(btnFechar, closeLp);
        painel.addView(topo);

        // VISOR CENTRAL (ESCANEANDO / COMPRA / VENDA / AGUARDANDO)
        visorBox = new LinearLayout(this);
        visorBox.setOrientation(LinearLayout.VERTICAL);
        visorBox.setGravity(Gravity.CENTER);
        visorBox.setBackground(criarGradiente("#0E2A32", "#123D46", "#00E5FF", 18));
        visorBox.setPadding(12, 16, 12, 16);

        txtPrincipal = new TextView(this);
        txtPrincipal.setText("AGUARDANDO");
        txtPrincipal.setTextColor(Color.WHITE);
        txtPrincipal.setTextSize(20);
        txtPrincipal.setTypeface(null, Typeface.BOLD);
        txtPrincipal.setGravity(Gravity.CENTER);

        txtSub = new TextView(this);
        txtSub.setText("Sem sinal claro - aguardando...");
        txtSub.setTextColor(Color.parseColor("#B0C4CE"));
        txtSub.setTextSize(10);
        txtSub.setGravity(Gravity.CENTER);

        visorBox.addView(txtPrincipal);
        visorBox.addView(txtSub);
        painel.addView(visorBox);

        // BARRA DE FORCA DO SINAL
        LinearLayout rowForca = new LinearLayout(this);
        rowForca.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rfLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rfLp.setMargins(2, 10, 2, 2);
        rowForca.setLayoutParams(rfLp);

        TextView lblForca = new TextView(this);
        lblForca.setText("Forca do sinal");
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

        LinearLayout rowWeak = new LinearLayout(this);
        rowWeak.setOrientation(LinearLayout.HORIZONTAL);
        rowWeak.setGravity(Gravity.END);
        txtWeakTag = new TextView(this);
        txtWeakTag.setText("min. 75%");
        txtWeakTag.setTextColor(Color.parseColor("#546E7A"));
        txtWeakTag.setTextSize(8);
        rowWeak.addView(txtWeakTag);
        painel.addView(rowWeak);

        // GRADE 2x2 LIMPA (SEM CARACTERES ESPECIAIS QUE QUEBRAM CODIFICACAO)
        LinearLayout grid1 = new LinearLayout(this);
        grid1.setOrientation(LinearLayout.HORIZONTAL);
        txtTrend = criarCardDiagnostico(grid1, "T", "#00E676", "Tendencia", "Neutra");
        txtLastCandle = criarCardDiagnostico(grid1, "V", "#FF5252", "Ultima vela", "--");
        painel.addView(grid1);

        LinearLayout grid2 = new LinearLayout(this);
        grid2.setOrientation(LinearLayout.HORIZONTAL);
        txtPattern = criarCardDiagnostico(grid2, "P", "#00E5FF", "Padrao", "Nenhum");
        txtQuality = criarCardDiagnostico(grid2, "Q", "#B388FF", "Qualidade", "Baixa");
        painel.addView(grid2);

        // BOTOES: ESCANEAR (MANUAL) + AUTOMATICO
        LinearLayout rowAcoes = new LinearLayout(this);
        rowAcoes.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams raLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        raLp.setMargins(0, 10, 0, 8);
        rowAcoes.setLayoutParams(raLp);

        btnScan = new Button(this);
        btnScan.setText("ESCANEAR");
        btnScan.setTextColor(Color.WHITE);
        btnScan.setTextSize(11);
        btnScan.setPadding(0, 0, 0, 0);
        btnScan.setTypeface(null, Typeface.BOLD);
        btnScan.setBackground(criarGradiente("#11404A", "#195B69", "#00E5FF", 16));
        btnScan.setLayoutParams(new LinearLayout.LayoutParams(0, 68, 1.15f));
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
        btnAuto.setTextSize(10);
        btnAuto.setPadding(0, 0, 0, 0);
        btnAuto.setTypeface(null, Typeface.BOLD);
        btnAuto.setBackground(criarCard("#16232B", "#2B404E", 16));
        LinearLayout.LayoutParams autoLp = new LinearLayout.LayoutParams(0, 68, 1f);
        autoLp.setMargins(8, 0, 0, 0);
        btnAuto.setLayoutParams(autoLp);
        btnAuto.setOnClickListener(v -> {
            escaneandoAuto = !escaneandoAuto;
            btnAuto.setText(escaneandoAuto ? "AUTO: ON" : "AUTO: OFF");
            btnAuto.setBackground(criarCard(escaneandoAuto ? "#00E676" : "#16232B", "#2B404E", 16));
            btnAuto.setTextColor(escaneandoAuto ? Color.BLACK : Color.WHITE);
            txtLiveBadge.setText(escaneandoAuto ? "AUTO ON" : "AO VIVO");
            txtLiveBadge.setTextColor(escaneandoAuto ? Color.parseColor("#00E5FF") : Color.parseColor("#00E676"));
            if (escaneandoAuto) {
                loopAuto();
            } else if (!sinalTravado) {
                exibirEstadoWait("Automatico pausado...");
            }
        });

        rowAcoes.addView(btnScan);
        rowAcoes.addView(btnAuto);
        painel.addView(rowAcoes);

        // SELETOR DE TEMPO: 10s | M1 | M2 | M5
        LinearLayout rowTempo = new LinearLayout(this);
        rowTempo.setOrientation(LinearLayout.HORIZONTAL);
        btn10s = criarBotaoTempo("10s", false);
        btnM1 = criarBotaoTempo("M1", true);
        btnM2 = criarBotaoTempo("M2", false);
        btnM5 = criarBotaoTempo("M5", false);

        btn10s.setOnClickListener(v -> selecionarTempo("10s", 10));
        btnM1.setOnClickListener(v -> selecionarTempo("M1", 60));
        btnM2.setOnClickListener(v -> selecionarTempo("M2", 120));
        btnM5.setOnClickListener(v -> selecionarTempo("M5", 300));

        LinearLayout.LayoutParams tp1 = new LinearLayout.LayoutParams(0, 44, 1f);
        LinearLayout.LayoutParams tp2 = new LinearLayout.LayoutParams(0, 44, 1f);
        tp2.setMargins(4, 0, 4, 0);
        LinearLayout.LayoutParams tp3 = new LinearLayout.LayoutParams(0, 44, 1f);
        tp3.setMargins(0, 0, 4, 0);
        LinearLayout.LayoutParams tp4 = new LinearLayout.LayoutParams(0, 44, 1f);

        rowTempo.addView(btn10s, tp1);
        rowTempo.addView(btnM1, tp2);
        rowTempo.addView(btnM2, tp3);
        rowTempo.addView(btnM5, tp4);
        painel.addView(rowTempo);

        rootView.addView(painel);

        int layoutFlag = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        windowParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                layoutFlag,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        windowParams.gravity = Gravity.TOP | Gravity.END;
        windowParams.x = 18;
        windowParams.y = 140;

        View.OnTouchListener dragListener = new View.OnTouchListener() {
            private int initialX, initialY;
            private float initialTouchX, initialTouchY;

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
                        windowParams.x = initialX - (int) (event.getRawX() - initialTouchX);
                        windowParams.y = initialY + (int) (event.getRawY() - initialTouchY);
                        windowManager.updateViewLayout(rootView, windowParams);
                        return true;
                }
                return false;
            }
        };

        cardPlacar.setOnTouchListener(dragListener);
        painel.setOnTouchListener(dragListener);
        windowManager.addView(rootView, windowParams);
    }

    private TextView criarCardDiagnostico(LinearLayout linha, String letraIcone, String corIcone, String titulo, String valorInicial) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setBackground(criarCard("#111D24", "#1C313D", 14));
        box.setPadding(10, 7, 10, 7);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(3, 6, 3, 0);
        box.setLayoutParams(lp);

        TextView tvIcon = new TextView(this);
        tvIcon.setText(letraIcone);
        tvIcon.setTextColor(Color.parseColor(corIcone));
        tvIcon.setTextSize(11);
        tvIcon.setTypeface(null, Typeface.BOLD);
        tvIcon.setGravity(Gravity.CENTER);
        tvIcon.setBackground(criarCard("#172731", "#253E4D", 12));
        LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(34, 34);
        icLp.setMargins(0, 0, 8, 0);
        box.addView(tvIcon, icLp);

        LinearLayout textos = new LinearLayout(this);
        textos.setOrientation(LinearLayout.VERTICAL);
        TextView lbl = new TextView(this);
        lbl.setText(titulo);
        lbl.setTextColor(Color.parseColor("#78909C"));
        lbl.setTextSize(8);

        TextView val = new TextView(this);
        val.setText(valorInicial);
        val.setTextColor(Color.WHITE);
        val.setTextSize(10);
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

    private void selecionarTempo(String modo, int segundosExpiracao) {
        modoTempo = modo;
        tempoExpiracaoAtual = segundosExpiracao;
        sinalTravado = false;
        emCooldown = false;
        framesConfirmados = 0;
        direcaoCandidata = "";

        btn10s.setBackground(criarCard(modo.equals("10s") ? "#00E676" : "#132029", "#243B4A", 10));
        btn10s.setTextColor(modo.equals("10s") ? Color.BLACK : Color.WHITE);

        btnM1.setBackground(criarCard(modo.equals("M1") ? "#00E676" : "#132029", "#243B4A", 10));
        btnM1.setTextColor(modo.equals("M1") ? Color.BLACK : Color.WHITE);

        btnM2.setBackground(criarCard(modo.equals("M2") ? "#00E676" : "#132029", "#243B4A", 10));
        btnM2.setTextColor(modo.equals("M2") ? Color.BLACK : Color.WHITE);

        btnM5.setBackground(criarCard(modo.equals("M5") ? "#00E676" : "#132029", "#243B4A", 10));
        btnM5.setTextColor(modo.equals("M5") ? Color.BLACK : Color.WHITE);

        exibirEstadoWait("Modo " + modoTempo + " ativo - aguardando...");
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
                    txtRelogio.setText(sdf.format(new Date()));
                }

                if (sinalTravado && segundosRestantes > 0) {
                    segundosRestantes--;
                    if (segundosRestantes > tempoExpiracaoAtual) {
                        int aviso = segundosRestantes - tempoExpiracaoAtual;
                        txtSub.setText("Entre em 00:0" + aviso);
                    } else {
                        txtSub.setText("Operacao (" + modoTempo + ") - " + segundosRestantes + "s");
                    }

                    if (segundosRestantes == 0) {
                        verificarResultadoOperacaoCorrigido();
                        sinalTravado = false;
                        emCooldown = true;
                        segundosCooldown = modoTempo.equals("M5") ? 35 : (modoTempo.equals("M2") ? 20 : (modoTempo.equals("M1") ? 15 : 5));
                        exibirEstadoWait("Pausa " + segundosCooldown + "s - evitando ruido");
                    }
                } else if (emCooldown && segundosCooldown > 0) {
                    segundosCooldown--;
                    txtSub.setText("Aguardando proxima vela (" + segundosCooldown + "s)...");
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
        handler.postDelayed(this::loopAuto, 750);
    }

    private boolean estaDentroDoPainel(int xTela, int yTela) {
        if (rootView == null || windowParams == null) return false;
        int w = rootView.getWidth() > 0 ? rootView.getWidth() : 540;
        int h = rootView.getHeight() > 0 ? rootView.getHeight() : 700;
        int left = screenWidth - windowParams.x - w;
        int top = windowParams.y;
        return (xTela >= left - 10 && xTela <= left + w + 10 && yTela >= top - 10 && yTela <= top + h + 10);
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

            int x = (int) (screenWidth * 0.05);
            int y = (int) (screenHeight * 0.16);
            int w = (int) (screenWidth * 0.65);
            int h = (int) (screenHeight * 0.62);

            if (w > 40 && h > 40) {
                Bitmap recorte = Bitmap.createBitmap(fullBitmap, x, y, w, h);
                analisarGraficoEstiloKestrel(recorte, x, y, leituraManual);
                recorte.recycle();
            }
            fullBitmap.recycle();
        } finally {
            image.close();
        }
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

            int areaX = (int) (screenWidth * 0.05);
            int areaY = (int) (screenHeight * 0.16);
            int areaW = (int) (screenWidth * 0.65);
            int areaH = (int) (screenHeight * 0.62);

            int colunas = 16;
            int fatia = areaW / colunas;
            int ultimaColunaAtiva = -1;
            int penultimaColunaAtiva = -1;

            SparseIntArray colDir = new SparseIntArray();
            SparseIntArray colCentroY = new SparseIntArray();

            for (int i = 0; i < colunas; i++) {
                int pxV = 0, pxR = 0, somaY = 0, total = 0;
                for (int dx = i * fatia + 2; dx < (i + 1) * fatia - 2; dx += 2) {
                    int xTela = areaX + dx;
                    for (int dy = 4; dy < areaH - 4; dy += 2) {
                        int yTela = areaY + dy;
                        if (estaDentroDoPainel(xTela, yTela)) continue;
                        int p = fullBitmap.getPixel(xTela, yTela);
                        int r = Color.red(p), g = Color.green(p), b = Color.blue(p);
                        boolean isVerde = (g > r + 26 && g > b + 26);
                        boolean isVermelho = (r > g + 26 && r > b + 26);
                        if (isVerde || isVermelho) {
                            if (isVerde) pxV++;
                            else pxR++;
                            somaY += yTela;
                            total++;
                        }
                    }
                }
                if (total > 6) {
                    penultimaColunaAtiva = ultimaColunaAtiva;
                    ultimaColunaAtiva = i;
                    colDir.put(i, (pxV >= pxR) ? 1 : -1);
                    colCentroY.put(i, somaY / total);
                }
            }

            fullBitmap.recycle();

            if (ultimaColunaAtiva == -1) return;

            // Se acabou de virar o minuto (:00 a :04), a vela operada e a penultima coluna ativa
            int seg = Calendar.getInstance().get(Calendar.SECOND);
            int colVelaFechada = (seg <= 4 && penultimaColunaAtiva != -1) ? penultimaColunaAtiva : ultimaColunaAtiva;

            int corVelaFechada = colDir.get(colVelaFechada);
            int yFechamento = colCentroY.get(colVelaFechada);

            jaContabilizouOperacao = true;
            if (direcaoOperacaoAtual.equals("COMPRA")) {
                // Vitoria na compra: vela fechada verde (1) ou centro acima da entrada (yFechamento < precoEntradaY)
                if (corVelaFechada == 1 || (precoEntradaY > 0 && yFechamento < precoEntradaY - 3)) {
                    wins++;
                } else {
                    losses++;
                }
            } else if (direcaoOperacaoAtual.equals("VENDA")) {
                // Vitoria na venda: vela fechada vermelha (-1) ou centro abaixo da entrada (yFechamento > precoEntradaY)
                if (corVelaFechada == -1 || (precoEntradaY > 0 && yFechamento > precoEntradaY + 3)) {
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

    private void analisarGraficoEstiloKestrel(Bitmap area, int offsetX, int offsetY, boolean leituraManual) {
        int largura = area.getWidth();
        int altura = area.getHeight();
        int colunas = 16;
        int fatia = largura / colunas;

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

                if (i < colunas - 2) {
                    if (minY < resistenciaY) resistenciaY = minY;
                    if (maxY > suporteY) suporteY = maxY;
                }
            }
        }

        if (colunasAtivas < 5) {
            exibirEstadoWait("Grafico nao detectado...");
            return;
        }

        int alternancias = 0;
        int dirAnteriorLoop = 0;
        for (int i = colunas - 8; i < colunas; i++) {
            int d = dir.get(i);
            if (d != 0) {
                if (dirAnteriorLoop != 0 && d != dirAnteriorLoop) {
                    alternancias++;
                }
                dirAnteriorLoop = d;
            }
        }

        int yIni = 0, cIni = 0;
        for (int i = 2; i <= 6; i++) {
            if (centroY.get(i) > 0) { yIni += centroY.get(i); cIni++; }
        }
        int yFim = 0, cFim = 0;
        for (int i = 10; i <= 14; i++) {
            if (centroY.get(i) > 0) { yFim += centroY.get(i); cFim++; }
        }
        int inclinacao = (cIni > 0 && cFim > 0) ? (yIni / cIni) - (yFim / cFim) : 0;

        double limiteInclinacao = modoTempo.equals("M2") ? 0.065 : 0.055;
        String trendStr = "Neutra";
        if (inclinacao > (altura * limiteInclinacao)) trendStr = "Alta";
        else if (inclinacao < -(altura * limiteInclinacao)) trendStr = "Baixa";
        txtTrend.setText(trendStr);

        int idxAtual = colunas - 1;
        int idxAnt = colunas - 2;
        int dirAtual = dir.get(idxAtual);
        int dirAnt = dir.get(idxAnt);
        int atualY = centroY.get(idxAtual);
        int atualTopo = topoY.get(idxAtual);
        int atualFundo = fundoY.get(idxAtual);

        txtLastCandle.setText(dirAtual == 1 ? "Alta" : (dirAtual == -1 ? "Baixa" : "--"));
        txtLastCandle.setTextColor(dirAtual == 1 ? Color.parseColor("#00E676") : Color.parseColor("#FF5252"));

        Calendar cal = Calendar.getInstance();
        int seg = cal.get(Calendar.SECOND);
        int min = cal.get(Calendar.MINUTE);

        boolean janelaEntrada = false;
        int expiracaoReal = tempoExpiracaoAtual;

        if (modoTempo.equals("M1") || modoTempo.equals("M2")) {
            janelaEntrada = (seg >= 55 && seg <= 59);
            expiracaoReal = modoTempo.equals("M2") ? 120 : 60;
        } else if (modoTempo.equals("M5")) {
            int restoMin = min % 5;
            janelaEntrada = (restoMin >= 1 && restoMin <= 3 && seg >= 15 && seg <= 45);
            expiracaoReal = ((4 - restoMin) * 60) + (60 - seg);
        } else {
            janelaEntrada = true;
            expiracaoReal = 10;
        }

        if (alternancias >= 5 && !modoTempo.equals("M5")) {
            framesConfirmados = 0;
            direcaoCandidata = "";
            exibirEstadoWait("Muito ruido em " + modoTempo + " - aguardando...");
            return;
        }

        String direcaoEncontrada = "";
        String padrao = "Nenhum";
        int score = 0;

        if (modoTempo.equals("M5")) {
            int margemSR = (int) (altura * 0.08);
            boolean tocouSuporte = (atualFundo > 0 && Math.abs(atualFundo - suporteY) <= margemSR);
            boolean tocouResistencia = (atualTopo > 0 && Math.abs(atualTopo - resistenciaY) <= margemSR);
            int alturaVela = Math.max(1, atualFundo - atualTopo);

            if (tocouSuporte && (atualFundo - atualY) > (alturaVela * 0.35)) {
                direcaoEncontrada = "COMPRA";
                padrao = "Rejeicao Sup.";
                score = trendStr.equals("Alta") ? 91 : 82;
            } else if (tocouResistencia && (atualY - atualTopo) > (alturaVela * 0.35)) {
                direcaoEncontrada = "VENDA";
                padrao = "Rejeicao Res.";
                score = trendStr.equals("Baixa") ? 91 : 82;
            }
        } else {
            if (trendStr.equals("Alta") && dirAtual == 1 && dirAnt == 1) {
                direcaoEncontrada = "COMPRA";
                padrao = modoTempo.equals("M2") ? "Fluxo 2 Min" : "Fluxo Alta";
                score = Math.min(95, 76 + (Math.abs(inclinacao) * 40 / altura));
            } else if (trendStr.equals("Baixa") && dirAtual == -1 && dirAnt == -1) {
                direcaoEncontrada = "VENDA";
                padrao = modoTempo.equals("M2") ? "Fluxo 2 Min" : "Fluxo Baixa";
                score = Math.min(95, 76 + (Math.abs(inclinacao) * 40 / altura));
            }
        }

        if (!direcaoEncontrada.isEmpty() && GEMINI_API_KEY != null && !GEMINI_API_KEY.trim().isEmpty()) {
            long agora = System.currentTimeMillis();
            if (agora - ultimaChamadaIAMs > 12000) {
                ultimaChamadaIAMs = agora;
                consultarGeminiCloud(area, direcaoEncontrada, modoTempo);
            }
            if (parecerIACloud.equals("NO")) {
                framesConfirmados = 0;
                direcaoCandidata = "";
                exibirEstadoWait("IA bloqueou sinal - aguardando...");
                return;
            } else if (parecerIACloud.equals("YES")) {
                score = Math.min(97, score + 4);
            }
        }

        if (direcaoEncontrada.isEmpty() || score < 75) {
            framesConfirmados = 0;
            direcaoCandidata = "";
            exibirEstadoWait("Sem sinal claro - aguardando...");
            return;
        }

        txtPattern.setText(padrao);
        txtQuality.setText(score >= 85 ? "Alta" : "Media");
        txtQuality.setTextColor(score >= 85 ? Color.parseColor("#00E676") : Color.parseColor("#FFD600"));
        barraForca.setProgress(score);
        txtForcaValor.setText(score + "%");

        if (!leituraManual) {
            if (direcaoEncontrada.equals(direcaoCandidata)) {
                framesConfirmados++;
            } else {
                direcaoCandidata = direcaoEncontrada;
                framesConfirmados = 1;
            }

            if (framesConfirmados < 3) {
                exibirEstadoScanning("Confirmando " + direcaoEncontrada + " (" + framesConfirmados + "/3)");
                return;
            }

            if (!janelaEntrada) {
                exibirEstadoScanning("Alinhado " + direcaoEncontrada + " - vela (" + seg + "s)");
                return;
            }
        }

        sinalTravado = true;
        direcaoOperacaoAtual = direcaoEncontrada;
        jaContabilizouOperacao = false;
        precoEntradaY = offsetY + atualY;

        int avisoEntrada = modoTempo.equals("M5") ? 0 : 2;
        segundosRestantes = expiracaoReal + avisoEntrada;

        if (direcaoEncontrada.equals("COMPRA")) {
            visorBox.setBackground(criarGradiente("#083B24", "#0F6B3E", "#00E676", 18));
            txtPrincipal.setText("COMPRA");
            txtPrincipal.setTextColor(Color.parseColor("#00E676"));
        } else {
            visorBox.setBackground(criarGradiente("#3B0D14", "#6E1824", "#FF5252", 18));
            txtPrincipal.setText("VENDA");
            txtPrincipal.setTextColor(Color.parseColor("#FF5252"));
        }
        txtSub.setText(avisoEntrada > 0 ? "Entre em 00:02 (" + modoTempo + ")" : "Entre agora - Mesma vela (" + expiracaoReal + "s)");
    }

    private void consultarGeminiCloud(Bitmap area, String direcaoSugerida, String timeframe) {
        Bitmap copy = area.copy(Bitmap.Config.ARGB_8888, false);
        iaExecutor.execute(() -> {
            try {
                Bitmap reduzida = Bitmap.createScaledBitmap(copy, 360, 240, true);
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                reduzida.compress(Bitmap.CompressFormat.JPEG, 70, baos);
                String base64Img = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);
                reduzida.recycle();
                copy.recycle();

                String detalhesTempo = timeframe.equals("M2")
                        ? "1-minute chart with 2-minute expiration (next 2 candles)"
                        : timeframe;
                String prompt = "Analyze this candlestick chart on " + detalhesTempo + ". Is a " + direcaoSugerida
                        + " entry clean without high noise or immediate reversal? Reply ONLY with YES or NO.";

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
