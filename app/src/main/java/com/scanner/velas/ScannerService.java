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
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

public class ScannerService extends Service {

    private static final String GEMINI_API_KEY = "AQ.Ab8RN6K5ITwk_JZPgN4HdzU9qyALGMRKH-6eBMONKM_irkdP0g";

    private WindowManager windowManager;
    private LinearLayout rootView, visorBox;
    private TextView txtRelogio, txtLiveBadge, txtWins, txtLosses, txtParMoeda;
    private TextView txtPrincipal, txtSub, txtForcaValor, txtWeakTag;
    private TextView txtTrend, txtLastCandle, txtPattern, txtQuality;
    private Button btnAuto, btnScan, btn10s, btnM1, btnM5;
    private Button btnMercado, btnPlacarModo, btnAddWin, btnAddLoss, btnZerar;
    private ProgressBar barraForca;

    private MediaProjection mediaProjection;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private int screenWidth, screenHeight, screenDensity;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService iaExecutor = Executors.newSingleThreadExecutor();

    private boolean escaneandoAuto = false;
    private boolean sinalTravado = false;
    private boolean emPreAlerta = false;
    private boolean emCooldown = false;
    private boolean placarAuto = true;
    private boolean mercadoAberto = false;

    private int segundosRestantes = 0;
    private int segundosPreAlerta = 0;
    private int segundosCooldown = 0;
    private int tempoExpiracaoAtual = 60;
    private String modoTempo = "M1";

    private String corretoraAtual = "UNIVERSAL";
    private String parMoedaAtual = "DETECTANDO...";
    private int wins = 0;
    private int losses = 0;
    private int precoEntradaY = 0;
    private String direcaoOperacaoAtual = "";
    private String estrategiaOperacaoAtual = "";
    private boolean jaContabilizouOperacao = false;

    private int painelX = 16;
    private int painelY = 130;
    private static final int PAINEL_LARGURA = 730;

    private int framesConfirmados = 0;
    private String direcaoCandidata = "";
    private int scanStep = 0;
    private String parecerIACloud = "";
    private long ultimaChamadaIAMs = 0;
    private long ultimaLeituraParMs = 0;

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
                .setContentTitle("KESTREL IA UNIVERSAL - Ativo")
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

