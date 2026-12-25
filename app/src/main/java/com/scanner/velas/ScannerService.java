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
    private TextView txtRelogio, txtLiveBadge, txtWins, txtLosses, txtAtivoPar;
    private TextView txtPrincipal, txtSub, txtForcaValor, txtMinTag;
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
    private boolean placarAuto = true;
    private boolean mercadoAberto = false;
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
    private String corretoraDetectada = "UNIVERSAL";
    private String parDetectado = "BUSCANDO PAR...";
    private long ultimaChamadaIAMs = 0;
    private long ultimaDeteccaoParMs = 0;

    private int painelPosX = 16;
    private int painelPosY = 110;
    private int painelLargura = 610;
    private int painelAltura = 680;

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

        // PAINEL COMPACTO NA ALTURA E MAIS LARGO (610px) PARA NAO CORTAR INFORMACOES
        LinearLayout cardPlacar = new LinearLayout(this);
        cardPlacar.setOrientation(LinearLayout.VERTICAL);
        cardPlacar.setBackground(criarCard("#F20B1317", "#1B3B3B", 18));
        cardPlacar.setPadding(12, 6, 12, 6);
        LinearLayout.LayoutParams cardPlacarLp = new LinearLayout.LayoutParams(painelLargura, LinearLayout.LayoutParams.WRAP_CONTENT);
        cardPlacarLp.setMargins(0, 0, 0, 5);
        cardPlacar.setLayoutParams(cardPlacarLp);

        LinearLayout rowPlacarTop = new LinearLayout(this);
        rowPlacarTop.setOrientation(LinearLayout.HORIZONTAL);
        rowPlacarTop.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout colWins = new LinearLayout(this);
        colWins.setOrientation(LinearLayout.HORIZONTAL);
        colWins.setGravity(Gravity.CENTER);
        colWins.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView lblWins = new TextView(this);
        lblWins.setText("WIN: ");
        lblWins.setTextColor(Color.parseColor("#8FA3B0"));
        lblWins.setTextSize(8);
        lblWins.setTypeface(null, Typeface.BOLD);
        txtWins = new TextView(this);
        txtWins.setText("0");
        txtWins.setTextColor(Color.parseColor("#00E676"));
        txtWins.setTextSize(17);
        txtWins.setTypeface(null, Typeface.BOLD);
        colWins.addView(lblWins);
        colWins.addView(txtWins);

        LinearLayout colLosses = new LinearLayout(this);
        colLosses.setOrientation(LinearLayout.HORIZONTAL);
        colLosses.setGravity(Gravity.CENTER);
        colLosses.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView lblLosses = new TextView(this);
        lblLosses.setText("LOSS: ");
        lblLosses.setTextColor(Color.parseColor("#8FA3B0"));
        lblLosses.setTextSize(8);
        lblLosses.setTypeface(null, Typeface.BOLD);
        txtLosses = new TextView(this);
        txtLosses.setText("0");
        txtLosses.setTextColor(Color.parseColor("#FF5252"));
        txtLosses.setTextSize(17);
        txtLosses.setTypeface(null, Typeface.BOLD);
        colLosses.addView(lblLosses);
        colLosses.addView(txtLosses);

        btnPlacarModo = criarBotaoMini("PLACAR: AUTO", "#12343B", "#00E5FF", 8);
        btnPlacarModo.setOnClickListener(v -> {
            placarAuto = !placarAuto;
            btnPlacarModo.setText(placarAuto ? "PLACAR: AUTO" : "PLACAR: MANUAL");
            btnPlacarModo.setBackground(criarCard(placarAuto ? "#12343B" : "#2D2410", "#00E5FF", 8));
        });

        Button btnAddWin = criarBotaoMini("+WIN", "#0D2E20", "#00E676", 8);
        btnAddWin.setOnClickListener(v -> { wins++; atualizarPlacar(); });

        Button btnAddLoss = criarBotaoMini("+LOSS", "#361218", "#FF5252", 8);
        btnAddLoss.setOnClickListener(v -> { losses++; atualizarPlacar(); });

        Button btnZerar = criarBotaoMini("ZERAR", "#182630", "#8FA3B0", 8);
        btnZerar.setOnClickListener(v -> { wins = 0; losses = 0; atualizarPlacar(); });

        LinearLayout.LayoutParams pBtnLp = new LinearLayout.LayoutParams(0, 34, 0.9f);
        pBtnLp.setMargins(3, 0, 0, 0);
        LinearLayout.LayoutParams pModoLp = new LinearLayout.LayoutParams(0, 34, 1.4f);
        pModoLp.setMargins(3, 0, 0, 0);

        rowPlacarTop.addView(colWins);
        rowPlacarTop.addView(colLosses);
        rowPlacarTop.addView(btnPlacarModo, pModoLp);
        rowPlacarTop.addView(btnAddWin, pBtnLp);
        rowPlacarTop.addView(btnAddLoss, pBtnLp);
        rowPlacarTop.addView(btnZerar, pBtnLp);
        cardPlacar.addView(rowPlacarTop);
        rootView.addView(cardPlacar);

        // PAINEL PRINCIPAL LARGO E BAIXO (SEM SOBREPOSICAO)
        LinearLayout painel = new LinearLayout(this);
        painel.setOrientation(LinearLayout.VERTICAL);
        painel.setBackground(criarCard("#F20B1317", "#1B3B3B", 20));
        painel.setPadding(12, 8, 12, 8);
        painel.setLayoutParams(new LinearLayout.LayoutParams(painelLargura, LinearLayout.LayoutParams.WRAP_CONTENT));

        // TOPO: KESTREL + LIVE + OTC/ABERTO + BOTAO X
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

        btnMercado = criarBotaoMini("MERCADO: OTC", "#162630", "#00E5FF", 8);
        btnMercado.setOnClickListener(v -> {
            mercadoAberto = !mercadoAberto;
            btnMercado.setText(mercadoAberto ? "MERCADO: ABERTO" : "MERCADO: OTC");
            btnMercado.setBackground(criarCard(mercadoAberto ? "#2C220E" : "#162630", "#FFD600", 8));
            atualizarRegraExpiracao();
        });

        txtLiveBadge = new TextView(this);
        txtLiveBadge.setText("AO VIVO");
        txtLiveBadge.setTextColor(Color.parseColor("#00E676"));
        txtLiveBadge.setTextSize(8);
        txtLiveBadge.setTypeface(null, Typeface.BOLD);
        txtLiveBadge.setBackground(criarCard("#0B2920", "#00E676", 8));
        txtLiveBadge.setPadding(8, 3, 8, 3);
        LinearLayout.LayoutParams lvLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lvLp.setMargins(6, 0, 6, 0);
        txtLiveBadge.setLayoutParams(lvLp);

        Button btnFechar = new Button(this);
        btnFechar.setText("X");
        btnFechar.setTextColor(Color.WHITE);
        btnFechar.setTextSize(10);
        btnFechar.setTypeface(null, Typeface.BOLD);
        btnFechar.setPadding(0, 0, 0, 0);
        btnFechar.setBackground(criarCard("#4A141A", "#FF5252", 8));
        btnFechar.setOnClickListener(v -> stopSelf());

        topo.addView(marca);
        topo.addView(btnMercado, new LinearLayout.LayoutParams(155, 36));
        topo.addView(txtLiveBadge);
        topo.addView(btnFechar, new LinearLayout.LayoutParams(42, 36));
        painel.addView(topo);

        // ABA SEPARADA E LARGA PARA CORRETORA E PAR DE MOEDA COMPLETO
        LinearLayout abaPar = new LinearLayout(this);
        abaPar.setOrientation(LinearLayout.HORIZONTAL);
        abaPar.setGravity(Gravity.CENTER_VERTICAL);
        abaPar.setBackground(criarCard("#101E26", "#234252", 10));
        abaPar.setPadding(10, 4, 10, 4);
        LinearLayout.LayoutParams abaLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        abaLp.setMargins(0, 5, 0, 5);
        abaPar.setLayoutParams(abaLp);

        txtAtivoPar = new TextView(this);
        txtAtivoPar.setText("CORRETORA: UNIVERSAL  |  PAR: DETECTANDO...");
        txtAtivoPar.setTextColor(Color.parseColor("#00E5FF"));
        txtAtivoPar.setTextSize(9);
        txtAtivoPar.setTypeface(null, Typeface.BOLD);
        txtAtivoPar.setSingleLine(true);
        txtAtivoPar.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        abaPar.addView(txtAtivoPar);
        painel.addView(abaPar);

        // VISOR CENTRAL COMPACTO E LARGO
        visorBox = new LinearLayout(this);
        visorBox.setOrientation(LinearLayout.VERTICAL);
        visorBox.setGravity(Gravity.CENTER);
        visorBox.setBackground(criarGradiente("#0E2A32", "#123D46", "#00E5FF", 14));
        visorBox.setPadding(10, 8, 10, 8);

        txtPrincipal = new TextView(this);
        txtPrincipal.setText("AGUARDANDO");
        txtPrincipal.setTextColor(Color.WHITE);
        txtPrincipal.setTextSize(18);
        txtPrincipal.setTypeface(null, Typeface.BOLD);
        txtPrincipal.setGravity(Gravity.CENTER);
        txtPrincipal.setSingleLine(true);

        txtSub = new TextView(this);
        txtSub.setText("Analisando estrutura do grafico...");
        txtSub.setTextColor(Color.parseColor("#CFD8DC"));
        txtSub.setTextSize(9);
        txtSub.setGravity(Gravity.CENTER);
        txtSub.setSingleLine(true);

        visorBox.addView(txtPrincipal);
        visorBox.addView(txtSub);
        painel.addView(visorBox);

        // BARRA DE FORCA + RELOGIO ILUMINADO ABAIXO
        LinearLayout rowForca = new LinearLayout(this);
        rowForca.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rfLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rfLp.setMargins(2, 5, 2, 1);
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

        LinearLayout rowRelogio = new LinearLayout(this);
        rowRelogio.setOrientation(LinearLayout.HORIZONTAL);
        rowRelogio.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams relRowLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        relRowLp.setMargins(0, 3, 0, 3);
        rowRelogio.setLayoutParams(relRowLp);

        txtRelogio = new TextView(this);
        txtRelogio.setText("RELOGIO: 00:00:00");
        txtRelogio.setTextColor(Color.parseColor("#00E5FF"));
        txtRelogio.setTextSize(11);
        txtRelogio.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        txtRelogio.setBackground(criarCard("#0D242E", "#00E5FF", 8));
        txtRelogio.setPadding(10, 2, 10, 2);

        txtMinTag = new TextView(this);
        txtMinTag.setText("min. 78% | M1=60s");
        txtMinTag.setTextColor(Color.parseColor("#90A4AE"));
        txtMinTag.setTextSize(8);
        txtMinTag.setGravity(Gravity.END);
        txtMinTag.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        rowRelogio.addView(txtRelogio);
        rowRelogio.addView(txtMinTag);
        painel.addView(rowRelogio);

        // DIAGNOSTICO EM 4 COLUNAS HORIZONTAIS (DEIXA O PAINEL BAIXO E LARGO)
        LinearLayout gridHorizontal = new LinearLayout(this);
        gridHorizontal.setOrientation(LinearLayout.HORIZONTAL);
        txtTrend = criarCardDiagnosticoCompacto(gridHorizontal, "Tendencia", "Neutra");
        txtLastCandle = criarCardDiagnosticoCompacto(gridHorizontal, "Vela Atual", "--");
        txtPattern = criarCardDiagnosticoCompacto(gridHorizontal, "Estrategia", "Nenhum");
        txtQuality = criarCardDiagnosticoCompacto(gridHorizontal, "Qualidade", "Baixa");
        painel.addView(gridHorizontal);

        // CONTROLES NA BASE EM UMA LINHA UNICA: ESCANEAR + AUTO + 10s + M1 + M5
        LinearLayout rowBase = new LinearLayout(this);
        rowBase.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rbLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rbLp.setMargins(0, 6, 0, 0);
        rowBase.setLayoutParams(rbLp);

        btnScan = new Button(this);
        btnScan.setText("ESCANEAR");
        btnScan.setTextColor(Color.WHITE);
        btnScan.setTextSize(9);
        btnScan.setPadding(0, 0, 0, 0);
        btnScan.setTypeface(null, Typeface.BOLD);
        btnScan.setBackground(criarGradiente("#11404A", "#195B69", "#00E5FF", 10));
        btnScan.setOnClickListener(v -> {
            sinalTravado = false;
            emCooldown = false;
            framesConfirmados = 0;
            direcaoCandidata = "";
            parecerIACloud = "";
            exibirEstadoScanning("Analisando grafico e IA...");
            capturarEAnalisar(true);
        });

        btnAuto = new Button(this);
        btnAuto.setText("AUTO: OFF");
        btnAuto.setTextColor(Color.WHITE);
        btnAuto.setTextSize(8);
        btnAuto.setPadding(0, 0, 0, 0);
        btnAuto.setTypeface(null, Typeface.BOLD);
        btnAuto.setBackground(criarCard("#16232B", "#2B404E", 10));
        btnAuto.setOnClickListener(v -> {
            escaneandoAuto = !escaneandoAuto;
            btnAuto.setText(escaneandoAuto ? "AUTO: ON" : "AUTO: OFF");
            btnAuto.setBackground(criarCard(escaneandoAuto ? "#00E676" : "#16232B", "#2B404E", 10));
            btnAuto.setTextColor(escaneandoAuto ? Color.BLACK : Color.WHITE);
            if (escaneandoAuto) {
                loopAuto();
            } else if (!sinalTravado) {
                exibirEstadoWait("Modo automatico pausado...");
            }
        });

        btn10s = criarBotaoTempo("10s", false);
        btnM1 = criarBotaoTempo("M1", true);
        btnM5 = criarBotaoTempo("M5", false);
        btn10s.setOnClickListener(v -> selecionarTempo("10s"));
        btnM1.setOnClickListener(v -> selecionarTempo("M1"));
        btnM5.setOnClickListener(v -> selecionarTempo("M5"));

        LinearLayout.LayoutParams bScanLp = new LinearLayout.LayoutParams(0, 46, 1.4f);
        LinearLayout.LayoutParams bAutoLp = new LinearLayout.LayoutParams(0, 46, 1.2f);
        bAutoLp.setMargins(4, 0, 4, 0);
        LinearLayout.LayoutParams bTmpLp = new LinearLayout.LayoutParams(0, 46, 0.75f);
        bTmpLp.setMargins(2, 0, 0, 0);

        rowBase.addView(btnScan, bScanLp);
        rowBase.addView(btnAuto, bAutoLp);
        rowBase.addView(btn10s, bTmpLp);
        rowBase.addView(btnM1, bTmpLp);
        rowBase.addView(btnM5, bTmpLp);
        painel.addView(rowBase);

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

    private TextView criarCardDiagnosticoCompacto(LinearLayout linha, String titulo, String valorInicial) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(criarCard("#111D24", "#1C313D", 10));
        box.setPadding(6, 4, 6, 4);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(2, 2, 2, 0);
        box.setLayoutParams(lp);

        TextView lbl = new TextView(this);
        lbl.setText(titulo);
        lbl.setTextColor(Color.parseColor("#78909C"));
        lbl.setTextSize(7);
        lbl.setSingleLine(true);

        TextView val = new TextView(this);
        val.setText(valorInicial);
        val.setTextColor(Color.WHITE);
        val.setTextSize(8);
        val.setTypeface(null, Typeface.BOLD);
        val.setSingleLine(true);

        box.addView(lbl);
        box.addView(val);
        linha.addView(box);
        return val;
    }

    private Button criarBotaoMini(String texto, String fundo, String borda, int txtSize) {
        Button b = new Button(this);
        b.setText(texto);
        b.setTextColor(Color.WHITE);
        b.setTextSize(txtSize);
        b.setPadding(2, 0, 2, 0);
        b.setTypeface(null, Typeface.BOLD);
        b.setSingleLine(true);
        b.setBackground(criarCard(fundo, borda, 8));
        return b;
    }

    private Button criarBotaoTempo(String texto, boolean ativo) {
        Button b = new Button(this);
        b.setText(texto);
        b.setTextSize(8);
        b.setPadding(0, 0, 0, 0);
        b.setTypeface(null, Typeface.BOLD);
        b.setTextColor(ativo ? Color.BLACK : Color.WHITE);
        b.setBackground(criarCard(ativo ? "#00E676" : "#132029", "#243B4A", 8));
        return b;
    }

    private void atualizarRegraExpiracao() {
        boolean isPocket = corretoraDetectada.toUpperCase(Locale.ROOT).contains("POCKET");
        if (modoTempo.equals("10s")) {
            tempoExpiracaoAtual = 10;
            txtMinTag.setText("min. 80% | Exp: 10s");
        } else if (modoTempo.equals("M1")) {
            if (mercadoAberto && isPocket) {
                tempoExpiracaoAtual = 120;
                txtMinTag.setText("min. 78% | Pocket M1=2min");
            } else {
                tempoExpiracaoAtual = 60;
                txtMinTag.setText("min. 78% | M1=1min");
            }
        } else {
            tempoExpiracaoAtual = 300;
            txtMinTag.setText("min. 80% | M5 Mesma Vela");
        }
    }

    private void selecionarTempo(String modo) {
        modoTempo = modo;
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

        atualizarRegraExpiracao();
        exibirEstadoWait("Modo " + modoTempo + " pronto...");
    }

    private void atualizarPlacar() {
        txtWins.setText(String.valueOf(wins));
        txtLosses.setText(String.valueOf(losses));
    }

    private void exibirEstadoScanning(String detalhe) {
        visorBox.setBackground(criarGradiente("#0D2B33", "#113C44", "#00E5FF", 14));
        String pontos = (scanStep % 3 == 0) ? "." : ((scanStep % 3 == 1) ? ".." : "...");
        scanStep++;
        txtPrincipal.setText("ESCANEANDO" + pontos);
        txtPrincipal.setTextColor(Color.parseColor("#00E5FF"));
        txtSub.setText(detalhe);
    }

    private void exibirEstadoPreAlerta(String direcao, int segRestanteVela, String estrategia) {
        visorBox.setBackground(criarGradiente("#3B2E08", "#5E490C", "#FFD600", 14));
        txtPrincipal.setText("PREPARE " + (direcao.equals("BUY") ? "COMPRA" : "VENDA"));
        txtPrincipal.setTextColor(Color.parseColor("#FFD600"));
        txtSub.setText(estrategia + " | Entre em 00:0" + segRestanteVela);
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
                        txtSub.setText("ENTRE AGORA EM 00:0" + aviso + " (" + modoTempo + ")");
                    } else {
                        txtSub.setText("OPERACAO ATIVA (" + modoTempo + ") - " + segundosRestantes + "s");
                    }

                    if (segundosRestantes == 0) {
                        if (placarAuto) {
                            verificarResultadoOperacaoUniversal();
                        }
                        sinalTravado = false;
                        emCooldown = true;
                        segundosCooldown = modoTempo.equals("M5") ? 35 : (modoTempo.equals("M1") ? 15 : 6);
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

    private boolean estaDentroDoPainel(int px, int py) {
        int painelLeft = screenWidth - painelPosX - painelLargura - 10;
        int painelRight = screenWidth - painelPosX + 10;
        int painelTop = painelPosY - 10;
        int painelBottom = painelPosY + painelAltura;
        return (px >= painelLeft && px <= painelRight && py >= painelTop && py <= painelBottom);
    }

    private int classificarCorVela(int p) {
        int r = Color.red(p), g = Color.green(p), b = Color.blue(p);
        if (g > r + 24 && (g > b + 12 || b > r + 24)) return 1;
        if (r > g + 24 && r > b + 16) return -1;
        return 0;
    }

    private int[] detectarAreaGraficoUniversal(Bitmap full) {
        boolean paisagem = screenWidth > screenHeight;
        int xMin = paisagem ? (int) (screenWidth * 0.05) : (int) (screenWidth * 0.03);
        int xMax = paisagem ? (int) (screenWidth * 0.86) : (int) (screenWidth * 0.90);
        int yMin = paisagem ? (int) (screenHeight * 0.14) : (int) (screenHeight * 0.16);
        int yMax = paisagem ? (int) (screenHeight * 0.84) : (int) (screenHeight * 0.66);

        int melhorX1 = xMin, melhorX2 = xMax, melhorY1 = yMin, melhorY2 = yMax;
        int primeiroX = xMax, ultimoX = xMin, primeiroY = yMax, ultimoY = yMin;
        int hits = 0;

        for (int x = xMin; x < xMax; x += 6) {
            for (int y = yMin; y < yMax; y += 6) {
                if (estaDentroDoPainel(x, y)) continue;
                int c = classificarCorVela(full.getPixel(x, y));
                if (c != 0) {
                    hits++;
                    if (x < primeiroX) primeiroX = x;
                    if (x > ultimoX) ultimoX = x;
                    if (y < primeiroY) primeiroY = y;
                    if (y > ultimoY) ultimoY = y;
                }
            }
        }

        if (hits > 25 && (ultimoX - primeiroX) > 120 && (ultimoY - primeiroY) > 100) {
            melhorX1 = Math.max(xMin, primeiroX - 20);
            melhorX2 = Math.min(xMax, ultimoX + 20);
            melhorY1 = Math.max(yMin, primeiroY - 25);
            melhorY2 = Math.min(yMax, ultimoY + 25);
        }
        return new int[]{melhorX1, melhorY1, melhorX2 - melhorX1, melhorY2 - melhorY1};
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
            if (GEMINI_API_KEY != null && !GEMINI_API_KEY.trim().isEmpty() && (agora - ultimaDeteccaoParMs > 8000 || leituraManual)) {
                ultimaDeteccaoParMs = agora;
                detectarCorretoraEParCompleto(fullBitmap);
            }

            int[] box = detectarAreaGraficoUniversal(fullBitmap);
            if (box[2] > 60 && box[3] > 60) {
                Bitmap recorte = Bitmap.createBitmap(fullBitmap, box[0], box[1], box[2], box[3]);
                analisarGraficoCompleto(recorte, box[1], leituraManual);
                recorte.recycle();
            }
            fullBitmap.recycle();
        } finally {
            image.close();
        }
    }

    private int[] medirUltimaVelaUniversal(Bitmap full) {
        int[] box = detectarAreaGraficoUniversal(full);
        int xIni = box[0] + (int) (box[2] * 0.78);
        int xFim = box[0] + box[2];
        int yIni = box[1];
        int yFim = box[1] + box[3];

        int somaY = 0, count = 0, pxVerde = 0, pxVerm = 0;
        for (int x = xIni; x < xFim; x += 2) {
            for (int y = yIni; y < yFim; y += 2) {
                if (estaDentroDoPainel(x, y)) continue;
                int c = classificarCorVela(full.getPixel(x, y));
                if (c == 1) { pxVerde++; somaY += y; count++; }
                else if (c == -1) { pxVerm++; somaY += y; count++; }
            }
        }
        int corDominante = (pxVerde > pxVerm) ? 1 : ((pxVerm > pxVerde) ? -1 : 0);
        int centroY = count > 0 ? (somaY / count) : 0;
        return new int[]{centroY, corDominante};
    }

    private void verificarResultadoOperacaoUniversal() {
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

            int[] leitura = medirUltimaVelaUniversal(fullBitmap);
            fullBitmap.recycle();

            int precoSaidaY = leitura[0];
            int corFechamento = leitura[1];
            if (precoSaidaY == 0 && corFechamento == 0) return;

            jaContabilizouOperacao = true;
            if (direcaoOperacaoAtual.equals("BUY")) {
                if ((precoEntradaY > 0 && precoSaidaY < precoEntradaY - 3) || corFechamento == 1) {
                    wins++;
                } else {
                    losses++;
                }
            } else if (direcaoOperacaoAtual.equals("SELL")) {
                if ((precoEntradaY > 0 && precoSaidaY > precoEntradaY + 3) || corFechamento == -1) {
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

    private void analisarGraficoCompleto(Bitmap area, int offsetY, boolean leituraManual) {
        int largura = area.getWidth();
        int altura = area.getHeight();
        int colunas = 20;
        int fatia = largura / colunas;

        SparseIntArray dir = new SparseIntArray();
        SparseIntArray centroY = new SparseIntArray();
        SparseIntArray topoY = new SparseIntArray();
        SparseIntArray fundoY = new SparseIntArray();

        int resistenciaMacroY = altura;
        int suporteMacroY = 0;
        int colunasAtivas = 0;

        for (int i = 0; i < colunas; i++) {
            int pxV = 0, pxR = 0, somaY = 0, totalPx = 0;
            int minY = altura, maxY = 0;

            for (int x = i * fatia + 1; x < (i + 1) * fatia - 1; x += 2) {
                for (int y = 4; y < altura - 4; y += 2) {
                    int c = classificarCorVela(area.getPixel(x, y));
                    if (c != 0) {
                        if (c == 1) pxV++;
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

                // Leitura ampla das 18 velas anteriores para mapear Suporte e Resistencia forte
                if (i < colunas - 2) {
                    if (minY < resistenciaMacroY) resistenciaMacroY = minY;
                    if (maxY > suporteMacroY) suporteMacroY = maxY;
                }
            }
        }

        if (colunasAtivas < 6) {
            exibirEstadoWait("Posicione o grafico visivel...");
            return;
        }

        // Conta quantas velas anteriores confirmam a zona de S/R forte
        int margemSR = (int) (altura * 0.065);
        int toquesSuporteForte = 0;
        int toquesResistenciaForte = 0;
        for (int i = 0; i < colunas - 2; i++) {
            if (fundoY.get(i) > 0 && Math.abs(fundoY.get(i) - suporteMacroY) <= margemSR) toquesSuporteForte++;
            if (topoY.get(i) > 0 && Math.abs(topoY.get(i) - resistenciaMacroY) <= margemSR) toquesResistenciaForte++;
        }

        // Filtro Anti-Ruido (alternancias nas ultimas 8 velas)
        int alternancias = 0;
        int dirAntLoop = 0;
        for (int i = colunas - 8; i < colunas; i++) {
            int d = dir.get(i);
            if (d != 0) {
                if (dirAntLoop != 0 && d != dirAntLoop) alternancias++;
                dirAntLoop = d;
            }
        }

        // Tendencia Macro (leitura de 18 velas)
        int yIni = 0, cIni = 0;
        for (int i = 1; i <= 6; i++) { if (centroY.get(i) > 0) { yIni += centroY.get(i); cIni++; } }
        int yFim = 0, cFim = 0;
        for (int i = 13; i <= 18; i++) { if (centroY.get(i) > 0) { yFim += centroY.get(i); cFim++; } }
        int inclinacao = (cIni > 0 && cFim > 0) ? (yIni / cIni) - (yFim / cFim) : 0;

        String trendStr = "Neutra";
        if (inclinacao > (altura * 0.06)) trendStr = "Alta Forte";
        else if (inclinacao < -(altura * 0.06)) trendStr = "Baixa Forte";
        txtTrend.setText(trendStr);

        int idx1 = colunas - 1;
        int idx2 = colunas - 2;
        int idx3 = colunas - 3;
        int dir1 = dir.get(idx1);
        int dir2 = dir.get(idx2);
        int dir3 = dir.get(idx3);

        int yAtual = centroY.get(idx1);
        int topoAtual = topoY.get(idx1);
        int fundoAtual = fundoY.get(idx1);
        int alturaVelaAtual = Math.max(1, fundoAtual - topoAtual);

        txtLastCandle.setText(dir1 == 1 ? "Alta" : (dir1 == -1 ? "Baixa" : "--"));
        txtLastCandle.setTextColor(dir1 == 1 ? Color.parseColor("#00E676") : Color.parseColor("#FF5252"));

        Calendar cal = Calendar.getInstance();
        int seg = cal.get(Calendar.SECOND);
        int min = cal.get(Calendar.MINUTE);

        String direcaoEncontrada = "";
        String estrategia = "Nenhum";
        int score = 0;
        boolean preAlerta = false;
        int segAntecedencia = 0;
        int expiracaoOperacao = tempoExpiracaoAtual;

        if (modoTempo.equals("10s")) {
            // 10s: Fluxo forte continuo de 3 velas (sem ruido)
            if (alternancias <= 2 && trendStr.equals("Alta Forte") && dir1 == 1 && dir2 == 1 && dir3 == 1) {
                direcaoEncontrada = "BUY";
                estrategia = "Fluxo 10s";
                score = 86;
            } else if (alternancias <= 2 && trendStr.equals("Baixa Forte") && dir1 == -1 && dir2 == -1 && dir3 == -1) {
                direcaoEncontrada = "SELL";
                estrategia = "Fluxo 10s";
                score = 86;
            }
            expiracaoOperacao = 10;

        } else if (modoTempo.equals("M1")) {
            // M1: Confirmacao previa antes de S/R forte (leitura de varias velas) OU fluxo limpo sem ruido
            boolean zonaSupForte = (toquesSuporteForte >= 2 && fundoAtual > 0 && Math.abs(fundoAtual - suporteMacroY) <= margemSR);
            boolean zonaResForte = (toquesResistenciaForte >= 2 && topoAtual > 0 && Math.abs(topoAtual - resistenciaMacroY) <= margemSR);

            // 1) Confirmacao antes de S/R Forte (nos segundos finais :50-:59 para proxima vela OU confirmacao de rejeicao apos toque)
            if (zonaSupForte && (fundoAtual - yAtual) > (alturaVelaAtual * 0.36)) {
                direcaoEncontrada = "BUY";
                estrategia = "S/R Forte Conf.";
                score = 87;
            } else if (zonaResForte && (yAtual - topoAtual) > (alturaVelaAtual * 0.36)) {
                direcaoEncontrada = "SELL";
                estrategia = "S/R Forte Conf.";
                score = 87;
            }
            // 2) Continuidade de Fluxo Limpo (sem confundir com S/R e sem ruido)
            else if (alternancias <= 2 && alturaVelaAtual < (altura * 0.42)) {
                if (trendStr.equals("Alta Forte") && dir1 == 1 && dir2 == 1 && dir3 == 1) {
                    direcaoEncontrada = "BUY";
                    estrategia = "Fluxo Limpo M1";
                    score = 84;
                } else if (trendStr.equals("Baixa Forte") && dir1 == -1 && dir2 == -1 && dir3 == -1) {
                    direcaoEncontrada = "SELL";
                    estrategia = "Fluxo Limpo M1";
                    score = 84;
                }
            }

            if (!direcaoEncontrada.isEmpty() && !leituraManual) {
                // Antecedencia de ate 7 segundos antes da virada (:52 a :57)
                if (seg >= 52 && seg <= 57) {
                    preAlerta = true;
                    segAntecedencia = 60 - seg;
                } else if (!(seg >= 58 || seg <= 3)) {
                    exibirEstadoScanning("M1 alinhado (" + estrategia + ")  Aguardando :55 (" + seg + "s)");
                    return;
                }
            }
            atualizarRegraExpiracao();
            expiracaoOperacao = tempoExpiracaoAtual;

        } else {
            // M5: Estrategias distintas para Retracao S/R (ate 2m30s restantes) vs Fluxo Limpo (sem confundir)
            int restoMin = min % 5;
            int segsParaFimVelaM5 = ((4 - restoMin) * 60) + (60 - seg);

            boolean toqueSupForte = (toquesSuporteForte >= 2 && fundoAtual > 0 && Math.abs(fundoAtual - suporteMacroY) <= margemSR);
            boolean toqueResForte = (toquesResistenciaForte >= 2 && topoAtual > 0 && Math.abs(topoAtual - resistenciaMacroY) <= margemSR);

            // Estrategia A (M5): Retracao em S/R Forte apenas quando falta ate 2m30s (150s) e minimo 40s para terminar a vela
            if (segsParaFimVelaM5 <= 155 && segsParaFimVelaM5 >= 40) {
                if (toqueSupForte && (fundoAtual - yAtual) > (alturaVelaAtual * 0.38)) {
                    direcaoEncontrada = "BUY";
                    estrategia = "Retracao S/R M5";
                    score = 89;
                } else if (toqueResForte && (yAtual - topoAtual) > (alturaVelaAtual * 0.38)) {
                    direcaoEncontrada = "SELL";
                    estrategia = "Retracao S/R M5";
                    score = 89;
                }

                // Pre-alerta com 4 segundos de antecedencia quando falta entre 154s e 151s para o fim da vela
                if (!direcaoEncontrada.isEmpty() && !leituraManual && segsParaFimVelaM5 > 150) {
                    preAlerta = true;
                    segAntecedencia = segsParaFimVelaM5 - 150;
                }
            }

            // Estrategia B (M5): Fluxo de Vela Limpo (independente de S/R, exige 3 velas de impulso direcional + baixo ruido)
            if (direcaoEncontrada.isEmpty() && alternancias <= 1 && !toqueSupForte && !toqueResForte) {
                if (trendStr.equals("Alta Forte") && dir1 == 1 && dir2 == 1 && dir3 == 1 && segsParaFimVelaM5 >= 90) {
                    direcaoEncontrada = "BUY";
                    estrategia = "Fluxo Vela M5";
                    score = 85;
                } else if (trendStr.equals("Baixa Forte") && dir1 == -1 && dir2 == -1 && dir3 == -1 && segsParaFimVelaM5 >= 90) {
                    direcaoEncontrada = "SELL";
                    estrategia = "Fluxo Vela M5";
                    score = 85;
                }
            }

            expiracaoOperacao = Math.max(30, segsParaFimVelaM5);
        }

        // Filtro da IA Cloud (Gemini)
        if (!direcaoEncontrada.isEmpty() && GEMINI_API_KEY != null && !GEMINI_API_KEY.trim().isEmpty()) {
            long agora = System.currentTimeMillis();
            if (agora - ultimaChamadaIAMs > 10000) {
                ultimaChamadaIAMs = agora;
                consultarGeminiCloud(area, direcaoEncontrada, modoTempo, estrategia);
            }
            if (parecerIACloud.equals("NO")) {
                framesConfirmados = 0;
                direcaoCandidata = "";
                exibirEstadoWait("IA bloqueou sinal com ruido...");
                return;
            } else if (parecerIACloud.equals("YES")) {
                score = Math.min(98, score + 5);
            }
        }

        if (direcaoEncontrada.isEmpty() || score < 78) {
            framesConfirmados = 0;
            direcaoCandidata = "";
            exibirEstadoWait("Sem sinal claro - aguardando...");
            return;
        }

        txtPattern.setText(estrategia);
        txtQuality.setText(score >= 86 ? "Alta" : "Media");
        txtQuality.setTextColor(score >= 86 ? Color.parseColor("#00E676") : Color.parseColor("#FFD600"));
        barraForca.setProgress(score);
        txtForcaValor.setText(score + "%");

        // Exibe Pre-Alerta Antecipado antes do disparo
        if (preAlerta && !leituraManual) {
            exibirEstadoPreAlerta(direcaoEncontrada, segAntecedencia, estrategia);
            return;
        }

        if (!leituraManual) {
            if (direcaoEncontrada.equals(direcaoCandidata)) {
                framesConfirmados++;
            } else {
                direcaoCandidata = direcaoEncontrada;
                framesConfirmados = 1;
            }
            if (framesConfirmados < 2) {
                exibirEstadoScanning("Confirmando " + estrategia + "...");
                return;
            }
        }

        // DISPARA SINAL DEFINITIVO E TRAVA OPERACAO
        sinalTravado = true;
        direcaoOperacaoAtual = direcaoEncontrada;
        jaContabilizouOperacao = false;
        precoEntradaY = offsetY + yAtual;

        int avisoEntrada = modoTempo.equals("M5") ? 0 : 2;
        segundosRestantes = expiracaoOperacao + avisoEntrada;

        if (direcaoEncontrada.equals("BUY")) {
            visorBox.setBackground(criarGradiente("#083B24", "#0F6B3E", "#00E676", 14));
            txtPrincipal.setText("COMPRA (" + estrategia + ")");
            txtPrincipal.setTextColor(Color.parseColor("#00E676"));
        } else {
            visorBox.setBackground(criarGradiente("#3B0D14", "#6E1824", "#FF5252", 14));
            txtPrincipal.setText("VENDA (" + estrategia + ")");
            txtPrincipal.setTextColor(Color.parseColor("#FF5252"));
        }
        txtSub.setText(avisoEntrada > 0 ? "ENTRE AGORA EM 00:02" : "ENTRE AGORA  Mesma vela (" + expiracaoOperacao + "s)");
    }

    private void detectarCorretoraEParCompleto(Bitmap full) {
        Bitmap copy = full.copy(Bitmap.Config.ARGB_8888, false);
        iaExecutor.execute(() -> {
            try {
                // Captura o topo completo (onde Pocket Option, Quotex, IQ Option exibem o nome completo do par)
                int w = copy.getWidth();
                int h = (int) (copy.getHeight() * 0.24);
                Bitmap topoCrop = Bitmap.createBitmap(copy, 0, 0, w, Math.max(60, h));
                Bitmap reduzida = Bitmap.createScaledBitmap(topoCrop, 560, 150, true);
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                reduzida.compress(Bitmap.CompressFormat.JPEG, 80, baos);
                String base64Img = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);
                reduzida.recycle();
                topoCrop.recycle();
                copy.recycle();

                String prompt = "Look at this binary options app header. Identify the broker (Pocket Option, Quotex, IQ Option, Exnova, Binomo) and the COMPLETE currency pair/asset name including OTC or percentage if shown (example: EUR/USD OTC). Reply ONLY as: BROKER | FULL_PAIR";

                String resposta = chamarApiGemini(prompt, base64Img);
                if (resposta != null && resposta.contains("|")) {
                    String[] partes = resposta.split(java.util.regex.Pattern.quote("|"));
                    final String br = partes[0].trim().toUpperCase(Locale.ROOT);
                    final String pr = partes[1].trim().toUpperCase(Locale.ROOT);
                    handler.post(() -> {
                        corretoraDetectada = br;
                        parDetectado = pr;
                        txtAtivoPar.setText(corretoraDetectada + "  |  " + parDetectado);
                        atualizarRegraExpiracao();
                    });
                }
            } catch (Exception ignored) {
            }
        });
    }

    private void consultarGeminiCloud(Bitmap area, String direcaoSugerida, String timeframe, String estrategia) {
        Bitmap copy = area.copy(Bitmap.Config.ARGB_8888, false);
        iaExecutor.execute(() -> {
            try {
                Bitmap reduzida = Bitmap.createScaledBitmap(copy, 380, 240, true);
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                reduzida.compress(Bitmap.CompressFormat.JPEG, 70, baos);
                String base64Img = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);
                reduzida.recycle();
                copy.recycle();

                String prompt = "Analyze this candlestick chart on " + timeframe + " (" + (mercadoAberto ? "Open Market" : "OTC")
                        + ") for strategy " + estrategia + ". Is a " + direcaoSugerida
                        + " entry clean with strong confirmation and low noise? Reply ONLY with YES or NO.";

                String resp = chamarApiGemini(prompt, base64Img);
                if (resp != null) {
                    String upper = resp.toUpperCase(Locale.ROOT);
                    if (upper.contains("NO")) parecerIACloud = "NO";
                    else if (upper.contains("YES")) parecerIACloud = "YES";
                }
            } catch (Exception ignored) {
            }
        });
    }

    private String chamarApiGemini(String prompt, String base64Img) throws Exception {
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
