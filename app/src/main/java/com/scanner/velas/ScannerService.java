package com.scanner.velas;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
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

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Scanner;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

public class ScannerService extends Service {

    private static final String GEMINI_API_KEY = "AQ.Ab8RN6K5ITwk_JZPgN4HdzU9qyALGMRKH-6eBMONKM_irkdP0g";
    private static final String CHANNEL_ID = "ScannerVelasChannel";

    private WindowManager windowManager;
    private LinearLayout rootView;
    private LinearLayout visorBox;

    private TextView txtWins, txtLosses;
    private TextView txtRelogio, txtLiveBadge, txtBarraModo;
    private TextView txtPrincipal, txtSub, txtForcaValor, txtWeakTag;
    private TextView txtTrend, txtLastCandle, txtPattern, txtQuality;
    private Button btnAuto, btnScan, btn10s, btnM1, btnM5;
    private Button btnMercado, btnPlacarModo;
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

    private int wins = 0;
    private int losses = 0;
    private int precoEntradaY = 0;
    private String direcaoOperacaoAtual = "";
    private String estrategiaOperacaoAtual = "";
    private boolean jaContabilizouOperacao = false;

    private int painelX = 14;
    private int painelY = 120;
    private static final int PAINEL_LARGURA = 740;

    private int framesConfirmados = 0;
    private String direcaoCandidata = "";
    private String estrategiaCandidata = "";
    private int scanStep = 0;

    private long ultimaChamadaIAMs = 0;
    private volatile String parecerIACloud = "";

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