    private Button criarBotaoCompacto(String texto, String corFundo, String corBorda, String corTexto, float textoSize) {
        Button b = new Button(this);
        b.setText(texto);
        b.setTextSize(textoSize);
        b.setPadding(6, 0, 6, 0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setSingleLine(true);
        b.setTypeface(null, Typeface.BOLD);
        b.setTextColor(Color.parseColor(corTexto));
        b.setBackground(criarCard(corFundo, corBorda, 10));
        return b;
    }

    private void iniciarJanelaFlutuante() {
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        rootView = new LinearLayout(this);
        rootView.setOrientation(LinearLayout.VERTICAL);

        // 1. BARRA SUPERIOR LARGA (730px): PLACAR + CONTROLES AUTO/MANUAL SEM CORTES
        LinearLayout cardPlacar = new LinearLayout(this);
        cardPlacar.setOrientation(LinearLayout.HORIZONTAL);
        cardPlacar.setGravity(Gravity.CENTER_VERTICAL);
        cardPlacar.setBackground(criarCard("#F20B1317", "#1B3B3B", 18));
        cardPlacar.setPadding(12, 8, 12, 8);
        LinearLayout.LayoutParams cardPlacarLp = new LinearLayout.LayoutParams(PAINEL_LARGURA, LinearLayout.LayoutParams.WRAP_CONTENT);
        cardPlacarLp.setMargins(0, 0, 0, 5);
        cardPlacar.setLayoutParams(cardPlacarLp);

        TextView lblW = new TextView(this);
        lblW.setText("WIN: ");
        lblW.setTextColor(Color.parseColor("#8FA3B0"));
        lblW.setTextSize(10);
        lblW.setTypeface(null, Typeface.BOLD);

        txtWins = new TextView(this);
        txtWins.setText("0");
        txtWins.setTextColor(Color.parseColor("#00E676"));
        txtWins.setTextSize(18);
        txtWins.setTypeface(null, Typeface.BOLD);
        txtWins.setPadding(0, 0, 12, 0);

        TextView lblL = new TextView(this);
        lblL.setText("LOSS: ");
        lblL.setTextColor(Color.parseColor("#8FA3B0"));
        lblL.setTextSize(10);
        lblL.setTypeface(null, Typeface.BOLD);

        txtLosses = new TextView(this);
        txtLosses.setText("0");
        txtLosses.setTextColor(Color.parseColor("#FF5252"));
        txtLosses.setTextSize(18);
        txtLosses.setTypeface(null, Typeface.BOLD);
        txtLosses.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        btnPlacarModo = criarBotaoCompacto("PLACAR: AUTO", "#132933", "#00E5FF", "#00E5FF", 8.5f);
        btnPlacarModo.setOnClickListener(v -> {
            placarAuto = !placarAuto;
            btnPlacarModo.setText(placarAuto ? "PLACAR: AUTO" : "PLACAR: MANUAL");
            btnPlacarModo.setBackground(criarCard(placarAuto ? "#132933" : "#2D2211", placarAuto ? "#00E5FF" : "#FFD600", 10));
            btnPlacarModo.setTextColor(Color.parseColor(placarAuto ? "#00E5FF" : "#FFD600"));
        });

        btnAddWin = criarBotaoCompacto("+WIN", "#0D2B22", "#00E676", "#00E676", 8.5f);
        btnAddWin.setOnClickListener(v -> {
            wins++;
            atualizarPlacar();
        });

        btnAddLoss = criarBotaoCompacto("+LOSS", "#2E1216", "#FF5252", "#FF5252", 8.5f);
        btnAddLoss.setOnClickListener(v -> {
            losses++;
            atualizarPlacar();
        });

        btnZerar = criarBotaoCompacto("ZERAR", "#1B2832", "#455A64", "#CFD8DC", 8.5f);
        btnZerar.setOnClickListener(v -> {
            wins = 0;
            losses = 0;
            atualizarPlacar();
        });

        LinearLayout.LayoutParams lpModo = new LinearLayout.LayoutParams(138, 42);
        lpModo.setMargins(4, 0, 4, 0);
        LinearLayout.LayoutParams lpBtnP = new LinearLayout.LayoutParams(68, 42);
        lpBtnP.setMargins(2, 0, 2, 0);
        LinearLayout.LayoutParams lpBtnZ = new LinearLayout.LayoutParams(76, 42);
        lpBtnZ.setMargins(2, 0, 0, 0);

        cardPlacar.addView(lblW);
        cardPlacar.addView(txtWins);
        cardPlacar.addView(lblL);
        cardPlacar.addView(txtLosses);
        cardPlacar.addView(btnPlacarModo, lpModo);
        cardPlacar.addView(btnAddWin, lpBtnP);
        cardPlacar.addView(btnAddLoss, lpBtnP);
        cardPlacar.addView(btnZerar, lpBtnZ);
        rootView.addView(cardPlacar);

        // 2. PAINEL PRINCIPAL LARGO (730px)
        LinearLayout painel = new LinearLayout(this);
        painel.setOrientation(LinearLayout.VERTICAL);
        painel.setBackground(criarCard("#F20B1317", "#1B3B3B", 20));
        painel.setPadding(14, 10, 14, 10);
        painel.setLayoutParams(new LinearLayout.LayoutParams(PAINEL_LARGURA, LinearLayout.LayoutParams.WRAP_CONTENT));

        // TOPO: KESTREL IA + MERCADO + AO VIVO + BOTAO X
        LinearLayout topo = new LinearLayout(this);
        topo.setOrientation(LinearLayout.HORIZONTAL);
        topo.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams topoLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        topoLp.setMargins(0, 0, 0, 5);
        topo.setLayoutParams(topoLp);

        TextView marca = new TextView(this);
        marca.setText("KESTREL IA");
        marca.setTextColor(Color.WHITE);
        marca.setTextSize(11);
        marca.setTypeface(null, Typeface.BOLD);
        marca.setSingleLine(true);
        marca.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        btnMercado = criarBotaoCompacto("MERCADO: OTC", "#132029", "#243B4A", "#00E5FF", 8.5f);
        btnMercado.setOnClickListener(v -> {
            mercadoAberto = !mercadoAberto;
            btnMercado.setText(mercadoAberto ? "MERCADO: ABERTO" : "MERCADO: OTC");
            btnMercado.setBackground(criarCard(mercadoAberto ? "#1B2E1E" : "#132029", mercadoAberto ? "#00E676" : "#243B4A", 10));
            btnMercado.setTextColor(Color.parseColor(mercadoAberto ? "#00E676" : "#00E5FF"));
            atualizarExpiracaoAutomatica();
        });

        txtLiveBadge = new TextView(this);
        txtLiveBadge.setText("AO VIVO");
        txtLiveBadge.setTextColor(Color.parseColor("#00E676"));
        txtLiveBadge.setTextSize(8.5f);
        txtLiveBadge.setTypeface(null, Typeface.BOLD);
        txtLiveBadge.setGravity(Gravity.CENTER);
        txtLiveBadge.setBackground(criarCard("#0B2920", "#00E676", 10));
        txtLiveBadge.setPadding(10, 4, 10, 4);

        Button btnFechar = criarBotaoCompacto("X", "#3B0D14", "#FF5252", "#FF5252", 10f);
        btnFechar.setOnClickListener(v -> stopSelf());

        LinearLayout.LayoutParams lpMerc = new LinearLayout.LayoutParams(156, 38);
        lpMerc.setMargins(0, 0, 6, 0);
        LinearLayout.LayoutParams lpLive = new LinearLayout.LayoutParams(92, 38);
        lpLive.setMargins(0, 0, 6, 0);
        LinearLayout.LayoutParams lpX = new LinearLayout.LayoutParams(44, 38);

        topo.addView(marca);
        topo.addView(btnMercado, lpMerc);
        topo.addView(txtLiveBadge, lpLive);
        topo.addView(btnFechar, lpX);
        painel.addView(topo);

        // ABA DEDICADA EXCLUSIVA PARA O PAR DE MOEDA (SEM CORTAR NEM SOBREPOR)
        LinearLayout barraPar = new LinearLayout(this);
        barraPar.setOrientation(LinearLayout.HORIZONTAL);
        barraPar.setGravity(Gravity.CENTER_VERTICAL);
        barraPar.setBackground(criarCard("#101E26", "#1F3A47", 10));
        barraPar.setPadding(12, 5, 12, 5);
        LinearLayout.LayoutParams parLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        parLp.setMargins(0, 0, 0, 6);
        barraPar.setLayoutParams(parLp);

        txtParMoeda = new TextView(this);
        txtParMoeda.setText("PAR: DETECTANDO...");
        txtParMoeda.setTextColor(Color.parseColor("#00E5FF"));
        txtParMoeda.setTextSize(10.5f);
        txtParMoeda.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        txtParMoeda.setSingleLine(true);
        barraPar.addView(txtParMoeda);
        painel.addView(barraPar);

        // VISOR CENTRAL COMPACTO
        visorBox = new LinearLayout(this);
        visorBox.setOrientation(LinearLayout.VERTICAL);
        visorBox.setGravity(Gravity.CENTER);
        visorBox.setBackground(criarGradiente("#0E2A32", "#123D46", "#00E5FF", 14));
        visorBox.setPadding(12, 9, 12, 9);

        txtPrincipal = new TextView(this);
        txtPrincipal.setText("AGUARDANDO");
        txtPrincipal.setTextColor(Color.WHITE);
        txtPrincipal.setTextSize(20);
        txtPrincipal.setTypeface(null, Typeface.BOLD);
        txtPrincipal.setGravity(Gravity.CENTER);
        txtPrincipal.setSingleLine(true);

        txtSub = new TextView(this);
        txtSub.setText("Sem sinal claro - aguardando...");
        txtSub.setTextColor(Color.parseColor("#CFD8DC"));
        txtSub.setTextSize(10);
        txtSub.setGravity(Gravity.CENTER);
        txtSub.setSingleLine(true);

        visorBox.addView(txtPrincipal);
        visorBox.addView(txtSub);
        painel.addView(visorBox);

        // BARRA DE FORCA + RELOGIO ILUMINADO LOGO ABAIXO
        LinearLayout rowForca = new LinearLayout(this);
        rowForca.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rfLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rfLp.setMargins(2, 5, 2, 1);
        rowForca.setLayoutParams(rfLp);

        TextView lblForca = new TextView(this);
        lblForca.setText("Forca da vela / sinal");
        lblForca.setTextColor(Color.parseColor("#B0C4CE"));
        lblForca.setTextSize(9);
        lblForca.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        txtForcaValor = new TextView(this);
        txtForcaValor.setText("0%");
        txtForcaValor.setTextColor(Color.parseColor("#00E676"));
        txtForcaValor.setTextSize(9.5f);
        txtForcaValor.setTypeface(null, Typeface.BOLD);

        rowForca.addView(lblForca);
        rowForca.addView(txtForcaValor);
        painel.addView(rowForca);

        barraForca = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        barraForca.setMax(100);
        barraForca.setProgress(0);
        painel.addView(barraForca);

        LinearLayout rowRelogio = new LinearLayout(this);
        rowRelogio.setOrientation(LinearLayout.HORIZONTAL);
        rowRelogio.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rrLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rrLp.setMargins(0, 4, 0, 5);
        rowRelogio.setLayoutParams(rrLp);

        txtRelogio = new TextView(this);
        txtRelogio.setText("RELOGIO: 00:00:00");
        txtRelogio.setTextColor(Color.parseColor("#00E5FF"));
        txtRelogio.setTextSize(11.5f);
        txtRelogio.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        txtRelogio.setBackground(criarCard("#0D2630", "#00E5FF", 8));
        txtRelogio.setPadding(12, 3, 12, 3);

        View espacoRel = new View(this);
        espacoRel.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1f));

