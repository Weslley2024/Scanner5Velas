package com.scanner.velas;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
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
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

public class ScannerService extends Service {

    private static final String GEMINI_API_KEY = "AQ.Ab8RN6K5ITwk_JZPgN4HdzU9qyALGMRKH-6eBMONKM_irkdP0g";
    private static final String CHANNEL_ID = "KestrelScannerV17Channel";

    private WindowManager windowManager;
    private LinearLayout rootView;
    private LinearLayout visorBox;

    private TextView txtWins, txtLosses;
    private TextView txtRelogio, txtLiveBadge, txtBarraStatus;
    private TextView txtPrincipal, txtSub, txtForcaPct, txtInfoRegras;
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

    private boolean escaneandoAuto = true;
    private boolean sinalTravado = false;
    private boolean emPreAlerta = false;
    private boolean emCooldown = false;
    private boolean placarAuto = true;
    private boolean placarAutomatico = true;
    private boolean mercadoAberto = false;
    private boolean iaEmAndamento = false;

    private String timeframeAtual = "M1";
    private int expiracaoSegundos = 60;

    private int wins = 0;
    private int losses = 0;
    private String sinalAtual = "";
    private int segundosRestantesSinal = 0;
    private int segundosCooldown = 0;
    private float precoEntradaY = -1f;
    private int painelPosX = 16;
    private int painelPosY = 180;

    private String ultimoParecerIA = "";
    private long ultimoTempoIA = 0;

    private final Runnable tarefaRelogio = new Runnable() {
        @Override
        public void run() {
            atualizarRelogioETimers();
            handler.postDelayed(this, 1000);
        }
    };