     @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        iniciarNotificacao();
        if (rootView == null) {
            iniciarJanelaFlutuante();
            iniciarRelogioEControle();
        }
        if (intent != null && mediaProjection == null) {
            int resultCode = intent.getIntExtra("resultCode", intent.getIntExtra("code", -1));
            Intent data = intent.getParcelableExtra("data");
            if (data == null) {
                data = intent.getParcelableExtra("intent");
            }
            if (resultCode == android.app.Activity.RESULT_OK && data != null) {
                MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
                if (mpm != null) {
                    mediaProjection = mpm.getMediaProjection(resultCode, data);
                    configurarCaptura();
                }
            }
        }
            return START_STICKY;
    }
    }


        
    private void iniciarNotificacao() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "Kestrel Scanner IA", NotificationManager.IMPORTANCE_LOW);
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) manager.createNotificationChannel(channel);
        }
        Notification notification = new Notification.Builder(this, CHANNEL_ID)
            
                .setContentTitle("KESTREL SCANNER IA")
                .setContentText("Analise rapida ativa")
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

        // CARD SUPERIOR: PLACAR BEM ESPACADO
        LinearLayout cardPlacar = new LinearLayout(this);
        cardPlacar.setOrientation(LinearLayout.HORIZONTAL);
        cardPlacar.setGravity(Gravity.CENTER_VERTICAL);
        cardPlacar.setBackground(criarCard("#F20A1217", "#1D424D", 20));
        cardPlacar.setPadding(16, 12, 16, 12);
        LinearLayout.LayoutParams cardPlacarLp = new LinearLayout.LayoutParams(
                PAINEL_LARGURA, LinearLayout.LayoutParams.WRAP_CONTENT);
        cardPlacarLp.setMargins(0, 0, 0, 10);
        cardPlacar.setLayoutParams(cardPlacarLp);

        TextView lblWin = new TextView(this);
        lblWin.setText("WIN: ");
        lblWin.setTextColor(Color.parseColor("#B0C4CE"));
        lblWin.setTextSize(10);
        lblWin.setTypeface(null, Typeface.BOLD);

        txtWins = new TextView(this);
        txtWins.setText("0");
        txtWins.setTextColor(Color.parseColor("#00E676"));
        txtWins.setTextSize(18);
        txtWins.setTypeface(null, Typeface.BOLD);
        txtWins.setPadding(0, 0, 14, 0);

        TextView lblLoss = new TextView(this);
        lblLoss.setText("LOSS: ");
        lblLoss.setTextColor(Color.parseColor("#B0C4CE"));
        lblLoss.setTextSize(10);
        lblLoss.setTypeface(null, Typeface.BOLD);

        txtLosses = new TextView(this);
        txtLosses.setText("0");
        txtLosses.setTextColor(Color.parseColor("#FF5252"));
        txtLosses.setTextSize(18);
        txtLosses.setTypeface(null, Typeface.BOLD);
        txtLosses.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        btnPlacarModo = criarBotaoMini("AUTO", "#0D2B33", "#00E5FF", "#00E5FF");
        btnPlacarModo.setOnClickListener(v -> {
            placarAuto = !placarAuto;
            placarAutomatico = placarAuto;
            btnPlacarModo.setText(placarAuto ? "AUTO" : "MANUAL");
            btnPlacarModo.setTextColor(placarAuto ? Color.parseColor("#00E5FF") : Color.parseColor("#FFD600"));
        });

        Button btnAddWin = criarBotaoMini("+W", "#0E2D1E", "#00E676", "#00E676");
        btnAddWin.setOnClickListener(v -> {
            wins++;
            atualizarPlacar();
        });

        Button btnAddLoss = criarBotaoMini("+L", "#331218", "#FF5252", "#FF5252");
        btnAddLoss.setOnClickListener(v -> {
            losses++;
            atualizarPlacar();
        });

        Button btnZerar = criarBotaoMini("ZERAR", "#18262F", "#455A64", "#CFD8DC");
        btnZerar.setOnClickListener(v -> {
            wins = 0;
            losses = 0;
            atualizarPlacar();
        });

        LinearLayout.LayoutParams miniLp1 = new LinearLayout.LayoutParams(92, 46);
        miniLp1.setMargins(4, 0, 4, 0);
        LinearLayout.LayoutParams miniLp2 = new LinearLayout.LayoutParams(64, 46);
        miniLp2.setMargins(3, 0, 3, 0);
        LinearLayout.LayoutParams miniLp3 = new LinearLayout.LayoutParams(64, 46);
        miniLp3.setMargins(3, 0, 3, 0);
        LinearLayout.LayoutParams miniLp4 = new LinearLayout.LayoutParams(86, 46);
        miniLp4.setMargins(3, 0, 0, 0);

        cardPlacar.addView(lblWin);
        cardPlacar.addView(txtWins);
        cardPlacar.addView(lblLoss);
        cardPlacar.addView(txtLosses);
        cardPlacar.addView(btnPlacarModo, miniLp1);
        cardPlacar.addView(btnAddWin, miniLp2);
        cardPlacar.addView(btnAddLoss, miniLp3);
        cardPlacar.addView(btnZerar, miniLp4);
        rootView.addView(cardPlacar);

        // PAINEL PRINCIPAL MAIS ALTO E ESPACADO
        LinearLayout painel = new LinearLayout(this);
        painel.setOrientation(LinearLayout.VERTICAL);
        painel.setBackground(criarCard("#F20A1217", "#1D424D", 22));
        painel.setPadding(16, 14, 16, 16);
        painel.setLayoutParams(new LinearLayout.LayoutParams(
                PAINEL_LARGURA, LinearLayout.LayoutParams.WRAP_CONTENT));

        // TOPO: MARCA + MERCADO + AO VIVO + FECHAR
        LinearLayout topo = new LinearLayout(this);
        topo.setOrientation(LinearLayout.HORIZONTAL);
        topo.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams topoLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        topoLp.setMargins(0, 0, 0, 10);
        topo.setLayoutParams(topoLp);

        TextView marca = new TextView(this);
        marca.setText("KESTREL SCANNER IA");
        marca.setTextColor(Color.WHITE);
        marca.setTextSize(10);
        marca.setTypeface(null, Typeface.BOLD);
        marca.setSingleLine(true);
        marca.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        btnMercado = criarBotaoMini("OTC", "#162630", "#00E5FF", "#00E5FF");
        btnMercado.setOnClickListener(v -> {
            mercadoAberto = !mercadoAberto;
            btnMercado.setText(mercadoAberto ? "ABERTO" : "OTC");
            btnMercado.setTextColor(mercadoAberto ? Color.parseColor("#FFD600") : Color.parseColor("#00E5FF"));
            atualizarExpiracaoAutomatica();
        });
        LinearLayout.LayoutParams mercLp = new LinearLayout.LayoutParams(105, 44);
        mercLp.setMargins(6, 0, 6, 0);

        txtLiveBadge = new TextView(this);
        txtLiveBadge.setText("AO VIVO");
        txtLiveBadge.setTextColor(Color.parseColor("#00E676"));
        txtLiveBadge.setTextSize(9);
        txtLiveBadge.setTypeface(null, Typeface.BOLD);
        txtLiveBadge.setGravity(Gravity.CENTER);
        txtLiveBadge.setBackground(criarCard("#0B2B22", "#00E676", 10));
        LinearLayout.LayoutParams liveLp = new LinearLayout.LayoutParams(105, 44);
        liveLp.setMargins(0, 0, 8, 0);
        txtLiveBadge.setLayoutParams(liveLp);

        TextView btnFechar = new TextView(this);
        btnFechar.setText("X");
        btnFechar.setTextColor(Color.WHITE);
        btnFechar.setTextSize(12);
        btnFechar.setTypeface(null, Typeface.BOLD);
        btnFechar.setGravity(Gravity.CENTER);
        btnFechar.setBackground(criarCard("#4A141C", "#FF5252", 10));
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(54, 44);
        btnFechar.setLayoutParams(closeLp);
        btnFechar.setOnClickListener(v -> stopSelf());

        topo.addView(marca);
        topo.addView(btnMercado, mercLp);
        topo.addView(txtLiveBadge);
        topo.addView(btnFechar);
        painel.addView(topo);

        // BARRA INSTANTANEA DE MODO E EXPIRACAO (SEM TRAVAR DETECTANDO PAR)
        txtBarraModo = new TextView(this);
        txtBarraModo.setText("MODO: M1 OTC  |  EXPIRACAO: 60s  |  ANALISE RAPIDA");
        txtBarraModo.setTextColor(Color.parseColor("#00E5FF"));
        txtBarraModo.setTextSize(9);
        txtBarraModo.setTypeface(null, Typeface.BOLD);
        txtBarraModo.setSingleLine(true);
        txtBarraModo.setGravity(Gravity.CENTER);
        txtBarraModo.setBackground(criarCard("#0E222B", "#1F4454", 10));
        txtBarraModo.setPadding(12, 8, 12, 8);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        barLp.setMargins(0, 0, 0, 10);
        txtBarraModo.setLayoutParams(barLp);
        painel.addView(txtBarraModo);

        // VISOR CENTRAL COM MAIS ALTURA
        visorBox = new LinearLayout(this);
        visorBox.setOrientation(LinearLayout.VERTICAL);
        visorBox.setGravity(Gravity.CENTER);
        visorBox.setBackground(criarGradiente("#0E2A32", "#123D46", "#00E5FF", 16));
        visorBox.setPadding(14, 16, 14, 16);

        txtPrincipal = new TextView(this);
        txtPrincipal.setText("AGUARDANDO");
        txtPrincipal.setTextColor(Color.WHITE);
        txtPrincipal.setTextSize(21);
        txtPrincipal.setTypeface(null, Typeface.BOLD);
        txtPrincipal.setGravity(Gravity.CENTER);

        txtSub = new TextView(this);
        txtSub.setText("Sem sinal claro - aguardando...");
        txtSub.setTextColor(Color.parseColor("#CFD8DC"));
        txtSub.setTextSize(10);
        txtSub.setGravity(Gravity.CENTER);
        txtSub.setPadding(0, 4, 0, 0);

        visorBox.addView(txtPrincipal);
        visorBox.addView(txtSub);
        painel.addView(visorBox);

        // FORCA DA VELA / SINAL
        LinearLayout rowForca = new LinearLayout(this);
        rowForca.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rfLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rfLp.setMargins(2, 10, 2, 4);
        rowForca.setLayoutParams(rfLp);

        TextView lblForca = new TextView(this);
        lblForca.setText("Forca da vela / sinal");
        lblForca.setTextColor(Color.parseColor("#90A4AE"));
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

        // RELOGIO ILUMINADO ABAIXO DA FORCA DO SINAL
        LinearLayout rowRelogio = new LinearLayout(this);
        rowRelogio.setOrientation(LinearLayout.HORIZONTAL);
        rowRelogio.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rRelLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rRelLp.setMargins(0, 8, 0, 10);
        rowRelogio.setLayoutParams(rRelLp);

        txtRelogio = new TextView(this);
        txtRelogio.setText("RELOGIO: 00:00:00");
        txtRelogio.setTextColor(Color.parseColor("#00E5FF"));
        txtRelogio.setTextSize(11);
        txtRelogio.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        txtRelogio.setBackground(criarCard("#0D2630", "#00E5FF", 10));
        txtRelogio.setPadding(12, 6, 12, 6);

        txtWeakTag = new TextView(this);
        txtWeakTag.setText("  min. 80% | Exp: 60s");
        txtWeakTag.setTextColor(Color.parseColor("#B0C4CE"));
        txtWeakTag.setTextSize(9);
        txtWeakTag.setTypeface(null, Typeface.BOLD);
        txtWeakTag.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        rowRelogio.addView(txtRelogio);
        rowRelogio.addView(txtWeakTag);
        painel.addView(rowRelogio);

        // GRADE HORIZONTAL DE 4 CARDS COM MAIS ALTURA
        LinearLayout gridDiag = new LinearLayout(this);
        gridDiag.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams gdLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        gdLp.setMargins(0, 0, 0, 12);
        gridDiag.setLayoutParams(gdLp);

        txtTrend = criarCardDiagnostico(gridDiag, "Tendencia", "Neutra");
        txtLastCandle = criarCardDiagnostico(gridDiag, "Vela Atual", "--");
        txtPattern = criarCardDiagnostico(gridDiag, "Estrategia", "Nenhuma");
        txtQuality = criarCardDiagnostico(gridDiag, "Qualidade", "Baixa");
        painel.addView(gridDiag);

        // BARRA INFERIOR DE BOTOES MAIS ALTA (52px)
        LinearLayout rowBotoes = new LinearLayout(this);
        rowBotoes.setOrientation(LinearLayout.HORIZONTAL);
        rowBotoes.setGravity(Gravity.CENTER_VERTICAL);

        btnScan = new Button(this);
        btnScan.setText("ESCANEAR");
        btnScan.setTextColor(Color.WHITE);
        btnScan.setTextSize(10);
        btnScan.setPadding(0, 0, 0, 0);
        btnScan.setTypeface(null, Typeface.BOLD);
        btnScan.setBackground(criarGradiente("#11404A", "#195B69", "#00E5FF", 12));
        btnScan.setOnClickListener(v -> {
            sinalTravado = false;
            emPreAlerta = false;
            emCooldown = false;
            framesConfirmados = 0;
            direcaoCandidata = "";
            parecerIACloud = "";
            exibirEstadoScanning("Escaneando agora...");
            capturarEAnalisar(true);
        });

        btnAuto = new Button(this);
        btnAuto.setText("AUTO: OFF");
        btnAuto.setTextColor(Color.WHITE);
        btnAuto.setTextSize(9);
        btnAuto.setPadding(0, 0, 0, 0);
        btnAuto.setTypeface(null, Typeface.BOLD);
        btnAuto.setBackground(criarCard("#16232B", "#2B404E", 12));
        btnAuto.setOnClickListener(v -> {
            escaneandoAuto = !escaneandoAuto;
            btnAuto.setText(escaneandoAuto ? "AUTO: ON" : "AUTO: OFF");
            btnAuto.setBackground(criarCard(escaneandoAuto ? "#00E676" : "#16232B", "#2B404E", 12));
            btnAuto.setTextColor(escaneandoAuto ? Color.BLACK : Color.WHITE);
            if (escaneandoAuto) {
                loopAuto();
            } else if (!sinalTravado && !emPreAlerta) {
                exibirEstadoWait("Auto pausado - aguardando...");
            }
        });

        btn10s = criarBotaoTempo("10s", false);
        btnM1 = criarBotaoTempo("M1", true);
        btnM5 = criarBotaoTempo("M5", false);

        btn10s.setOnClickListener(v -> selecionarTempo("10s"));
        btnM1.setOnClickListener(v -> selecionarTempo("M1"));
        btnM5.setOnClickListener(v -> selecionarTempo("M5"));

        LinearLayout.LayoutParams lpScan = new LinearLayout.LayoutParams(0, 52, 1.5f);
        LinearLayout.LayoutParams lpAuto = new LinearLayout.LayoutParams(0, 52, 1.4f);
        lpAuto.setMargins(6, 0, 6, 0);
        LinearLayout.LayoutParams lpT1 = new LinearLayout.LayoutParams(0, 52, 0.9f);
        LinearLayout.LayoutParams lpT2 = new LinearLayout.LayoutParams(0, 52, 0.9f);
        lpT2.setMargins(5, 0, 5, 0);
        LinearLayout.LayoutParams lpT3 = new LinearLayout.LayoutParams(0, 52, 0.9f);

        rowBotoes.addView(btnScan, lpScan);
        rowBotoes.addView(btnAuto, lpAuto);
        rowBotoes.addView(btn10s, lpT1);
        rowBotoes.addView(btnM1, lpT2);
        rowBotoes.addView(btnM5, lpT3);
        painel.addView(rowBotoes);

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
        params.gravity = Gravity.TOP | Gravity.START;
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
                        params.x = initialX + (int) (event.getRawX() - initialTouchX);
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

    private Button criarBotaoMini(String texto, String corFundo, String corBorda, String corTexto) {
        Button b = new Button(this);
        b.setText(texto);
        b.setTextSize(8);
        b.setPadding(0, 0, 0, 0);
        b.setTypeface(null, Typeface.BOLD);
        b.setTextColor(Color.parseColor(corTexto));
        b.setBackground(criarCard(corFundo, corBorda, 10));
        return b;
    }

    private TextView criarCardDiagnostico(LinearLayout linha, String titulo, String valorInicial) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(criarCard("#111D24", "#1F3644", 12));
        box.setPadding(10, 8, 10, 8);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(3, 0, 3, 0);
        box.setLayoutParams(lp);

        TextView lbl = new TextView(this);
        lbl.setText(titulo);
        lbl.setTextColor(Color.parseColor("#8FA3B0"));
        lbl.setTextSize(8);

        TextView val = new TextView(this);
        val.setText(valorInicial);
        val.setTextColor(Color.WHITE);
        val.setTextSize(10);
        val.setTypeface(null, Typeface.BOLD);
        val.setSingleLine(true);
        val.setPadding(0, 3, 0, 0);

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
        b.setBackground(criarCard(ativo ? "#00E676" : "#132029", "#243B4A", 10));
        return b;
    }

    private void atualizarExpiracaoAutomatica() {
        if (modoTempo.equals("10s")) {
            tempoExpiracaoAtual = 10;
        } else if (modoTempo.equals("M1")) {
            tempoExpiracaoAtual = mercadoAberto ? 120 : 60;
        } else {
            tempoExpiracaoAtual = 300;
        }
        String tipoMerc = mercadoAberto ? "ABERTO" : "OTC";
        txtWeakTag.setText("  min. 80% | Exp: " + tempoExpiracaoAtual + "s");
        txtBarraModo.setText("MODO: " + modoTempo + " " + tipoMerc + "  |  EXPIRACAO: " + tempoExpiracaoAtual + "s  |  ANALISE RAPIDA");
    }

    private void selecionarTempo(String modo) {
        modoTempo = modo;
        sinalTravado = false;
        emPreAlerta = false;
        emCooldown = false;
        framesConfirmados = 0;
        direcaoCandidata = "";

        btn10s.setBackground(criarCard(modo.equals("10s") ? "#00E676" : "#132029", "#243B4A", 10));
        btn10s.setTextColor(modo.equals("10s") ? Color.BLACK : Color.WHITE);

        btnM1.setBackground(criarCard(modo.equals("M1") ? "#00E676" : "#132029", "#243B4A", 10));
        btnM1.setTextColor(modo.equals("M1") ? Color.BLACK : Color.WHITE);

        btnM5.setBackground(criarCard(modo.equals("M5") ? "#00E676" : "#132029", "#243B4A", 10));
        btnM5.setTextColor(modo.equals("M5") ? Color.BLACK : Color.WHITE);

        atualizarExpiracaoAutomatica();
        exibirEstadoWait("Modo " + modoTempo + " pronto - aguardando...");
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

    private void exibirEstadoWait(String motivo) {
        visorBox.setBackground(criarCard("#121C24", "#243846", 16));
        txtPrincipal.setText("AGUARDANDO");
        txtPrincipal.setTextColor(Color.parseColor("#CFD8DC"));
        txtSub.setText(motivo);
        barraForca.setProgress(0);
        txtForcaValor.setText("0%");
        txtPattern.setText("Nenhuma");
        txtQuality.setText("Baixa");
        txtQuality.setTextColor(Color.parseColor("#90A4AE"));
    }
        private void iniciarRelogioEControle() {
        handler.post(new Runnable() {
            @Override
            public void run() {
                String hora = new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date());
                if (txtRelogio != null) {
                    txtRelogio.setText("RELOGIO: " + hora);
                }

                if (emPreAlerta) {
                    segundosPreAlerta--;
                    if (segundosPreAlerta > 0) {
                        txtSub.setText("PREPARE-SE • Entre em 00:0" + segundosPreAlerta + " (" + estrategiaCandidata + ")");
                    } else {
                        emPreAlerta = false;
                        confirmarEntradaFinal();
                    }
                } else if (sinalTravado) {
                    segundosRestantes--;
                    if (segundosRestantes > 0) {
                        String minStr = String.format(Locale.getDefault(), "%02d:%02d",
                                segundosRestantes / 60, segundosRestantes % 60);
                        txtSub.setText("Operacao ativa • Fecha em " + minStr);
                    } else {
                        if (!jaContabilizouOperacao) {
                            jaContabilizouOperacao = true;
                            if (placarAuto && placarAutomatico) {
                                verificarResultadoOperacao();
                            }
                        }
                        sinalTravado = false;
                        emCooldown = true;
                        segundosCooldown = modoTempo.equals("10s") ? 6 : 12;
                        exibirEstadoWait("Aguardando proxima oportunidade...");
                    }
                } else if (emCooldown) {
                    segundosCooldown--;
                    if (segundosCooldown <= 0) {
                        emCooldown = false;
                        framesConfirmados = 0;
                        direcaoCandidata = "";
                    }
                }
                handler.postDelayed(this, 1000);
            }
        });
    }

    private void confirmarEntradaFinal() {
        sinalTravado = true;
        direcaoOperacaoAtual = direcaoCandidata;
        estrategiaOperacaoAtual = estrategiaCandidata;
        jaContabilizouOperacao = false;
        segundosRestantes = tempoExpiracaoAtual;
        precoEntradaY = medirPrecoAtualNaTela();

        if (direcaoOperacaoAtual.equals("COMPRA")) {
            visorBox.setBackground(criarGradiente("#083B24", "#0F6B3E", "#00E676", 16));
            txtPrincipal.setText("COMPRA AGORA");
            txtPrincipal.setTextColor(Color.parseColor("#00E676"));
        } else {
            visorBox.setBackground(criarGradiente("#3B0D14", "#6E1824", "#FF5252", 16));
            txtPrincipal.setText("VENDA AGORA");
            txtPrincipal.setTextColor(Color.parseColor("#FF5252"));
        }
        txtSub.setText("ENTRE NA CORRETORA • Exp: " + tempoExpiracaoAtual + "s");
    }

    private void loopAuto() {
        if (!escaneandoAuto) return;
        if (!sinalTravado && !emCooldown && !emPreAlerta) {
            capturarEAnalisar(false);
        }
        handler.postDelayed(this::loopAuto, 1100);
    }

    private Bitmap capturarTelaCompleta() {
        if (imageReader == null) return null;
        Image image = imageReader.acquireLatestImage();
        if (image == null) return null;
        Image.Plane[] planes = image.getPlanes();
        ByteBuffer buffer = planes[0].getBuffer();
        int pixelStride = planes[0].getPixelStride();
        int rowStride = planes[0].getRowStride();
        int rowPadding = rowStride - pixelStride * screenWidth;

        Bitmap bitmap = Bitmap.createBitmap(
                screenWidth + rowPadding / pixelStride, screenHeight, Bitmap.Config.ARGB_8888);
        bitmap.copyPixelsFromBuffer(buffer);
        image.close();
        return Bitmap.createBitmap(bitmap, 0, 0, screenWidth, screenHeight);
    }

    private boolean estaDentroDoPainel(int x, int y) {
        return x >= (painelX - 10) && x <= (painelX + PAINEL_LARGURA + 10)
                && y >= (painelY - 10) && y <= (painelY + 520);
    }

    private int detectarClassificacaoVela(int pixel) {
        int r = Color.red(pixel);
        int g = Color.green(pixel);
        int b = Color.blue(pixel);
        int max = Math.max(r, Math.max(g, b));
        int min = Math.min(r, Math.min(g, b));
        if (max < 70 || (max - min) < 35) return 0;
        if (g > r + 25 && g >= b - 20) return 1;
        if (r > g + 25 && r > b + 15) return -1;
        return 0;
    }

    private int[] detectarAreaUniversalGrafico(Bitmap tela) {
        int w = tela.getWidth();
        int h = tela.getHeight();
        int yIni = (int) (h * 0.14);
        int yFim = (int) (h * 0.80);
        int xIni = (int) (w * 0.04);
        int xFim = (int) (w * 0.90);

        int minX = xFim, maxX = xIni, minY = yFim, maxY = yIni;
        int encontrados = 0;

        for (int x = xIni; x < xFim; x += 8) {
            for (int y = yIni; y < yFim; y += 8) {
                if (estaDentroDoPainel(x, y)) continue;
                if (detectarClassificacaoVela(tela.getPixel(x, y)) != 0) {
                    encontrados++;
                    if (x < minX) minX = x;
                    if (x > maxX) maxX = x;
                    if (y < minY) minY = y;
                    if (y > maxY) maxY = y;
                }
            }
        }
        if (encontrados < 15 || (maxX - minX) < 100 || (maxY - minY) < 100) {
            return new int[]{(int) (w * 0.05), (int) (h * 0.18), (int) (w * 0.85), (int) (h * 0.72)};
        }
        return new int[]{
                Math.max(0, minX - 10),
                Math.max(0, minY - 15),
                Math.min(w, maxX + 12),
                Math.min(h, maxY + 15)
        };
    }

    private int medirPrecoAtualNaTela() {
        Bitmap tela = capturarTelaCompleta();
        if (tela == null) return 0;
        int[] box = detectarAreaUniversalGrafico(tela);
        int xIni = box[0] + (int) ((box[2] - box[0]) * 0.72);
        int xFim = box[2];
        int yIni = box[1];
        int yFim = box[3];

        long somaY = 0;
        int count = 0;
        for (int x = xFim - 2; x >= xIni; x -= 2) {
            for (int y = yIni; y < yFim; y += 2) {
                if (estaDentroDoPainel(x, y)) continue;
                if (detectarClassificacaoVela(tela.getPixel(x, y)) != 0) {
                    somaY += y;
                    count++;
                }
            }
            if (count >= 12) break;
        }
        tela.recycle();
        return count > 0 ? (int) (somaY / count) : 0;
    }

    private void verificarResultadoOperacao() {
        Bitmap tela = capturarTelaCompleta();
        if (tela == null) return;
        int[] box = detectarAreaUniversalGrafico(tela);
        int xIni = box[0] + (int) ((box[2] - box[0]) * 0.75);
        int xFim = box[2];
        int yIni = box[1];
        int yFim = box[3];

        int verdes = 0, vermelhos = 0;
        long somaY = 0;
        int count = 0;

        for (int x = xFim - 2; x >= xIni; x -= 2) {
            for (int y = yIni; y < yFim; y += 2) {
                if (estaDentroDoPainel(x, y)) continue;
                int tipo = detectarClassificacaoVela(tela.getPixel(x, y));
                if (tipo == 1) {
                    verdes++;
                    somaY += y;
                    count++;
                } else if (tipo == -1) {
                    vermelhos++;
                    somaY += y;
                    count++;
                }
            }
            if (count >= 14) break;
        }
        tela.recycle();

        if (count == 0) return;
        int precoSaidaY = (int) (somaY / count);
        int deltaY = precoSaidaY - precoEntradaY;
        boolean ganhou;

        if (direcaoOperacaoAtual.equals("COMPRA")) {
            ganhou = (Math.abs(deltaY) >= 4) ? (deltaY < 0) : (verdes > vermelhos);
        } else {
            ganhou = (Math.abs(deltaY) >= 4) ? (deltaY > 0) : (vermelhos > verdes);
        }

        if (ganhou) wins++;
        else losses++;
        atualizarPlacar();
    }

    private void capturarEAnalisar(boolean leituraManual) {
        Bitmap tela = capturarTelaCompleta();
        if (tela == null) return;

        int[] box = detectarAreaUniversalGrafico(tela);
        Bitmap area = Bitmap.createBitmap(tela, box[0], box[1], box[2] - box[0], box[3] - box[1]);
        tela.recycle();

        analisarVelasEAtivo(area, leituraManual);
        area.recycle();
    }

    private void analisarVelasEAtivo(Bitmap area, boolean leituraManual) {
        int largura = area.getWidth();
        int altura = area.getHeight();
        int colunas = 24;
        int larguraColuna = Math.max(1, largura / colunas);

        int[] centroY = new int[colunas];
        int[] topoY = new int[colunas];
        int[] fundoY = new int[colunas];
        int[] dirVela = new int[colunas];

        for (int c = 0; c < colunas; c++) {
            int xStart = c * larguraColuna;
            int xEnd = Math.min(largura, xStart + larguraColuna);
            long somaY = 0;
            int minY = altura, maxY = 0;
            int verdes = 0, vermelhos = 0, total = 0;

            for (int x = xStart; x < xEnd; x += 2) {
                for (int y = 0; y < altura; y += 2) {
                    int tipo = detectarClassificacaoVela(area.getPixel(x, y));
                    if (tipo == 1) {
                        verdes++;
                        somaY += y;
                        total++;
                        if (y < minY) minY = y;
                        if (y > maxY) maxY = y;
                    } else if (tipo == -1) {
                        vermelhos++;
                        somaY += y;
                        total++;
                        if (y < minY) minY = y;
                        if (y > maxY) maxY = y;
                    }
                }
            }
            if (total > 2) {
                centroY[c] = (int) (somaY / total);
                topoY[c] = minY;
                fundoY[c] = maxY;
                dirVela[c] = (verdes >= vermelhos) ? 1 : -1;
            }
        }

        int primeiraY = 0, ultimaY = 0, penultimaY = 0;
        int dirAtual = 0, dirAnt = 0, dirAnt2 = 0;
        int atualTopo = 0, atualFundo = 0;
        int mudancasDirecao = 0, ultimoDir = 0;

        int suporteForteY = 0, resistenciaForteY = altura;
        int toquesSuporte = 0, toquesResistencia = 0;
        int velasLidas = 0;

        for (int c = 0; c < colunas; c++) {
            if (centroY[c] > 0) {
                velasLidas++;
                if (primeiraY == 0) primeiraY = centroY[c];
                penultimaY = ultimaY;
                ultimaY = centroY[c];
                dirAnt2 = dirAnt;
                dirAnt = dirAtual;
                dirAtual = dirVela[c];
                atualTopo = topoY[c];
                atualFundo = fundoY[c];

                if (c < colunas - 2) {
                    if (fundoY[c] > suporteForteY) suporteForteY = fundoY[c];
                    if (topoY[c] < resistenciaForteY) resistenciaForteY = topoY[c];
                }
                if (ultimoDir != 0 && dirVela[c] != ultimoDir) mudancasDirecao++;
                ultimoDir = dirVela[c];
            }
        }

        int zonaSR = (int) (altura * 0.055);
        for (int c = 0; c < colunas - 2; c++) {
            if (centroY[c] > 0) {
                if (Math.abs(fundoY[c] - suporteForteY) <= zonaSR) toquesSuporte++;
                if (Math.abs(topoY[c] - resistenciaForteY) <= zonaSR) toquesResistencia++;
            }
        }

        if (ultimaY == 0 || velasLidas < 12) {
            exibirEstadoWait("Posicione sobre as velas...");
            return;
        }

        int inclinacao = primeiraY - ultimaY;
        String trendStr = "Neutra";
        if (inclinacao > altura * 0.065) {
            trendStr = "Alta Forte";
            txtTrend.setTextColor(Color.parseColor("#00E676"));
        } else if (inclinacao < -altura * 0.065) {
            trendStr = "Baixa Forte";
            txtTrend.setTextColor(Color.parseColor("#FF5252"));
        } else {
            txtTrend.setTextColor(Color.WHITE);
        }
        txtTrend.setText(trendStr);

        txtLastCandle.setText(dirAtual == 1 ? "Alta" : "Baixa");
        txtLastCandle.setTextColor(dirAtual == 1 ? Color.parseColor("#00E676") : Color.parseColor("#FF5252"));

        int seg = Integer.parseInt(new SimpleDateFormat("ss", Locale.getDefault()).format(new Date()));
        int min = Integer.parseInt(new SimpleDateFormat("mm", Locale.getDefault()).format(new Date()));

        String direcaoEncontrada = "";
        String estrategia = "Nenhuma";
        int score = 0;
        int segsParaEntrada = 0;

        if (modoTempo.equals("10s")) {
            if (mudancasDirecao >= 9) {
                exibirEstadoWait("Lateralidade em 10s - aguardando...");
                return;
            }
            if (trendStr.equals("Alta Forte") && dirAtual == 1 && dirAnt == 1 && dirAnt2 == 1) {
                direcaoEncontrada = "COMPRA";
                estrategia = "Fluxo 10s";
                score = 88;
            } else if (trendStr.equals("Baixa Forte") && dirAtual == -1 && dirAnt == -1 && dirAnt2 == -1) {
                direcaoEncontrada = "VENDA";
                estrategia = "Fluxo 10s";
                score = 88;
            }
        } else if (modoTempo.equals("M1")) {
            int alturaVela = Math.max(1, atualFundo - atualTopo);
            boolean altaVolatilidade = alturaVela > (altura * 0.36);

            if (seg >= 10 && seg <= 32 && !altaVolatilidade) {
                boolean bateuSupForte = (toquesSuporte >= 2) && (Math.abs(atualFundo - suporteForteY) <= zonaSR);
                boolean bateuResForte = (toquesResistencia >= 2) && (Math.abs(atualTopo - resistenciaForteY) <= zonaSR);

                if (bateuSupForte && (atualFundo - ultimaY) > (alturaVela * 0.35)) {
                    direcaoEncontrada = "COMPRA";
                    estrategia = "Retracao S/R";
                    score = trendStr.equals("Alta Forte") ? 92 : 84;
                } else if (bateuResForte && (ultimaY - atualTopo) > (alturaVela * 0.35)) {
                    direcaoEncontrada = "VENDA";
                    estrategia = "Retracao S/R";
                    score = trendStr.equals("Baixa Forte") ? 92 : 84;
                }
            }

            if (direcaoEncontrada.isEmpty() && !altaVolatilidade && mudancasDirecao <= 8) {
                if (trendStr.equals("Alta Forte") && dirAtual == 1 && dirAnt == 1 && ultimaY < penultimaY) {
                    direcaoEncontrada = "COMPRA";
                    estrategia = "Fluxo Limpo";
                    score = 86;
                    if (seg >= 52 && seg <= 58) segsParaEntrada = 60 - seg;
                } else if (trendStr.equals("Baixa Forte") && dirAtual == -1 && dirAnt == -1 && ultimaY > penultimaY) {
                    direcaoEncontrada = "VENDA";
                    estrategia = "Fluxo Limpo";
                    score = 86;
                    if (seg >= 52 && seg <= 58) segsParaEntrada = 60 - seg;
                }
            }
        } else {
            int segsRestantesVelaM5 = ((4 - (min % 5)) * 60) + (60 - seg);
            int alturaVela = Math.max(1, atualFundo - atualTopo);

            if (segsRestantesVelaM5 <= 150 && segsRestantesVelaM5 >= 35) {
                boolean bateuSupM5 = (toquesSuporte >= 2) && (Math.abs(atualFundo - suporteForteY) <= zonaSR);
                boolean bateuResM5 = (toquesResistencia >= 2) && (Math.abs(atualTopo - resistenciaForteY) <= zonaSR);

                if (bateuSupM5 && (atualFundo - ultimaY) > (alturaVela * 0.35)) {
                    direcaoEncontrada = "COMPRA";
                    estrategia = "Retracao M5";
                    score = 91;
                    segsParaEntrada = 4;
                } else if (bateuResM5 && (ultimaY - atualTopo) > (alturaVela * 0.35)) {
                    direcaoEncontrada = "VENDA";
                    estrategia = "Retracao M5";
                    score = 91;
                    segsParaEntrada = 4;
                }
            }

            if (direcaoEncontrada.isEmpty() && mudancasDirecao <= 7) {
                boolean longeSR = (Math.abs(ultimaY - suporteForteY) > zonaSR * 1.6)
                        && (Math.abs(ultimaY - resistenciaForteY) > zonaSR * 1.6);
                if (longeSR && trendStr.equals("Alta Forte") && dirAtual == 1 && dirAnt == 1 && dirAnt2 == 1) {
                    direcaoEncontrada = "COMPRA";
                    estrategia = "Fluxo Vela M5";
                    score = 89;
                    if (segsRestantesVelaM5 <= 8) segsParaEntrada = segsRestantesVelaM5;
                } else if (longeSR && trendStr.equals("Baixa Forte") && dirAtual == -1 && dirAnt == -1 && dirAnt2 == -1) {
                    direcaoEncontrada = "VENDA";
                    estrategia = "Fluxo Vela M5";
                    score = 89;
                    if (segsRestantesVelaM5 <= 8) segsParaEntrada = segsRestantesVelaM5;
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
                exibirEstadoWait("IA filtrou ruido - aguardando...");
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
            estrategiaCandidata = estrategia;
            framesConfirmados = 1;
        }

        txtPattern.setText(estrategia);
        txtQuality.setText(score >= 88 ? "Alta" : "Media");
        txtQuality.setTextColor(score >= 88 ? Color.parseColor("#00E676") : Color.parseColor("#FFD600"));
        barraForca.setProgress(score);
        txtForcaValor.setText(score + "%");

        int exigido = leituraManual ? 1 : 2;
        if (framesConfirmados < exigido) {
            exibirEstadoScanning("Confirmando " + direcaoEncontrada + " (" + framesConfirmados + "/" + exigido + ")");
            return;
        }

        if (segsParaEntrada >= 2 && segsParaEntrada <= 8 && !leituraManual) {
            emPreAlerta = true;
            segundosPreAlerta = segsParaEntrada;
            visorBox.setBackground(criarGradiente("#3B2E08", "#664E0D", "#FFD600", 16));
            txtPrincipal.setText("PREPARE " + direcaoEncontrada);
            txtPrincipal.setTextColor(Color.parseColor("#FFD600"));
            txtSub.setText("PREPARE-SE • Entre em 00:0" + segundosPreAlerta + " (" + estrategia + ")");
            return;
        }

        confirmarEntradaFinal();
    }

    private void consultarGeminiCloud(Bitmap area, String direcao, String estrategia, String timeframe) {
        Bitmap copy = area.copy(Bitmap.Config.ARGB_8888, false);
        iaExecutor.execute(() -> {
            try {
                Bitmap reduzida = Bitmap.createScaledBitmap(copy, 360, 240, true);
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                reduzida.compress(Bitmap.CompressFormat.JPEG, 70, baos);
                String base64Img = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);
                reduzida.recycle();
                copy.recycle();

                String prompt = "Analyze this candlestick chart on " + timeframe + ". Strategy: " + estrategia
                        + ", Direction: " + direcao + ". Is this a clean high-probability entry without noise? Reply ONLY YES or NO.";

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
                conn.setConnectTimeout(3500);
                conn.setReadTimeout(3500);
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
        emPreAlerta = false;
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