        txtWeakTag = new TextView(this);
        txtWeakTag.setText("min. 80% | Exp: 60s");
        txtWeakTag.setTextColor(Color.parseColor("#B0C4CE"));
        txtWeakTag.setTextSize(9);
        txtWeakTag.setTypeface(null, Typeface.BOLD);

        rowRelogio.addView(txtRelogio);
        rowRelogio.addView(espacoRel);
        rowRelogio.addView(txtWeakTag);
        painel.addView(rowRelogio);

        // 4 CARDS DE DIAGNOSTICO EM LINHA HORIZONTAL UNICA (SEM SOBREPOR NOMES)
        LinearLayout gridHorizontal = new LinearLayout(this);
        gridHorizontal.setOrientation(LinearLayout.HORIZONTAL);
        txtTrend = criarCardDiagnosticoCompacto(gridHorizontal, "Tendencia", "Neutra");
        txtLastCandle = criarCardDiagnosticoCompacto(gridHorizontal, "Vela Atual", "--");
        txtPattern = criarCardDiagnosticoCompacto(gridHorizontal, "Estrategia", "Nenhum");
        txtQuality = criarCardDiagnosticoCompacto(gridHorizontal, "Qualidade", "Baixa");
        painel.addView(gridHorizontal);

        // LINHA DE CONTROLES INFERIORES: ESCANEAR + AUTO + 10s + M1 + M5
        LinearLayout rowControles = new LinearLayout(this);
        rowControles.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rcLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rcLp.setMargins(0, 6, 0, 0);
        rowControles.setLayoutParams(rcLp);

