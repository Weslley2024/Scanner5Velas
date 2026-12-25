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
    private boolean placarAutomatico = true;
    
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
                        visorBox.setBackground(criarGradiente("#3B2D08", "#6B510E", "#FFD600", 14));
                        txtPrincipal.setText("PREPARE " + (direcaoOperacaoAtual.equals("BUY") ? "COMPRA" : "VENDA"));
                        txtPrincipal.setTextColor(Color.parseColor("#FFD600"));
                        txtSub.setText("Entre em 00:0" + aviso + " (" + modoTempo + ")");
                    } else {
                        if (direcaoOperacaoAtual.equals("BUY")) {
                            visorBox.setBackground(criarGradiente("#083B24", "#0F6B3E", "#00E676", 14));
                            txtPrincipal.setText("COMPRA");
                            txtPrincipal.setTextColor(Color.parseColor("#00E676"));
                        } else {
                            visorBox.setBackground(criarGradiente("#3B0D14", "#6E1824", "#FF5252", 14));
                            txtPrincipal.setText("VENDA");
                            txtPrincipal.setTextColor(Color.parseColor("#FF5252"));
                        }
                        txtSub.setText("Operando (" + modoTempo + ") - Restam " + segundosRestantes + "s");
                    }

                    if (segundosRestantes == 0) {
                        if (placarAutomatico) {
                            verificarResultadoOperacaoReal();
                        }
                        sinalTravado = false;
                        emCooldown = true;
                        segundosCooldown = modoTempo.equals("M5") ? 25 : (modoTempo.equals("M1") ? 12 : 5);
                        exibirEstadoWait("Pausa anti-ruido (" + segundosCooldown + "s)...");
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
        handler.postDelayed(this::loopAuto, 700);
    }

    private boolean estaDentroDoPainel(int x, int y) {
        if (rootView == null || rootView.getWidth() == 0) return false;
        int[] loc = new int[2];
        rootView.getLocationOnScreen(loc);
        return x >= (loc[0] - 8) && x <= (loc[0] + rootView.getWidth() + 8)
                && y >= (loc[1] - 8) && y <= (loc[1] + rootView.getHeight() + 8);
    }

    private boolean isCandleAlta(int r, int g, int b) {
        return (g > r + 22 && g > b + 15) || (g > 130 && b > 130 && r < 95);
    }

    private boolean isCandleBaixa(int r, int g, int b) {
        return (r > g + 22 && r > b + 15) || (r > 150 && g < 100 && b < 110);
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

            long agora = System.currentTimeMillis();
            if (GEMINI_API_KEY != null && !GEMINI_API_KEY.trim().isEmpty() && (agora - ultimaLeituraParMs > 12000 || leituraManual)) {
                ultimaLeituraParMs = agora;
                detectarParECorretora(fullBitmap);
            }

            boolean paisagem = screenWidth > screenHeight;
            int x = paisagem ? (int) (screenWidth * 0.04) : (int) (screenWidth * 0.03);
            int y = paisagem ? (int) (screenHeight * 0.14) : (int) (screenHeight * 0.18);
            int w = paisagem ? (int) (screenWidth * 0.68) : (int) (screenWidth * 0.82);
            int h = paisagem ? (int) (screenHeight * 0.68) : (int) (screenHeight * 0.54);

            if (w > 40 && h > 40) {
                Bitmap recorte = Bitmap.createBitmap(fullBitmap, x, y, w, h);
                analisarGraficoUniversal(recorte, x, y, leituraManual);
                recorte.recycle();
            }
            fullBitmap.recycle();
        } finally {
            image.close();
        }
    }

    private int medirPrecoPontaDireitaY() {
        if (imageReader == null) return 0;
        Image image = imageReader.acquireLatestImage();
        if (image == null) return 0;
        try {
            Image.Plane plane = (Image.Plane) Arrays.asList(image.getPlanes()).get(0);
            ByteBuffer buffer = plane.getBuffer();
            int pixelStride = plane.getPixelStride();
            int rowStride = plane.getRowStride();
            int rowPadding = rowStride - pixelStride * screenWidth;

            Bitmap fullBitmap = Bitmap.createBitmap(screenWidth + rowPadding / pixelStride, screenHeight, Bitmap.Config.ARGB_8888);
            fullBitmap.copyPixelsFromBuffer(buffer);

            boolean paisagem = screenWidth > screenHeight;
            int xIni = paisagem ? (int) (screenWidth * 0.56) : (int) (screenWidth * 0.68);
            int xFim = paisagem ? (int) (screenWidth * 0.72) : (int) (screenWidth * 0.85);
            int yIni = paisagem ? (int) (screenHeight * 0.14) : (int) (screenHeight * 0.18);
            int yFim = paisagem ? (int) (screenHeight * 0.82) : (int) (screenHeight * 0.72);

            int ultimaColunaX = -1;
            for (int x = xFim - 2; x >= xIni; x -= 2) {
                int hits = 0;
                for (int y = yIni; y < yFim; y += 3) {
                    if (estaDentroDoPainel(x, y)) continue;
                    int p = fullBitmap.getPixel(x, y);
                    int r = Color.red(p), g = Color.green(p), b = Color.blue(p);
                    if (isCandleAlta(r, g, b) || isCandleBaixa(r, g, b)) {
                        hits++;
                    }
                }
                if (hits >= 3) {
                    ultimaColunaX = x;
                    break;
                }
            }

            int resultadoY = 0;
            if (ultimaColunaX > 0) {
                int somaY = 0, count = 0;
                for (int x = Math.max(xIni, ultimaColunaX - 6); x <= ultimaColunaX; x += 2) {
                    for (int y = yIni; y < yFim; y += 2) {
                        if (estaDentroDoPainel(x, y)) continue;
                        int p = fullBitmap.getPixel(x, y);
                        int r = Color.red(p), g = Color.green(p), b = Color.blue(p);
                        if (isCandleAlta(r, g, b) || isCandleBaixa(r, g, b)) {
                            somaY += y;
                            count++;
                        }
                    }
                }
                if (count > 0) resultadoY = somaY / count;
            }
            fullBitmap.recycle();
            return resultadoY;
        } finally {
            image.close();
        }
    }

    private void verificarResultadoOperacaoReal() {
        if (jaContabilizouOperacao || precoEntradaY == 0) return;
        int precoSaidaY = medirPrecoPontaDireitaY();
        if (precoSaidaY == 0) return;

        int diferencaY = precoEntradaY - precoSaidaY;
        if (Math.abs(diferencaY) < 3) return;

        jaContabilizouOperacao = true;
        if (direcaoOperacaoAtual.equals("BUY")) {
            if (precoSaidaY < precoEntradaY) {
                wins++;
            } else {
                losses++;
            }
        } else if (direcaoOperacaoAtual.equals("SELL")) {
            if (precoSaidaY > precoEntradaY) {
                wins++;
            } else {
                losses++;
            }
        }
        atualizarPlacar();
    }

    private void analisarGraficoUniversal(Bitmap area, int offsetX, int offsetY, boolean leituraManual) {
        int largura = area.getWidth();
        int altura = area.getHeight();
        int colunas = 18;
        int fatia = largura / colunas;

        SparseIntArray dir = new SparseIntArray();
        SparseIntArray centroY = new SparseIntArray();
        SparseIntArray topoY = new SparseIntArray();
        SparseIntArray fundoY = new SparseIntArray();
        SparseIntArray corpoPx = new SparseIntArray();

        int resistenciaForteY = altura;
        int suporteForteY = 0;
        int colunasAtivas = 0;

        for (int i = 0; i < colunas; i++) {
            int pxV = 0, pxR = 0, somaY = 0, totalPx = 0;
            int minY = altura, maxY = 0;

            for (int x = i * fatia + 2; x < (i + 1) * fatia - 2; x += 2) {
                for (int y = 4; y < altura - 4; y += 2) {
                    if (estaDentroDoPainel(offsetX + x, offsetY + y)) continue;
                    int p = area.getPixel(x, y);
                    int r = Color.red(p), g = Color.green(p), b = Color.blue(p);

                    boolean alta = isCandleAlta(r, g, b);
                    boolean baixa = isCandleBaixa(r, g, b);

                    if (alta || baixa) {
                        if (alta) pxV++;
                        else pxR++;
                        somaY += y;
                        totalPx++;
                        if (y < minY) minY = y;
                        if (y > maxY) maxY = y;
                    }
                }
            }

            if (totalPx > 5) {
                colunasAtivas++;
                dir.put(i, (pxV >= pxR) ? 1 : -1);
                centroY.put(i, somaY / totalPx);
                topoY.put(i, minY);
                fundoY.put(i, maxY);
                corpoPx.put(i, totalPx);

                if (i < colunas - 2) {
                    if (minY < resistenciaForteY) resistenciaForteY = minY;
                    if (maxY > suporteForteY) suporteForteY = maxY;
                }
            }
        }

        if (colunasAtivas < 6) {
            exibirEstadoWait("Grafico nao detectado - aguardando...");
            return;
        }

        int margemSR = (int) (altura * 0.065);
        int toquesResistencia = 0;
        int toquesSuporte = 0;
        for (int i = 0; i < colunas - 2; i++) {
            if (topoY.get(i) > 0 && Math.abs(topoY.get(i) - resistenciaForteY) <= margemSR) toquesResistencia++;
            if (fundoY.get(i) > 0 && Math.abs(fundoY.get(i) - suporteForteY) <= margemSR) toquesSuporte++;
        }

        int alternancias = 0;
        int dirAntLoop = 0;
        for (int i = colunas - 9; i < colunas; i++) {
            int d = dir.get(i);
            if (d != 0) {
                if (dirAntLoop != 0 && d != dirAntLoop) alternancias++;
                dirAntLoop = d;
            }
        }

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
        if (inclinacao > (altura * 0.06)) trendStr = "Alta Forte";
        else if (inclinacao > (altura * 0.03)) trendStr = "Alta";
        else if (inclinacao < -(altura * 0.06)) trendStr = "Baixa Forte";
        else if (inclinacao < -(altura * 0.03)) trendStr = "Baixa";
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
        boolean altaVolatilidade = alturaVelaAtual > (altura * 0.34);

        txtLastCandle.setText(dirAtual == 1 ? "Alta" : (dirAtual == -1 ? "Baixa" : "--"));
        txtLastCandle.setTextColor(dirAtual == 1 ? Color.parseColor("#00E676") : Color.parseColor("#FF5252"));

        Calendar cal = Calendar.getInstance();
        int seg = cal.get(Calendar.SECOND);
        int min = cal.get(Calendar.MINUTE);

        String direcaoEncontrada = "";
        String estrategia = "Nenhum";
        int score = 0;
        int expiracaoReal = tempoExpiracaoAtual;
        int avisoAntecipadoSeg = 0;

        if (modoTempo.equals("10s")) {
            expiracaoReal = 10;
            if (alternancias <= 3 && !altaVolatilidade) {
                if (trendStr.startsWith("Alta") && dirAtual == 1 && dirAnt == 1 && dirAnt2 == 1) {
                    direcaoEncontrada = "BUY";
                    estrategia = "Fluxo 10s";
                    score = 88;
                    avisoAntecipadoSeg = 2;
                } else if (trendStr.startsWith("Baixa") && dirAtual == -1 && dirAnt == -1 && dirAnt2 == -1) {
                    direcaoEncontrada = "SELL";
                    estrategia = "Fluxo 10s";
                    score = 88;
                    avisoAntecipadoSeg = 2;
                }
            }
        } else if (modoTempo.equals("M1")) {
            boolean isPocket = corretoraAtual.toUpperCase(Locale.ROOT).contains("POCKET");
            expiracaoReal = (mercadoAberto && isPocket) ? 120 : 60;

            boolean tocouSupForte = (toquesSuporte >= 2 && atualFundo > 0 && Math.abs(atualFundo - suporteForteY) <= margemSR);
            boolean tocouResForte = (toquesResistencia >= 2 && atualTopo > 0 && Math.abs(atualTopo - resistenciaForteY) <= margemSR);

            if (seg >= 18 && seg <= 32 && !altaVolatilidade) {
                if (tocouSupForte && (atualFundo - atualY) > (alturaVelaAtual * 0.36)) {
                    direcaoEncontrada = "BUY";
                    estrategia = "Retracao S/R";
                    score = 89;
                    avisoAntecipadoSeg = 3;
                } else if (tocouResForte && (atualY - atualTopo) > (alturaVelaAtual * 0.36)) {
                    direcaoEncontrada = "SELL";
                    estrategia = "Retracao S/R";
                    score = 89;
                    avisoAntecipadoSeg = 3;
                }
            }

            if (direcaoEncontrada.isEmpty() && alternancias <= 3 && !altaVolatilidade && (seg >= 52 || leituraManual)) {
                if (trendStr.equals("Alta Forte") && dirAtual == 1 && dirAnt == 1 && !tocouResForte) {
                    direcaoEncontrada = "BUY";
                    estrategia = "Fluxo M1";
                    score = 87;
                    avisoAntecipadoSeg = leituraManual ? 2 : Math.max(2, 60 - seg);
                } else if (trendStr.equals("Baixa Forte") && dirAtual == -1 && dirAnt == -1 && !tocouSupForte) {
                    direcaoEncontrada = "SELL";
                    estrategia = "Fluxo M1";
                    score = 87;
                    avisoAntecipadoSeg = leituraManual ? 2 : Math.max(2, 60 - seg);
                }
            }
        } else if (modoTempo.equals("M5")) {
            int restoMin = min % 5;
            int segRestantesVelaM5 = ((4 - restoMin) * 60) + (60 - seg);
            expiracaoReal = segRestantesVelaM5;

            boolean tocouSupForte = (toquesSuporte >= 2 && atualFundo > 0 && Math.abs(atualFundo - suporteForteY) <= margemSR);
            boolean tocouResForte = (toquesResistencia >= 2 && atualTopo > 0 && Math.abs(atualTopo - resistenciaForteY) <= margemSR);

            if ((segRestantesVelaM5 >= 45 && segRestantesVelaM5 <= 150) || leituraManual) {
                if (tocouSupForte && (atualFundo - atualY) > (alturaVelaAtual * 0.35)) {
                    direcaoEncontrada = "BUY";
                    estrategia = "Retracao S/R M5";
                    score = 92;
                    avisoAntecipadoSeg = 4;
                } else if (tocouResForte && (atualY - atualTopo) > (alturaVelaAtual * 0.35)) {
                    direcaoEncontrada = "SELL";
                    estrategia = "Retracao S/R M5";
                    score = 92;
                    avisoAntecipadoSeg = 4;
                }
            }

            if (direcaoEncontrada.isEmpty() && alternancias <= 2 && !altaVolatilidade && !tocouSupForte && !tocouResForte) {
                if ((segRestantesVelaM5 >= 180 && segRestantesVelaM5 <= 285) || leituraManual) {
                    if (trendStr.equals("Alta Forte") && dirAtual == 1 && dirAnt == 1 && dirAnt2 == 1) {
                        direcaoEncontrada = "BUY";
                        estrategia = "Fluxo Vela M5";
                        score = 89;
                        avisoAntecipadoSeg = 4;
                    } else if (trendStr.equals("Baixa Forte") && dirAtual == -1 && dirAnt == -1 && dirAnt2 == -1) {
                        direcaoEncontrada = "SELL";
                        estrategia = "Fluxo Vela M5";
                        score = 89;
                        avisoAntecipadoSeg = 4;
                    }
                }
            }
        }

        if (!direcaoEncontrada.isEmpty() && GEMINI_API_KEY != null && !GEMINI_API_KEY.trim().isEmpty()) {
            long agora = System.currentTimeMillis();
            if (agora - ultimaChamadaIAMs > 11000) {
                ultimaChamadaIAMs = agora;
                consultarGeminiCloud(area, direcaoEncontrada, estrategia, modoTempo);
            }
            if (parecerIACloud.equals("NO")) {
                framesConfirmados = 0;
                direcaoCandidata = "";
                exibirEstadoWait("IA bloqueou ruido - aguardando...");
                return;
            } else if (parecerIACloud.equals("YES")) {
                score = Math.min(98, score + 4);
            }
        }

        if (direcaoEncontrada.isEmpty() || score < 80) {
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

        txtPattern.setText(estrategia);
        txtQuality.setText(score >= 88 ? "Alta" : "Media");
        txtQuality.setTextColor(score >= 88 ? Color.parseColor("#00E676") : Color.parseColor("#FFD600"));
        barraForca.setProgress(score);
        txtForcaValor.setText(score + "%");

        int exigido = leituraManual ? 1 : 2;
        if (framesConfirmados < exigido) {
            exibirEstadoScanning("Confirmando " + estrategia + " (" + framesConfirmados + "/" + exigido + ")");
            return;
        }

        sinalTravado = true;
        direcaoOperacaoAtual = direcaoEncontrada;
        jaContabilizouOperacao = false;
        tempoExpiracaoAtual = expiracaoReal;
        precoEntradaY = offsetY + atualY;
        segundosRestantes = expiracaoReal + avisoAntecipadoSeg;

        if (avisoAntecipadoSeg > 0) {
            visorBox.setBackground(criarGradiente("#3B2D08", "#6B510E", "#FFD600", 14));
            txtPrincipal.setText("PREPARE " + (direcaoEncontrada.equals("BUY") ? "COMPRA" : "VENDA"));
            txtPrincipal.setTextColor(Color.parseColor("#FFD600"));
            txtSub.setText("Entre em 00:0" + avisoAntecipadoSeg + " (" + estrategia + ")");
        } else {
            if (direcaoEncontrada.equals("BUY")) {
                visorBox.setBackground(criarGradiente("#083B24", "#0F6B3E", "#00E676", 14));
                txtPrincipal.setText("COMPRA");
                txtPrincipal.setTextColor(Color.parseColor("#00E676"));
            } else {
                visorBox.setBackground(criarGradiente("#3B0D14", "#6E1824", "#FF5252", 14));
                txtPrincipal.setText("VENDA");
                txtPrincipal.setTextColor(Color.parseColor("#FF5252"));
            }
            txtSub.setText("Entre agora (" + expiracaoReal + "s)");
        }
    }

    private void detectarParECorretora(Bitmap fullBitmap) {
        int wCrop = (int) (screenWidth * 0.55);
        int hCrop = (int) (screenHeight * 0.22);
        if (wCrop < 50 || hCrop < 30) return;
        Bitmap topoCrop = Bitmap.createBitmap(fullBitmap, 0, 0, wCrop, hCrop);
        iaExecutor.execute(() -> {
            try {
                Bitmap reduzida = Bitmap.createScaledBitmap(topoCrop, 360, 140, true);
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                reduzida.compress(Bitmap.CompressFormat.JPEG, 72, baos);
                String base64Img = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);
                reduzida.recycle();
                topoCrop.recycle();

                String prompt = "Identify the binary options broker name and the full trading asset pair shown at the top of this screen (example: Pocket Option|EUR/USD OTC or Quotex|GBP/JPY). Reply ONLY in format BROKER|ASSET.";
                String resposta = chamarGeminiAPI(prompt, base64Img);
                if (resposta != null && resposta.contains("|")) {
                    String[] partes = resposta.split(java.util.regex.Pattern.quote("|"));
                    if (partes.length >= 2) {
                        final String broker = partes[0].replaceAll("[^a-zA-Z0-9 /.-]", "").trim();
                        final String par = partes[1].replaceAll("[^a-zA-Z0-9 /.-]", "").trim();
                        if (!par.isEmpty()) {
                            corretoraAtual = broker.isEmpty() ? "UNIVERSAL" : broker;
                            parMoedaAtual = par;
                            handler.post(() -> {
                                if (txtParMoeda != null) {
                                    txtParMoeda.setText("PAR: " + parMoedaAtual);
                                }
                            });
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        });
    }

    private void consultarGeminiCloud(Bitmap area, String direcaoSugerida, String estrategia, String timeframe) {
        Bitmap copy = area.copy(Bitmap.Config.ARGB_8888, false);
        iaExecutor.execute(() -> {
            try {
                Bitmap reduzida = Bitmap.createScaledBitmap(copy, 360, 240, true);
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                reduzida.compress(Bitmap.CompressFormat.JPEG, 70, baos);
                String base64Img = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);
                reduzida.recycle();
                copy.recycle();

                String prompt = "Analyze this binary options candlestick chart on " + timeframe + " using strategy " + estrategia
                        + ". Confirm if a " + direcaoSugerida + " entry is clean with strong trend or real support/resistance rejection and low noise. Reply ONLY YES or NO.";
                String resp = chamarGeminiAPI(prompt, base64Img);
                if (resp != null) {
                    String upper = resp.toUpperCase(Locale.ROOT);
                    if (upper.contains("NO")) parecerIACloud = "NO";
                    else if (upper.contains("YES")) parecerIACloud = "YES";
                }
            } catch (Exception ignored) {
            }
        });
    }

    private String chamarGeminiAPI(String prompt, String base64Img) {
        try {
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
            conn.setConnectTimeout(4500);
            conn.setReadTimeout(4500);
            conn.setDoOutput(true);

            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }

            if (conn.getResponseCode() == 200) {
                Scanner sc = new Scanner(conn.getInputStream(), StandardCharsets.UTF_8.name());
                String delim = String.valueOf((char) 92) + "A";
                String raw = sc.useDelimiter(delim).hasNext() ? sc.next() : "";
                sc.close();
                JSONObject json = new JSONObject(raw);
                return json.getJSONArray("candidates")
                        .getJSONObject(0)
                        .getJSONObject("content")
                        .getJSONArray("parts")
                        .getJSONObject(0)
                        .getString("text");
            }
        } catch (Exception ignored) {
        }
        return null;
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