    private final Runnable tarefaAutoScan = new Runnable() {
        @Override
        public void run() {
            if (escaneandoAuto) {
                executarAnalise(false);
            }
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        screenWidth = metrics.widthPixels;
        screenHeight = metrics.heightPixels;
        screenDensity = metrics.densityDpi;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        iniciarNotificacao();
        if (rootView == null) {
            iniciarJanelaFlutuante();
            handler.post(tarefaRelogio);
            handler.post(tarefaAutoScan);
        }
        if (intent != null && mediaProjection == null) {
            int resultCode = intent.getIntExtra("RESULT_CODE", intent.getIntExtra("resultCode", -1));
            Intent data = intent.getParcelableExtra("DATA_INTENT");
            if (data == null) {
                data = intent.getParcelableExtra("data");
            }
            if (resultCode == Activity.RESULT_OK && data != null) {
                MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
                if (mpm != null) {
                    mediaProjection = mpm.getMediaProjection(resultCode, data);
                    configurarCaptura();
                }
            }
        }
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void iniciarNotificacao() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    "Kestrel Scanner IA",
                    NotificationManager.IMPORTANCE_LOW
            );
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) {
                nm.createNotificationChannel(channel);
            }
        }
        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        Notification notification = builder
                .setContentTitle("Kestrel Scanner IA Ativo")
                .setContentText("Analisando graficos em tempo real")
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .build();
        startForeground(101, notification);
    }

    private void configurarCaptura() {
        if (mediaProjection == null) return;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                mediaProjection.registerCallback(new MediaProjection.Callback() {
                    @Override
                    public void onStop() {
                        super.onStop();
                        mediaProjection = null;
                    }
                }, handler);
            }
            if (imageReader != null) {
                imageReader.close();
            }
            if (virtualDisplay != null) {
                virtualDisplay.release();
            }
            imageReader = ImageReader.newInstance(screenWidth, screenHeight, PixelFormat.RGBA_8888, 2);
            virtualDisplay = mediaProjection.createVirtualDisplay(
                    "KestrelCaptureV17",
                    screenWidth,
                    screenHeight,
                    screenDensity,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    imageReader.getSurface(),
                    null,
                    handler
            );
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private Bitmap capturarTela() {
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

            Bitmap temp = Bitmap.createBitmap(
                    screenWidth + rowPadding / pixelStride,
                    screenHeight,
                    Bitmap.Config.ARGB_8888
            );
            temp.copyPixelsFromBuffer(buffer);
            Bitmap cropped = Bitmap.createBitmap(temp, 0, 0, screenWidth, screenHeight);
            temp.recycle();
            return cropped;
        } catch (Exception e) {
            return null;
        } finally {
            if (image != null) {
                image.close();
            }
        }
    }

    private GradientDrawable criarCard(String corFundo, String corBorda, int raio) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(corFundo));
        gd.setCornerRadius(raio);
        gd.setStroke(2, Color.parseColor(corBorda));
        return gd;
    }

    private void iniciarJanelaFlutuante() {
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        int larguraPainel = Math.min(740, (int) (screenWidth * 0.92f));

        rootView = new LinearLayout(this);
        rootView.setOrientation(LinearLayout.VERTICAL);

        // 1. CARD PLACAR SUPERIOR LARGO
        LinearLayout cardPlacar = new LinearLayout(this);
        cardPlacar.setOrientation(LinearLayout.HORIZONTAL);
        cardPlacar.setGravity(Gravity.CENTER_VERTICAL);
        cardPlacar.setBackground(criarCard("#0D171E", "#1E3542", 18));
        cardPlacar.setPadding(14, 10, 14, 10);
        LinearLayout.LayoutParams lpCard = new LinearLayout.LayoutParams(larguraPainel, LinearLayout.LayoutParams.WRAP_CONTENT);
        lpCard.setMargins(0, 0, 0, 8);
        cardPlacar.setLayoutParams(lpCard);

        txtWins = new TextView(this);
        txtWins.setText("WIN: 0");
        txtWins.setTextColor(Color.parseColor("#00E676"));
        txtWins.setTextSize(12);
        txtWins.setTypeface(null, Typeface.BOLD);

        txtLosses = new TextView(this);
        txtLosses.setText("LOSS: 0");
        txtLosses.setTextColor(Color.parseColor("#FF5252"));
        txtLosses.setTextSize(12);
        txtLosses.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams lpLoss = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lpLoss.setMargins(12, 0, 6, 0);
        txtLosses.setLayoutParams(lpLoss);

        btnPlacarModo = criarBotaoCompacto("AUTO", "#0E2D38", "#00E5FF", 82);
        btnPlacarModo.setOnClickListener(v -> {
            placarAuto = !placarAuto;
            placarAutomatico = placarAuto;
            btnPlacarModo.setText(placarAuto ? "AUTO" : "MANU");
            btnPlacarModo.setTextColor(Color.parseColor(placarAuto ? "#00E5FF" : "#FFD54F"));
        });

        Button btnAddW = criarBotaoCompacto("+W", "#113324", "#00E676", 62);
        btnAddW.setOnClickListener(v -> {
            wins++;
            atualizarPlacarUI();
        });

        Button btnAddL = criarBotaoCompacto("+L", "#38161C", "#FF5252", 62);
        btnAddL.setOnClickListener(v -> {
            losses++;
            atualizarPlacarUI();
        });

        Button btnZerar = criarBotaoCompacto("ZERA", "#1B2832", "#B0BEC5", 76);
        btnZerar.setOnClickListener(v -> {
            wins = 0;
            losses = 0;
            atualizarPlacarUI();
        });

        cardPlacar.addView(txtWins);
        cardPlacar.addView(txtLosses);
        cardPlacar.addView(btnPlacarModo);
        cardPlacar.addView(btnAddW);
        cardPlacar.addView(btnAddL);
        cardPlacar.addView(btnZerar);
        rootView.addView(cardPlacar);

        // 2. PAINEL PRINCIPAL LARGO E ESPACADO
        LinearLayout painel = new LinearLayout(this);
        painel.setOrientation(LinearLayout.VERTICAL);
        painel.setBackground(criarCard("#0B1319", "#1B313E", 20));
        painel.setPadding(16, 14, 16, 14);
        painel.setLayoutParams(new LinearLayout.LayoutParams(larguraPainel, LinearLayout.LayoutParams.WRAP_CONTENT));

        // TOPO: MARCA + MERCADO + LIVE + FECHAR X
        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView marca = new TextView(this);
        marca.setText("KESTREL SCANNER IA");
        marca.setTextColor(Color.WHITE);
        marca.setTextSize(11);
        marca.setTypeface(null, Typeface.BOLD);
        marca.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        btnMercado = criarBotaoCompacto("OTC", "#132936", "#40C4FF", 94);
        btnMercado.setOnClickListener(v -> {
            mercadoAberto = !mercadoAberto;
            btnMercado.setText(mercadoAberto ? "ABERTO" : "OTC");
            btnMercado.setTextColor(Color.parseColor(mercadoAberto ? "#FFD54F" : "#40C4FF"));
            atualizarExpiracao();
        });

        txtLiveBadge = new TextView(this);
        txtLiveBadge.setText("AO VIVO");
        txtLiveBadge.setTextColor(Color.parseColor("#00E676"));
        txtLiveBadge.setTextSize(10);
        txtLiveBadge.setTypeface(null, Typeface.BOLD);
        txtLiveBadge.setGravity(Gravity.CENTER);
        txtLiveBadge.setBackground(criarCard("#102E22", "#00E676", 12));
        LinearLayout.LayoutParams lpBadge = new LinearLayout.LayoutParams(98, 42);
        lpBadge.setMargins(6, 0, 6, 0);
        txtLiveBadge.setLayoutParams(lpBadge);

        Button btnFechar = criarBotaoCompacto("X", "#3D151B", "#FF5252", 56);
        btnFechar.setOnClickListener(v -> stopSelf());

        topRow.addView(marca);
        topRow.addView(btnMercado);
        topRow.addView(txtLiveBadge);
        topRow.addView(btnFechar);
        painel.addView(topRow);

        // BARRA DE STATUS / MODO
        txtBarraStatus = new TextView(this);
        txtBarraStatus.setText("MODO: M1 OTC | EXPIRACAO: 60s | TEMPO REAL");
        txtBarraStatus.setTextColor(Color.parseColor("#40C4FF"));
        txtBarraStatus.setTextSize(10);
        txtBarraStatus.setTypeface(null, Typeface.BOLD);
        txtBarraStatus.setBackground(criarCard("#10202B", "#1E3A4C", 12));
        txtBarraStatus.setPadding(12, 8, 12, 8);
        LinearLayout.LayoutParams lpStatus = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        lpStatus.setMargins(0, 10, 0, 10);
        txtBarraStatus.setLayoutParams(lpStatus);
        painel.addView(txtBarraStatus);

        // VISOR CENTRAL DO SINAL
        visorBox = new LinearLayout(this);
        visorBox.setOrientation(LinearLayout.VERTICAL);
        visorBox.setGravity(Gravity.CENTER);
        visorBox.setBackground(criarCard("#101D26", "#1D3544", 16));
        visorBox.setPadding(14, 18, 14, 18);
        LinearLayout.LayoutParams lpVisor = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        lpVisor.setMargins(0, 0, 0, 10);
        visorBox.setLayoutParams(lpVisor);

        txtPrincipal = new TextView(this);
        txtPrincipal.setText("ESCANEANDO...");
        txtPrincipal.setTextColor(Color.parseColor("#00E5FF"));
        txtPrincipal.setTextSize(21);
        txtPrincipal.setTypeface(null, Typeface.BOLD);
        txtPrincipal.setGravity(Gravity.CENTER);

        txtSub = new TextView(this);
        txtSub.setText("Lendo velas e tendencia...");
        txtSub.setTextColor(Color.parseColor("#B0BEC5"));
        txtSub.setTextSize(11);
        txtSub.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lpSub = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        lpSub.setMargins(0, 6, 0, 0);
        txtSub.setLayoutParams(lpSub);

        visorBox.addView(txtPrincipal);
        visorBox.addView(txtSub);
        painel.addView(visorBox);

        // FORCA DA VELA / SINAL + BARRA
        LinearLayout rowForca = new LinearLayout(this);
        rowForca.setOrientation(LinearLayout.HORIZONTAL);
        rowForca.setGravity(Gravity.CENTER_VERTICAL);

        TextView lblForca = new TextView(this);
        lblForca.setText("Forca da vela / sinal");
        lblForca.setTextColor(Color.parseColor("#90A4AE"));
        lblForca.setTextSize(10);
        lblForca.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        txtForcaPct = new TextView(this);
        txtForcaPct.setText("0%");
        txtForcaPct.setTextColor(Color.parseColor("#00E5FF"));
        txtForcaPct.setTextSize(12);
        txtForcaPct.setTypeface(null, Typeface.BOLD);

        rowForca.addView(lblForca);
        rowForca.addView(txtForcaPct);
        painel.addView(rowForca);

        barraForca = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        barraForca.setMax(100);
        barraForca.setProgress(0);
        LinearLayout.LayoutParams lpBarra = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 14);
        lpBarra.setMargins(0, 6, 0, 10);
        barraForca.setLayoutParams(lpBarra);
        painel.addView(barraForca);

        // RELOGIO ILUMINADO ABAIXO DA FORCA
        LinearLayout rowRelogio = new LinearLayout(this);
        rowRelogio.setOrientation(LinearLayout.HORIZONTAL);
        rowRelogio.setGravity(Gravity.CENTER_VERTICAL);
        rowRelogio.setBackground(criarCard("#0E1D27", "#1C384A", 12));
        rowRelogio.setPadding(12, 8, 12, 8);
        LinearLayout.LayoutParams lpRel = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        lpRel.setMargins(0, 0, 0, 10);
        rowRelogio.setLayoutParams(lpRel);

        txtRelogio = new TextView(this);
        txtRelogio.setText("RELOGIO: 00:00:00");
        txtRelogio.setTextColor(Color.parseColor("#00E5FF"));
        txtRelogio.setTextSize(12);
        txtRelogio.setTypeface(null, Typeface.BOLD);
        txtRelogio.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        txtInfoRegras = new TextView(this);
        txtInfoRegras.setText("Min. 80% | Exp: 60s");
        txtInfoRegras.setTextColor(Color.parseColor("#90A4AE"));
        txtInfoRegras.setTextSize(10);

        rowRelogio.addView(txtRelogio);
        rowRelogio.addView(txtInfoRegras);
        painel.addView(rowRelogio);

        // 4 CARDS DE DIAGNOSTICO LADO A LADO SEM CORTAR
        LinearLayout gridDiag = new LinearLayout(this);
        gridDiag.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpGrid = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        lpGrid.setMargins(0, 0, 0, 12);
        gridDiag.setLayoutParams(lpGrid);

        txtTrend = criarCardDiagnostico(gridDiag, "Tendencia", "Analisando");
        txtLastCandle = criarCardDiagnostico(gridDiag, "Vela Atual", "--");
        txtPattern = criarCardDiagnostico(gridDiag, "Estrategia", "Aguardando");
        txtQuality = criarCardDiagnostico(gridDiag, "Qualidade", "--");
        painel.addView(gridDiag);

        // BOTOES INFERIORES: ESCANEAR | AUTO | 10s | M1 | M5
        LinearLayout botRow = new LinearLayout(this);
        botRow.setOrientation(LinearLayout.HORIZONTAL);
        botRow.setGravity(Gravity.CENTER_VERTICAL);

        btnScan = criarBotaoInferior("ESCANEAR", "#00B8D4", Color.BLACK, 1.45f);
        btnScan.setOnClickListener(v -> {
            sinalTravado = false;
            emPreAlerta = false;
            emCooldown = false;
            txtPrincipal.setText("ESCANEANDO...");
            txtPrincipal.setTextColor(Color.parseColor("#00E5FF"));
            txtSub.setText("Analise manual em andamento...");
            executarAnalise(true);
        });

        btnAuto = criarBotaoInferior("AUTO: ON", "#103325", Color.parseColor("#00E676"), 1.35f);
        btnAuto.setOnClickListener(v -> {
            escaneandoAuto = !escaneandoAuto;
            btnAuto.setText(escaneandoAuto ? "AUTO: ON" : "AUTO: OFF");
            btnAuto.setBackground(criarCard(escaneandoAuto ? "#103325" : "#1D2832", escaneandoAuto ? "#00E676" : "#37474F", 12));
            btnAuto.setTextColor(Color.parseColor(escaneandoAuto ? "#00E676" : "#B0BEC5"));
            txtLiveBadge.setText(escaneandoAuto ? "AO VIVO" : "PAUSADO");
            txtLiveBadge.setTextColor(Color.parseColor(escaneandoAuto ? "#00E676" : "#FFD54F"));
        });

        btn10s = criarBotaoInferior("10s", "#14222B", Color.WHITE, 0.8f);
        btnM1 = criarBotaoInferior("M1", "#00838F", Color.WHITE, 0.8f);
        btnM5 = criarBotaoInferior("M5", "#14222B", Color.WHITE, 0.8f);

        btn10s.setOnClickListener(v -> selecionarTimeframe("10s"));
        btnM1.setOnClickListener(v -> selecionarTimeframe("M1"));
        btnM5.setOnClickListener(v -> selecionarTimeframe("M5"));

        botRow.addView(btnScan);
        botRow.addView(btnAuto);
        botRow.addView(btn10s);
        botRow.addView(btnM1);
        botRow.addView(btnM5);
        painel.addView(botRow);

        rootView.addView(painel);

        int layoutFlag = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                layoutFlag,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
        );
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = painelPosX;
        params.y = painelPosY;

        View.OnTouchListener dragListener = new View.OnTouchListener() {
            private int initX, initY;
            private float touchX, touchY;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        initX = params.x;
                        initY = params.y;
                        touchX = event.getRawX();
                        touchY = event.getRawY();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        params.x = initX + (int) (event.getRawX() - touchX);
                        params.y = initY + (int) (event.getRawY() - touchY);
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
        atualizarExpiracao();
    }

    private Button criarBotaoCompacto(String texto, String corFundo, String corTexto, int largura) {
        Button b = new Button(this);
        b.setText(texto);
        b.setTextColor(Color.parseColor(corTexto));
        b.setTextSize(10);
        b.setTypeface(null, Typeface.BOLD);
        b.setPadding(4, 2, 4, 2);
        b.setBackground(criarCard(corFundo, corTexto, 12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(largura, 44);
        lp.setMargins(4, 0, 0, 0);
        b.setLayoutParams(lp);
        return b;
    }

    private Button criarBotaoInferior(String texto, String corFundo, int corTexto, float peso) {
        Button b = new Button(this);
        b.setText(texto);
        b.setTextColor(corTexto);
        b.setTextSize(10);
        b.setTypeface(null, Typeface.BOLD);
        b.setPadding(4, 4, 4, 4);
        b.setBackground(criarCard(corFundo, "#2A4759", 12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, 52, peso);
        lp.setMargins(3, 0, 3, 0);
        b.setLayoutParams(lp);
        return b;
    }

    private TextView criarCardDiagnostico(LinearLayout parent, String titulo, String valorInicial) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(criarCard("#101D26", "#1D3442", 12));
        box.setPadding(8, 8, 8, 8);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(3, 0, 3, 0);
        box.setLayoutParams(lp);

        TextView tvTit = new TextView(this);
        tvTit.setText(titulo);
        tvTit.setTextColor(Color.parseColor("#78909C"));
        tvTit.setTextSize(9);
        tvTit.setSingleLine(true);

        TextView tvVal = new TextView(this);
        tvVal.setText(valorInicial);
        tvVal.setTextColor(Color.WHITE);
        tvVal.setTextSize(10);
        tvVal.setTypeface(null, Typeface.BOLD);
        tvVal.setSingleLine(true);

        box.addView(tvTit);
        box.addView(tvVal);
        parent.addView(box);
        return tvVal;
    }

    private void selecionarTimeframe(String tf) {
        timeframeAtual = tf;
        sinalTravado = false;
        emPreAlerta = false;
        emCooldown = false;

        btn10s.setBackground(criarCard(tf.equals("10s") ? "#00838F" : "#14222B", "#2A4759", 12));
        btnM1.setBackground(criarCard(tf.equals("M1") ? "#00838F" : "#14222B", "#2A4759", 12));
        btnM5.setBackground(criarCard(tf.equals("M5") ? "#00838F" : "#14222B", "#2A4759", 12));
        atualizarExpiracao();
        executarAnalise(true);
    }

    private void atualizarExpiracao() {
        if (timeframeAtual.equals("10s")) {
            expiracaoSegundos = 10;
        } else if (timeframeAtual.equals("M1")) {
            expiracaoSegundos = mercadoAberto ? 120 : 60;
        } else {
            expiracaoSegundos = 300;
        }
        String tipoMerc = mercadoAberto ? "ABERTO" : "OTC";
        txtBarraStatus.setText("MODO: " + timeframeAtual + " " + tipoMerc + " | EXPIRACAO: " + expiracaoSegundos + "s | TEMPO REAL");
        txtInfoRegras.setText("Min. 80% | Exp: " + expiracaoSegundos + "s");
    }

    private void atualizarPlacarUI() {
        txtWins.setText("WIN: " + wins);
        txtLosses.setText("LOSS: " + losses);
    }

    private void atualizarRelogioETimers() {
        String hora = new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date());
        txtRelogio.setText("RELOGIO: " + hora);

        if (emCooldown) {
            segundosCooldown--;
            if (segundosCooldown <= 0) {
                emCooldown = false;
            }
        }

        if (sinalTravado) {
            segundosRestantesSinal--;
            if (segundosRestantesSinal > 0) {
                txtSub.setText("Operacao ativa | Fecha em " + segundosRestantesSinal + "s");
            } else {
                sinalTravado = false;
                verificarResultadoOperacao();
                emCooldown = true;
                segundosCooldown = 5;
                txtPrincipal.setText("AGUARDANDO");
                txtPrincipal.setTextColor(Color.parseColor("#B0BEC5"));
                visorBox.setBackground(criarCard("#101D26", "#1D3544", 16));
                txtSub.setText("Buscando proxima oportunidade...");
            }
        }
    }

    private boolean estaDentroDoPainel(int x, int y) {
        int larg = rootView != null ? rootView.getWidth() : 740;
        int alt = rootView != null ? rootView.getHeight() : 420;
        return x >= (painelPosX - 10) && x <= (painelPosX + larg + 10)
                && y >= (painelPosY - 10) && y <= (painelPosY + alt + 10);
    }

    private float medirPrecoAtualY(Bitmap bmp) {
        if (bmp == null) return -1f;
        int w = bmp.getWidth();
        int h = bmp.getHeight();
        boolean retrato = h > w;

        int yTop = retrato ? (int) (h * 0.22f) : (int) (h * 0.16f);
        int yBot = retrato ? (int) (h * 0.72f) : (int) (h * 0.82f);
        int xStart = (int) (w * 0.55f);
        int xEnd = (int) (w * 0.86f);

        for (int x = xEnd; x >= xStart; x -= 4) {
            int somaY = 0;
            int cont = 0;
            for (int y = yTop; y < yBot; y += 3) {
                if (estaDentroDoPainel(x, y)) continue;
                int p = bmp.getPixel(x, y);
                int r = Color.red(p);
                int g = Color.green(p);
                int b = Color.blue(p);
                boolean verde = (g > r + 22 && g > 95) || (g > 120 && b > 110 && r < 95);
                boolean vermelho = (r > g + 22 && r > 105) || (r > 130 && b > 80 && g < 95);
                if (verde || vermelho) {
                    somaY += y;
                    cont++;
                }
            }
            if (cont >= 3) {
                return (float) somaY / cont;
            }
        }
        return -1f;
    }

    private void verificarResultadoOperacao() {
        if (!placarAuto || precoEntradaY < 0 || sinalAtual.isEmpty()) return;
        Bitmap bmp = capturarTela();
        if (bmp == null) return;
        float precoSaidaY = medirPrecoAtualY(bmp);
        bmp.recycle();

        if (precoSaidaY < 0) return;
        if (sinalAtual.equals("COMPRA")) {
            if (precoSaidaY < precoEntradaY - 2f) {
                wins++;
            } else {
                losses++;
            }
        } else if (sinalAtual.equals("VENDA")) {
            if (precoSaidaY > precoEntradaY + 2f) {
                wins++;
            } else {
                losses++;
            }
        }
        atualizarPlacarUI();
    }

    private void executarAnalise(boolean forcado) {
        if (sinalTravado && !forcado) return;
        if (emCooldown && !forcado) return;

        Bitmap bmp = capturarTela();
        if (bmp == null) {
            if (mediaProjection == null) {
                txtPrincipal.setText("SEM CAPTURA");
                txtPrincipal.setTextColor(Color.parseColor("#FFD54F"));
                txtSub.setText("Reabra o app e permita gravar tela");
            }
            return;
        }

        int w = bmp.getWidth();
        int h = bmp.getHeight();
        boolean retrato = h > w;

        int yTop = retrato ? (int) (h * 0.22f) : (int) (h * 0.16f);
        int yBot = retrato ? (int) (h * 0.72f) : (int) (h * 0.82f);
        int xStart = (int) (w * 0.14f);
        int xEnd = (int) (w * 0.86f);

        int numVelas = 18;
        int passoX = Math.max(6, (xEnd - xStart) / numVelas);

        float[] centrosY = new float[numVelas];
        int[] tiposVela = new int[numVelas]; // 1 = alta, -1 = baixa, 0 = indefinida
        int[] alturasVela = new int[numVelas];
        int velasValidas = 0;

        float topoGlobal = Float.MAX_VALUE;
        float fundoGlobal = Float.MIN_VALUE;

        for (int i = 0; i < numVelas; i++) {
            int cx = xStart + i * passoX;
            int minY = Integer.MAX_VALUE;
            int maxY = Integer.MIN_VALUE;
            int qtdVerde = 0;
            int qtdVermelho = 0;
            long somaY = 0;
            int totalPx = 0;

            for (int dx = -2; dx <= 2; dx += 2) {
                int px = cx + dx;
                if (px < 0 || px >= w) continue;
                for (int y = yTop; y < yBot; y += 3) {
                    if (estaDentroDoPainel(px, y)) continue;
                    int cor = bmp.getPixel(px, y);
                    int r = Color.red(cor);
                    int g = Color.green(cor);
                    int b = Color.blue(cor);

                    boolean isAlta = (g > r + 20 && g > 90) || (g > 120 && b > 110 && r < 95);
                    boolean isBaixa = (r > g + 20 && r > 100) || (r > 130 && b > 80 && g < 95);

                    if (isAlta || isBaixa) {
                        if (y < minY) minY = y;
                        if (y > maxY) maxY = y;
                        somaY += y;
                        totalPx++;
                        if (isAlta) qtdVerde++;
                        if (isBaixa) qtdVermelho++;
                    }
                }
            }

            if (totalPx >= 2) {
                centrosY[velasValidas] = (float) somaY / totalPx;
                alturasVela[velasValidas] = Math.max(4, maxY - minY);
                tiposVela[velasValidas] = qtdVerde >= qtdVermelho ? 1 : -1;
                if (minY < topoGlobal) topoGlobal = minY;
                if (maxY > fundoGlobal) fundoGlobal = maxY;
                velasValidas++;
            }
        }

        if (velasValidas < 5) {
            bmp.recycle();
            txtPrincipal.setText("LENDO GRAFICO...");
            txtSub.setText("Posicione o painel fora das velas");
            return;
        }

        float precoAtual = centrosY[velasValidas - 1];
        float precoAntigo = centrosY[0];
        float amplitudeTotal = Math.max(20f, fundoGlobal - topoGlobal);
        float inclinacaoPct = ((precoAntigo - precoAtual) / amplitudeTotal) * 100f;

        int ultimaDir = tiposVela[velasValidas - 1];
        int penultimaDir = tiposVela[velasValidas - 2];
        int antepenultimaDir = tiposVela[velasValidas - 3];

        // Contagem de toques em Suporte e Resistencia
        float margemSR = amplitudeTotal * 0.08f;
        int toquesResistencia = 0;
        int toquesSuporte = 0;
        for (int i = 0; i < velasValidas - 1; i++) {
            if (Math.abs(centrosY[i] - topoGlobal) <= margemSR) toquesResistencia++;
            if (Math.abs(centrosY[i] - fundoGlobal) <= margemSR) toquesSuporte++;
        }

        boolean pertoResistencia = Math.abs(precoAtual - topoGlobal) <= margemSR && toquesResistencia >= 2;
        boolean pertoSuporte = Math.abs(precoAtual - fundoGlobal) <= margemSR && toquesSuporte >= 2;

        // Volatilidade media
        int somaAlturas = 0;
        for (int i = 0; i < velasValidas - 1; i++) somaAlturas += alturasVela[i];
        float mediaAltura = (float) somaAlturas / (velasValidas - 1);
        int alturaAtual = alturasVela[velasValidas - 1];
        boolean altaVolatilidade = alturaAtual > mediaAltura * 2.1f;

        // Atualiza cards de Tendencia e Vela Atual
        String textoTrend;
        int corTrend;
        if (inclinacaoPct > 12f) {
            textoTrend = "Alta Forte";
            corTrend = Color.parseColor("#00E676");
        } else if (inclinacaoPct > 4f) {
            textoTrend = "Alta";
            corTrend = Color.parseColor("#69F0AE");
        } else if (inclinacaoPct < -12f) {
            textoTrend = "Baixa Forte";
            corTrend = Color.parseColor("#FF5252");
        } else if (inclinacaoPct < -4f) {
            textoTrend = "Baixa";
            corTrend = Color.parseColor("#FF8A80");
        } else {
            textoTrend = "Lateral";
            corTrend = Color.parseColor("#FFD54F");
        }
        txtTrend.setText(textoTrend);
        txtTrend.setTextColor(corTrend);

        txtLastCandle.setText(ultimaDir == 1 ? "Alta" : "Baixa");
        txtLastCandle.setTextColor(Color.parseColor(ultimaDir == 1 ? "#00E676" : "#FF5252"));

        // Calculo da Forca da Vela / Sinal (%)
        int forca = 55;
        if (ultimaDir == penultimaDir) forca += 14;
        if (penultimaDir == antepenultimaDir) forca += 10;
        if (Math.abs(inclinacaoPct) > 8f) forca += 12;
        if (pertoSuporte || pertoResistencia) forca += 10;
        if (altaVolatilidade) forca -= 15;
        forca = Math.max(25, Math.min(97, forca));

        barraForca.setProgress(forca);
        txtForcaPct.setText(forca + "%");
        txtForcaPct.setTextColor(Color.parseColor(forca >= 80 ? "#00E676" : (forca >= 65 ? "#00E5FF" : "#FFD54F")));

        int segAtual = Integer.parseInt(new SimpleDateFormat("ss", Locale.getDefault()).format(new Date()));
        int minAtual = Integer.parseInt(new SimpleDateFormat("mm", Locale.getDefault()).format(new Date()));

        String acaoDetectada = "";
        String estrategiaNome = "Nenhuma";
        String motivoDetalhe = "Sem confirmacao clara - aguardando...";
        boolean isPreAlerta = false;

        if (timeframeAtual.equals("10s")) {
            // 10s: Fluxo continuo de 3 velas alinhadas com tendencia
            if (ultimaDir == 1 && penultimaDir == 1 && antepenultimaDir == 1 && inclinacaoPct > 6f && !altaVolatilidade) {
                acaoDetectada = "COMPRA";
                estrategiaNome = "Fluxo 10s";
                motivoDetalhe = "Fluxo continuo de alta confirmado";
            } else if (ultimaDir == -1 && penultimaDir == -1 && antepenultimaDir == -1 && inclinacaoPct < -6f && !altaVolatilidade) {
                acaoDetectada = "VENDA";
                estrategiaNome = "Fluxo 10s";
                motivoDetalhe = "Fluxo continuo de baixa confirmado";
            }
        } else if (timeframeAtual.equals("M1")) {
            // M1: Retracao apenas em S/R forte nos primeiros 30s OU fluxo limpo na virada
            if (segAtual >= 4 && segAtual <= 30) {
                if (pertoSuporte && ultimaDir == -1) {
                    acaoDetectada = "COMPRA";
                    estrategiaNome = "Retracao S/R";
                    motivoDetalhe = "Toque em Suporte forte (" + toquesSuporte + "x)";
                } else if (pertoResistencia && ultimaDir == 1) {
                    acaoDetectada = "VENDA";
                    estrategiaNome = "Retracao S/R";
                    motivoDetalhe = "Toque em Resistencia forte (" + toquesResistencia + "x)";
                }
            }
            if (acaoDetectada.isEmpty() && !altaVolatilidade) {
                boolean fluxoAlta = ultimaDir == 1 && penultimaDir == 1 && inclinacaoPct > 5f && !pertoResistencia;
                boolean fluxoBaixa = ultimaDir == -1 && penultimaDir == -1 && inclinacaoPct < -5f && !pertoSuporte;
                if (fluxoAlta || fluxoBaixa) {
                    String dir = fluxoAlta ? "COMPRA" : "VENDA";
                    if (segAtual >= 52 && segAtual <= 57) {
                        acaoDetectada = dir;
                        isPreAlerta = true;
                        estrategiaNome = "Fluxo M1";
                        motivoDetalhe = "Prepare entrada na virada (" + (60 - segAtual) + "s)";
                    } else if (segAtual >= 58 || segAtual <= 3 || forcado) {
                        acaoDetectada = dir;
                        estrategiaNome = "Fluxo M1";
                        motivoDetalhe = "Continuidade limpa de tendencia";
                    }
                }
            }
        } else if (timeframeAtual.equals("M5")) {
            // M5: Retracao ate 2m30s (150s) do termino OU Fluxo Vela M5 separado
            int segRestantesVelaM5 = (4 - (minAtual % 5)) * 60 + (60 - segAtual);
            if (segRestantesVelaM5 <= 150 && segRestantesVelaM5 >= 20) {
                if (pertoSuporte && ultimaDir == -1) {
                    acaoDetectada = "COMPRA";
                    estrategiaNome = "Retracao M5";
                    motivoDetalhe = "Suporte forte M5 (" + segRestantesVelaM5 + "s p/ fim)";
                } else if (pertoResistencia && ultimaDir == 1) {
                    acaoDetectada = "VENDA";
                    estrategiaNome = "Retracao M5";
                    motivoDetalhe = "Resistencia forte M5 (" + segRestantesVelaM5 + "s p/ fim)";
                }
            }
            if (acaoDetectada.isEmpty() && !altaVolatilidade && !pertoSuporte && !pertoResistencia) {
                boolean fluxoAlta5 = ultimaDir == 1 && penultimaDir == 1 && antepenultimaDir == 1 && inclinacaoPct > 7f;
                boolean fluxoBaixa5 = ultimaDir == -1 && penultimaDir == -1 && antepenultimaDir == -1 && inclinacaoPct < -7f;
                if (fluxoAlta5 || fluxoBaixa5) {
                    String dir5 = fluxoAlta5 ? "COMPRA" : "VENDA";
                    if (segRestantesVelaM5 <= 12 && segRestantesVelaM5 >= 4) {
                        acaoDetectada = dir5;
                        isPreAlerta = true;
                        estrategiaNome = "Fluxo M5";
                        motivoDetalhe = "Prepare fluxo M5 em " + segRestantesVelaM5 + "s";
                    } else if (segRestantesVelaM5 <= 3 || segRestantesVelaM5 >= 292 || forcado) {
                        acaoDetectada = dir5;
                        estrategiaNome = "Fluxo M5";
                        motivoDetalhe = "Fluxo direcional limpo M5";
                    }
                }
            }
        }

        txtPattern.setText(estrategiaNome);
        txtQuality.setText(forca >= 80 ? "Alta" : (forca >= 65 ? "Media" : "Baixa"));
        txtQuality.setTextColor(Color.parseColor(forca >= 80 ? "#00E676" : (forca >= 65 ? "#40C4FF" : "#90A4AE")));

        // Consulta IA Cloud em segundo plano quando ha gatilho ou clique manual
        if (!acaoDetectada.isEmpty() || forcado) {
            consultarGeminiCloudAsync(bmp, acaoDetectada, estrategiaNome);
        } else {
            bmp.recycle();
        }

        if (!acaoDetectada.isEmpty() && (forca >= 75 || forcado)) {
            if (isPreAlerta && !forcado) {
                emPreAlerta = true;
                txtPrincipal.setText("PREPARE " + acaoDetectada);
                txtPrincipal.setTextColor(Color.parseColor("#FFD54F"));
                visorBox.setBackground(criarCard("#2B2410", "#FFD54F", 16));
                txtSub.setText(motivoDetalhe);
            } else {
                emPreAlerta = false;
                sinalTravado = true;
                sinalAtual = acaoDetectada;
                segundosRestantesSinal = expiracaoSegundos;
                precoEntradaY = precoAtual;

                if (acaoDetectada.equals("COMPRA")) {
                    txtPrincipal.setText("COMPRA ");
                    txtPrincipal.setTextColor(Color.parseColor("#00E676"));
                    visorBox.setBackground(criarCard("#0D2B1D", "#00E676", 16));
                } else {
                    txtPrincipal.setText("VENDA ");
                    txtPrincipal.setTextColor(Color.parseColor("#FF5252"));
                    visorBox.setBackground(criarCard("#2E1218", "#FF5252", 16));
                }
                txtSub.setText(motivoDetalhe + " | Exp: " + expiracaoSegundos + "s");
            }
        } else if (!sinalTravado) {
            txtPrincipal.setText("AGUARDANDO");
            txtPrincipal.setTextColor(Color.parseColor("#B0BEC5"));
            visorBox.setBackground(criarCard("#101D26", "#1D3544", 16));
            txtSub.setText(motivoDetalhe);
        }
    }

    private void consultarGeminiCloudAsync(Bitmap original, String sugestaoLocal, String estrategia) {
        long agora = System.currentTimeMillis();
        if (iaEmAndamento || (agora - ultimoTempoIA < 12000)) {
            original.recycle();
            return;
        }
        iaEmAndamento = true;
        ultimoTempoIA = agora;

        Bitmap reduzido = Bitmap.createScaledBitmap(original, 480, 270, true);
        original.recycle();

        iaExecutor.execute(() -> {
            try {
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                reduzido.compress(Bitmap.CompressFormat.JPEG, 70, baos);
                reduzido.recycle();
                String base64 = android.util.Base64.encodeToString(baos.toByteArray(), android.util.Base64.NO_WRAP);

                String prompt = "Analise este grafico de opcoes binarias em " + timeframeAtual
                        + " (" + (mercadoAberto ? "Mercado Aberto" : "OTC") + "). "
                        + "Sinal local: " + (sugestaoLocal.isEmpty() ? "NEUTRO" : sugestaoLocal)
                        + " (" + estrategia + "). Responda exatamente: COMPRA|motivo ou VENDA|motivo ou AGUARDAR|motivo.";

                JSONObject inlineData = new JSONObject();
                inlineData.put("mime_type", "image/jpeg");
                inlineData.put("data", base64);

                JSONObject partImg = new JSONObject();
                partImg.put("inline_data", inlineData);

                JSONObject partTxt = new JSONObject();
                partTxt.put("text", prompt);

                JSONArray parts = new JSONArray();
                parts.put(partTxt);
                parts.put(partImg);

                JSONObject content = new JSONObject();
                content.put("parts", parts);

                JSONArray contents = new JSONArray();
                contents.put(content);

                JSONObject body = new JSONObject();
                body.put("contents", contents);

                URL url = new URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent?key=" + GEMINI_API_KEY);
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(6000);
                conn.setDoOutput(true);

                try (OutputStream os = conn.getOutputStream()) {
                    os.write(body.toString().getBytes("UTF-8"));
                }

                if (conn.getResponseCode() == 200) {
                    BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                    br.close();

                    JSONObject jsonResp = new JSONObject(sb.toString());
                    String textoIA = jsonResp.getJSONArray("candidates")
                            .getJSONObject(0)
                            .getJSONObject("content")
                            .getJSONArray("parts")
                            .getJSONObject(0)
                            .getString("text")
                            .trim();

                    String[] partes = textoIA.split(Pattern.quote("|"));
                    if (partes.length >= 2) {
                        ultimoParecerIA = partes[0].trim() + ": " + partes[1].trim();
                        handler.post(() -> {
                            if (!sinalTravado) {
                                txtSub.setText("IA: " + partes[1].trim());
                            }
                        });
                    }
                }
            } catch (Exception ignored) {
            } finally {
                iaEmAndamento = false;
            }
        });
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        handler.removeCallbacks(tarefaRelogio);
        handler.removeCallbacks(tarefaAutoScan);
        iaExecutor.shutdownNow();
        if (virtualDisplay != null) virtualDisplay.release();
        if (imageReader != null) imageReader.close();
        if (mediaProjection != null) mediaProjection.stop();
        if (rootView != null && windowManager != null) {
            windowManager.removeView(rootView);
        }
    }
}