        btnScan = criarBotaoCompacto("ESCANEAR", "#11404A", "#00E5FF", "#FFFFFF", 9.5f);
        btnScan.setOnClickListener(v -> {
            if (sinalTravado) return;
            emCooldown = false;
            emPreAlerta = false;
            framesConfirmados = 0;
            direcaoCandidata = "";
            parecerIACloud = "";
            exibirEstadoScanning("Analisando mercado...");
            capturarEAnalisar(true);
        });

        btnAuto = criarBotaoCompacto("AUTO: OFF", "#16232B", "#2B404E", "#FFFFFF", 9f);
        btnAuto.setOnClickListener(v -> {
            escaneandoAuto = !escaneandoAuto;
            btnAuto.setText(escaneandoAuto ? "AUTO: ON" : "AUTO: OFF");
            btnAuto.setBackground(criarCard(escaneandoAuto ? "#00E676" : "#16232B", "#2B404E", 10));
            btnAuto.setTextColor(escaneandoAuto ? Color.BLACK : Color.WHITE);
            if (escaneandoAuto) {
                loopAuto();
            } else if (!sinalTravado) {
                exibirEstadoWait("Auto pausado - aguardando...");
            }
        });

        btn10s = criarBotaoTempo("10s", false);
        btnM1 = criarBotaoTempo("M1", true);
        btnM5 = criarBotaoTempo("M5", false);

        btn10s.setOnClickListener(v -> selecionarTempo("10s", 10));
        btnM1.setOnClickListener(v -> selecionarTempo("M1", 60));
        btnM5.setOnClickListener(v -> selecionarTempo("M5", 300));

        LinearLayout.LayoutParams lpScan = new LinearLayout.LayoutParams(0, 48, 1.4f);
        lpScan.setMargins(0, 0, 4, 0);
        LinearLayout.LayoutParams lpAuto = new LinearLayout.LayoutParams(0, 48, 1.2f);
        lpAuto.setMargins(0, 0, 5, 0);
        LinearLayout.LayoutParams lpT1 = new LinearLayout.LayoutParams(0, 48, 0.7f);
        lpT1.setMargins(0, 0, 3, 0);
        LinearLayout.LayoutParams lpT2 = new LinearLayout.LayoutParams(0, 48, 0.7f);
        lpT2.setMargins(0, 0, 3, 0);
        LinearLayout.LayoutParams lpT3 = new LinearLayout.LayoutParams(0, 48, 0.7f);

        rowControles.addView(btnScan, lpScan);
        rowControles.addView(btnAuto, lpAuto);
        rowControles.addView(btn10s, lpT1);
        rowControles.addView(btnM1, lpT2);
        rowControles.addView(btnM5, lpT3);
        painel.addView(rowControles);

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
        params.x = painelX;
        params.y = painelY;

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
                        painelX = params.x;
                        painelY = params.y;
                        windowManager.updateViewLayout(rootView, params);
                        return true;
                }
                return false;
            }
        };

        cardPlacar.setOnTouchListener(dragListener);
        painel.setOnTouchListener(dragListener);
        windowManager.addView(rootView, params);
        atualizarExpiracaoAutomatica();
    }

    private TextView criarCardDiagnosticoCompacto(LinearLayout linha, String titulo, String valorInicial) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(criarCard("#111D24", "#1C313D", 10));
        box.setPadding(8, 4, 8, 4);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(2, 0, 2, 0);
        box.setLayoutParams(lp);

        TextView lbl = new TextView(this);
        lbl.setText(titulo);
        lbl.setTextColor(Color.parseColor("#8FA3B0"));
        lbl.setTextSize(8);
        lbl.setSingleLine(true);

        TextView val = new TextView(this);
        val.setText(valorInicial);
        val.setTextColor(Color.WHITE);
        val.setTextSize(9.5f);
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
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setSingleLine(true);
        b.setTypeface(null, Typeface.BOLD);
        b.setTextColor(ativo ? Color.BLACK : Color.WHITE);
        b.setBackground(criarCard(ativo ? "#00E676" : "#132029", "#243B4A", 9));
        return b;
    }

    private void atualizarExpiracaoAutomatica() {
        boolean isPocket = corretoraAtual.toUpperCase(Locale.ROOT).contains("POCKET");
        if (modoTempo.equals("M1")) {
            if (mercadoAberto && isPocket) {
                tempoExpiracaoAtual = 120;
                txtWeakTag.setText("min. 80% | M1 Aberto: 2m");
            } else {
                tempoExpiracaoAtual = 60;
                txtWeakTag.setText("min. 80% | Exp: 1m (60s)");
            }
        } else if (modoTempo.equals("M5")) {
            tempoExpiracaoAtual = 300;
            txtWeakTag.setText("min. 80% | Retrac <=2m30 / Fluxo");
        } else {
            tempoExpiracaoAtual = 10;
            txtWeakTag.setText("min. 80% | Fluxo 10s");
        }
    }

    private void selecionarTempo(String modo, int segundosPadrao) {
        modoTempo = modo;
        tempoExpiracaoAtual = segundosPadrao;
        sinalTravado = false;
        emPreAlerta = false;
        emCooldown = false;
        framesConfirmados = 0;
        direcaoCandidata = "";

        btn10s.setBackground(criarCard(modo.equals("10s") ? "#00E676" : "#132029", "#243B4A", 9));
        btn10s.setTextColor(modo.equals("10s") ? Color.BLACK : Color.WHITE);
        btnM1.setBackground(criarCard(modo.equals("M1") ? "#00E676" : "#132029", "#243B4A", 9));
        btnM1.setTextColor(modo.equals("M1") ? Color.BLACK : Color.WHITE);
        btnM5.setBackground(criarCard(modo.equals("M5") ? "#00E676" : "#132029", "#243B4A", 9));
        btnM5.setTextColor(modo.equals("M5") ? Color.BLACK : Color.WHITE);

        atualizarExpiracaoAutomatica();
        exibirEstadoWait("Modo " + modoTempo + " pronto - aguardando...");
    }

    private void atualizarPlacar() {
        txtWins.setText(String.valueOf(wins));
        txtLosses.setText(String.valueOf(losses));
    }

    private void exibirEstadoScanning(String detalhe) {
        visorBox.setBackground(criarGradiente("#0D2B33", "#113C44", "#00E5FF", 14));
        String pontos = (scanStep % 3 == 0) ? "." : ((scanStep % 3 == 1) ? ".." : "...");
        scanStep++;
        txtPrincipal.setText("ANALISANDO" + pontos);
        txtPrincipal.setTextColor(Color.parseColor("#00E5FF"));
        txtSub.setText(detalhe);
    }

    private void exibirEstadoPreAlerta(String direcao, String motivo, int segsAntes) {
        visorBox.setBackground(criarGradiente("#332600", "#594300", "#FFD600", 14));
        txtPrincipal.setText("PREPARE " + direcao);
        txtPrincipal.setTextColor(Color.parseColor("#FFD600"));
        txtSub.setText(motivo + " | Entre em 00:0" + segsAntes);
    }

    private void exibirEstadoWait(String motivo) {
        visorBox.setBackground(criarCard("#121C24", "#243846", 14));
        txtPrincipal.setText("AGUARDANDO");
        txtPrincipal.setTextColor(Color.parseColor("#CFD8DC"));
        txtSub.setText(motivo);
        barraForca.setProgress(0);
        txtForcaValor.setText("0%");
        txtPattern.setText("Nenhum");
        txtQuality.setText("Baixa");
        txtQuality.setTextColor(Color.parseColor("#90A4AE"));
    }
