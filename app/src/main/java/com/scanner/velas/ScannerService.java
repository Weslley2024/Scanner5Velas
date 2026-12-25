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
import android.widget.Toast;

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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

public class ScannerService extends Service {

    private static final String GEMINI_API_KEY = "AQ.Ab8RN6K5ITwk_JZPgN4HdzU9qyALGMRKH-6eBMONKM_irkdP0g";
    private static final String CHANNEL_ID = "ScannerKestrelChannel";

    private WindowManager windowManager;
    private LinearLayout rootView;
    private LinearLayout visorBox;

    private TextView txtWins, txtLosses;
    private TextView txtRelogio, txtLiveBadge, txtModoBarra;
    private TextView txtPrincipal, txtSub, txtForcaPct;
    private TextView txtTrend, txtLastCandle, txtPattern, txtQuality;
    private Button btnAuto, btnScan, btn10s, btnM1, btnM5;
    private Button btnMercado, btnPlacarMode, btnWinManual, btnLossManual, btnZerar, btnFechar;
    private ProgressBar barraForca;

    private MediaProjection mediaProjection;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private HandlerThread captureThread;
    private Handler captureHandler;

    private int screenWidth = 1080;
    private int screenHeight = 2400;
    private int screenDensity = 420;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService iaExecutor = Executors.newSingleThreadExecutor();

    private boolean escaneandoAuto = true;
    private boolean sinalTravado = false;
    private boolean emPreAlerta = false;
    private boolean emCooldown = false;
    private boolean placarAuto = true;
    private boolean placarAutomatico = true;
    private boolean mercadoAberto = false;
    private boolean iaConsultando = false;

    private String timeframeAtual = "10s";
    private int expiracaoSegundos = 10;

    private int wins = 0;
    private int losses = 0;

    private String direcaoOperacaoAtiva = "";
    private float precoEntradaY = -1f;
    private long timestampFimOperacao = 0L;
    private long timestampFimCooldown = 0L;

    private String ultimoResultadoIA = "";
    private long timestampUltimaIA = 0L;

    private static class VelaInfo {
        int colX;
        int topY;
        int bottomY;
        int corpoTopY;
        int corpoBottomY;
        boolean verde;
        boolean vermelha;
        float forcaCorpo;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        obterDimensoesReais();
        captureThread = new HandlerThread("KestrelCaptureThread");
        captureThread.start();
        captureHandler = new Handler(captureThread.getLooper());
    }

    private void obterDimensoesReais() {
        WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        if (wm != null) {
            DisplayMetrics metrics = new DisplayMetrics();
            wm.getDefaultDisplay().getRealMetrics(metrics);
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
            iniciarJanelaFlutuante();
            iniciarRelogioEControle();
        }
        if (intent != null && mediaProjection == null) {
            int resultCode = intent.getIntExtra("RESULT_CODE", intent.getIntExtra("resultCode", -1));
            Intent data = intent.getParcelableExtra("DATA_INTENT");
            if (data == null) {
                data = intent.getParcelableExtra("DATA");
            }
            if (data == null) {
                data = intent.getParcelableExtra("data");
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

    private void iniciarNotificacao() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    "Kestrel Pocket IA",
                    NotificationManager.IMPORTANCE_LOW
            );
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) {
                manager.createNotificationChannel(channel);
            }
        }
        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);

        Notification notif = builder
                .setContentTitle("Kestrel Pocket IA Ativo")
                .setContentText("Analisando velas em tempo real")
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .build();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(1, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(1, notif);
        }
    }

    private void configurarCaptura() {
        try {
            obterDimensoesReais();
            if (imageReader != null) {
                imageReader.close();
            }
            if (virtualDisplay != null) {
                virtualDisplay.release();
            }
            if (mediaProjection == null) return;

            mediaProjection.registerCallback(new MediaProjection.Callback() {
                @Override
                public void onStop() {
                    super.onStop();
                    handler.post(() -> {
                        if (txtSub != null) {
                            txtSub.setText("Captura encerrada pelo sistema");
                        }
                    });
                }
            }, captureHandler);

            imageReader = ImageReader.newInstance(screenWidth, screenHeight, PixelFormat.RGBA_8888, 2);
            virtualDisplay = mediaProjection.createVirtualDisplay(
                    "KestrelScreenCapture",
                    screenWidth,
                    screenHeight,
                    screenDensity,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    imageReader.getSurface(),
                    null,
                    captureHandler
            );
        } catch (Exception e) {
            final String msg = e.getMessage() != null ? e.getMessage() : "Erro captura";
            handler.post(() -> {
                if (txtPrincipal != null) txtPrincipal.setText("ERRO CAPTURA");
                if (txtSub != null) txtSub.setText(msg);
            });
        }
    }

    private void iniciarJanelaFlutuante() {
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);

        int larguraPainel = Math.min(780, (int) (screenWidth * 0.78f));
        if (larguraPainel < 620) larguraPainel = 620;

        rootView = new LinearLayout(this);
        rootView.setOrientation(LinearLayout.VERTICAL);

        // CARD PLACAR SUPERIOR
        LinearLayout cardPlacar = new LinearLayout(this);
        cardPlacar.setOrientation(LinearLayout.HORIZONTAL);
        cardPlacar.setGravity(Gravity.CENTER_VERTICAL);
        cardPlacar.setBackground(criarCard("#0B141A", "#1E3542", 18));
        cardPlacar.setPadding(14, 10, 14, 10);
        LinearLayout.LayoutParams lpPlacar = new LinearLayout.LayoutParams(larguraPainel, LinearLayout.LayoutParams.WRAP_CONTENT);
        lpPlacar.setMargins(0, 0, 0, 8);
        cardPlacar.setLayoutParams(lpPlacar);

        txtWins = new TextView(this);
        txtWins.setText("WIN: 0");
        txtWins.setTextColor(Color.parseColor("#00E676"));
        txtWins.setTextSize(13);
        txtWins.setTypeface(null, Typeface.BOLD);
        txtWins.setPadding(0, 0, 12, 0);

        txtLosses = new TextView(this);
        txtLosses.setText("LOSS: 0");
        txtLosses.setTextColor(Color.parseColor("#FF5252"));
        txtLosses.setTextSize(13);
        txtLosses.setTypeface(null, Typeface.BOLD);

        LinearLayout espacoPlacar = new LinearLayout(this);
        LinearLayout.LayoutParams lpEsp = new LinearLayout.LayoutParams(0, 1, 1f);
        espacoPlacar.setLayoutParams(lpEsp);

        btnPlacarMode = criarBotaoPequeno("AUTO", "#00897B", "#00BFA5");
        btnWinManual = criarBotaoPequeno("+WIN", "#1B5E20", "#00E676");
        btnLossManual = criarBotaoPequeno("+LOSS", "#7F1D1D", "#FF5252");
        btnZerar = criarBotaoPequeno("ZERA", "#263238", "#546E7A");

        btnPlacarMode.setOnClickListener(v -> {
            placarAuto = !placarAuto;
            placarAutomatico = placarAuto;
            btnPlacarMode.setText(placarAuto ? "AUTO" : "MANU");
            btnPlacarMode.setBackground(criarCard(placarAuto ? "#00897B" : "#37474F", "#00BFA5", 10));
        });

        btnWinManual.setOnClickListener(v -> {
            wins++;
            atualizarPlacarUI();
        });

        btnLossManual.setOnClickListener(v -> {
            losses++;
            atualizarPlacarUI();
        });

        btnZerar.setOnClickListener(v -> {
            wins = 0;
            losses = 0;
            atualizarPlacarUI();
        });

        cardPlacar.addView(txtWins);
        cardPlacar.addView(txtLosses);
        cardPlacar.addView(espacoPlacar);
        cardPlacar.addView(btnPlacarMode);
        cardPlacar.addView(btnWinManual);
        cardPlacar.addView(btnLossManual);
        cardPlacar.addView(btnZerar);
        rootView.addView(cardPlacar);

        // PAINEL PRINCIPAL
        LinearLayout painel = new LinearLayout(this);
        painel.setOrientation(LinearLayout.VERTICAL);
        painel.setBackground(criarCard("#0D171E", "#1F3644", 22));
        painel.setPadding(16, 14, 16, 14);
        painel.setLayoutParams(new LinearLayout.LayoutParams(larguraPainel, LinearLayout.LayoutParams.WRAP_CONTENT));

        // TOPO: TITULO + MERCADO + BOTAO X
        LinearLayout rowTop = new LinearLayout(this);
        rowTop.setOrientation(LinearLayout.HORIZONTAL);
        rowTop.setGravity(Gravity.CENTER_VERTICAL);

        TextView titulo = new TextView(this);
        titulo.setText("KESTREL POCKET IA");
        titulo.setTextColor(Color.parseColor("#ECEFF1"));
        titulo.setTextSize(12);
        titulo.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams lpTit = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        titulo.setLayoutParams(lpTit);

        btnMercado = criarBotaoPequeno("OTC", "#0D47A1", "#29B6F6");
        btnMercado.setOnClickListener(v -> {
            mercadoAberto = !mercadoAberto;
            btnMercado.setText(mercadoAberto ? "ABERTO" : "OTC");
            btnMercado.setBackground(criarCard(mercadoAberto ? "#E65100" : "#0D47A1", mercadoAberto ? "#FFB74D" : "#29B6F6", 10));
            atualizarExpiracaoEMensagem();
        });

        btnFechar = criarBotaoPequeno("X", "#B71C1C", "#FF5252");
        btnFechar.setOnClickListener(v -> {
            escaneandoAuto = false;
            stopSelf();
        });

        rowTop.addView(titulo);
        rowTop.addView(btnMercado);
        rowTop.addView(btnFechar);
        painel.addView(rowTop);

        // BARRA DE STATUS DO MODO
        txtModoBarra = new TextView(this);
        txtModoBarra.setText("MODO: 10s OTC | EXPIRACAO: 10s | IA ATIVA");
        txtModoBarra.setTextColor(Color.parseColor("#4FC3F7"));
        txtModoBarra.setTextSize(10);
        txtModoBarra.setTypeface(null, Typeface.BOLD);
        txtModoBarra.setBackground(criarCard("#11212B", "#1E3A4A", 10));
        txtModoBarra.setPadding(12, 7, 12, 7);
        LinearLayout.LayoutParams lpBarraModo = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lpBarraModo.setMargins(0, 8, 0, 8);
        painel.addView(txtModoBarra, lpBarraModo);

        // VISOR CENTRAL DE SINAL
        visorBox = new LinearLayout(this);
        visorBox.setOrientation(LinearLayout.VERTICAL);
        visorBox.setGravity(Gravity.CENTER);
        visorBox.setBackground(criarCard("#101D26", "#233C4B", 16));
        visorBox.setPadding(14, 16, 14, 16);
        LinearLayout.LayoutParams lpVisor = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lpVisor.setMargins(0, 0, 0, 10);
        visorBox.setLayoutParams(lpVisor);

        txtPrincipal = new TextView(this);
        txtPrincipal.setText("AGUARDANDO");
        txtPrincipal.setTextColor(Color.parseColor("#ECEFF1"));
        txtPrincipal.setTextSize(21);
        txtPrincipal.setTypeface(null, Typeface.BOLD);
        txtPrincipal.setGravity(Gravity.CENTER);

        txtSub = new TextView(this);
        txtSub.setText("Lendo velas visiveis na tela...");
        txtSub.setTextColor(Color.parseColor("#90A4AE"));
        txtSub.setTextSize(11);
        txtSub.setGravity(Gravity.CENTER);
        txtSub.setPadding(0, 4, 0, 0);

        visorBox.addView(txtPrincipal);
        visorBox.addView(txtSub);
        painel.addView(visorBox);

        // FORCA DA VELA
        LinearLayout rowForca = new LinearLayout(this);
        rowForca.setOrientation(LinearLayout.HORIZONTAL);
        rowForca.setGravity(Gravity.CENTER_VERTICAL);

        TextView lblForca = new TextView(this);
        lblForca.setText("Forca da vela / sinal");
        lblForca.setTextColor(Color.parseColor("#B0BEC5"));
        lblForca.setTextSize(11);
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
        LinearLayout.LayoutParams lpProg = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 14);
        lpProg.setMargins(0, 5, 0, 10);
        painel.addView(barraForca, lpProg);

        // RELOGIO ILUMINADO ABAIXO DA FORCA
        LinearLayout rowRelogio = new LinearLayout(this);
        rowRelogio.setOrientation(LinearLayout.HORIZONTAL);
        rowRelogio.setGravity(Gravity.CENTER_VERTICAL);
        rowRelogio.setBackground(criarCard("#0B222E", "#00ACC1", 10));
        rowRelogio.setPadding(12, 7, 12, 7);
        LinearLayout.LayoutParams lpRel = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lpRel.setMargins(0, 0, 0, 10);
        rowRelogio.setLayoutParams(lpRel);

        txtRelogio = new TextView(this);
        txtRelogio.setText("RELOGIO: 00:00:00");
        txtRelogio.setTextColor(Color.parseColor("#00E5FF"));
        txtRelogio.setTextSize(12);
        txtRelogio.setTypeface(null, Typeface.BOLD);
        txtRelogio.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        txtLiveBadge = new TextView(this);
        txtLiveBadge.setText("Pocket IA + Visao");
        txtLiveBadge.setTextColor(Color.parseColor("#80DEEA"));
        txtLiveBadge.setTextSize(10);

        rowRelogio.addView(txtRelogio);
        rowRelogio.addView(txtLiveBadge);
        painel.addView(rowRelogio);

        // 4 CARDS DE DIAGNOSTICO EM LINHA
        LinearLayout rowDiag = new LinearLayout(this);
        rowDiag.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpDiag = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lpDiag.setMargins(0, 0, 0, 10);
        rowDiag.setLayoutParams(lpDiag);

        txtTrend = criarCardDiagnostico(rowDiag, "Tendencia", "Analisando");
        txtLastCandle = criarCardDiagnostico(rowDiag, "Vela Atual", "--");
        txtPattern = criarCardDiagnostico(rowDiag, "Estrategia", "Aguardando");
        txtQuality = criarCardDiagnostico(rowDiag, "Qualidade", "--");
        painel.addView(rowDiag);

        // BARRA INFERIOR DE CONTROLES E TIMEFRAMES
        LinearLayout rowControles = new LinearLayout(this);
        rowControles.setOrientation(LinearLayout.HORIZONTAL);
        rowControles.setGravity(Gravity.CENTER_VERTICAL);

        btnScan = criarBotaoInferior("ESCANEAR", "#00897B", "#00E5FF");
        btnAuto = criarBotaoInferior("AUTO: ON", "#1B5E20", "#00E676");
        btn10s = criarBotaoInferior("10s", "#00695C", "#00E5FF");
        btnM1 = criarBotaoInferior("M1", "#16242E", "#2C4657");
        btnM5 = criarBotaoInferior("M5", "#16242E", "#2C4657");

        btnScan.setOnClickListener(v -> {
            sinalTravado = false;
            emPreAlerta = false;
            emCooldown = false;
            txtPrincipal.setText("ESCANEANDO...");
            txtSub.setText("Analisando velas visiveis e IA...");
            executarAnaliseCompleta(true);
        });

        btnAuto.setOnClickListener(v -> {
            escaneandoAuto = !escaneandoAuto;
            btnAuto.setText(escaneandoAuto ? "AUTO: ON" : "AUTO: OFF");
            btnAuto.setBackground(criarCard(escaneandoAuto ? "#1B5E20" : "#263238", escaneandoAuto ? "#00E676" : "#546E7A", 12));
        });

        btn10s.setOnClickListener(v -> selecionarTimeframe("10s"));
        btnM1.setOnClickListener(v -> selecionarTimeframe("M1"));
        btnM5.setOnClickListener(v -> selecionarTimeframe("M5"));

        rowControles.addView(btnScan);
        rowControles.addView(btnAuto);
        rowControles.addView(btn10s);
        rowControles.addView(btnM1);
        rowControles.addView(btnM5);
        painel.addView(rowControles);

        rootView.addView(painel);

        int layoutFlag = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        final WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                layoutFlag,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
        );
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = 20;
        params.y = 220;

        View.OnTouchListener arrastar = new View.OnTouchListener() {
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
                        return false;
                    case MotionEvent.ACTION_MOVE:
                        params.x = initialX + (int) (event.getRawX() - initialTouchX);
                        params.y = initialY + (int) (event.getRawY() - initialTouchY);
                        windowManager.updateViewLayout(rootView, params);
                        return true;
                }
                return false;
            }
        };

        cardPlacar.setOnTouchListener(arrastar);
        painel.setOnTouchListener(arrastar);
        windowManager.addView(rootView, params);
    }

    private void selecionarTimeframe(String tf) {
        timeframeAtual = tf;
        sinalTravado = false;
        emPreAlerta = false;
        emCooldown = false;

        btn10s.setBackground(criarCard(tf.equals("10s") ? "#00695C" : "#16242E", tf.equals("10s") ? "#00E5FF" : "#2C4657", 12));
        btnM1.setBackground(criarCard(tf.equals("M1") ? "#00695C" : "#16242E", tf.equals("M1") ? "#00E5FF" : "#2C4657", 12));
        btnM5.setBackground(criarCard(tf.equals("M5") ? "#00695C" : "#16242E", tf.equals("M5") ? "#00E5FF" : "#2C4657", 12));

        atualizarExpiracaoEMensagem();
    }

    private void atualizarExpiracaoEMensagem() {
        if (timeframeAtual.equals("10s")) {
            expiracaoSegundos = 10;
        } else if (timeframeAtual.equals("M1")) {
            expiracaoSegundos = mercadoAberto ? 120 : 60;
        } else {
            expiracaoSegundos = 300;
        }
        String merc = mercadoAberto ? "ABERTO" : "OTC";
        txtModoBarra.setText("MODO: " + timeframeAtual + " " + merc + " | EXPIRACAO: " + expiracaoSegundos + "s | IA ATIVA");
    }

    private TextView criarCardDiagnostico(LinearLayout parent, String titulo, String valor) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(criarCard("#111F28", "#1F3644", 12));
        box.setPadding(8, 8, 8, 8);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(3, 0, 3, 0);
        box.setLayoutParams(lp);

        TextView tvTit = new TextView(this);
        tvTit.setText(titulo);
        tvTit.setTextColor(Color.parseColor("#78909C"));
        tvTit.setTextSize(9);

        TextView tvVal = new TextView(this);
        tvVal.setText(valor);
        tvVal.setTextColor(Color.WHITE);
        tvVal.setTextSize(10);
        tvVal.setTypeface(null, Typeface.BOLD);
        tvVal.setSingleLine(true);

        box.addView(tvTit);
        box.addView(tvVal);
        parent.addView(box);
        return tvVal;
    }

    private Button criarBotaoPequeno(String texto, String bgHex, String strokeHex) {
        Button b = new Button(this);
        b.setText(texto);
        b.setTextColor(Color.WHITE);
        b.setTextSize(9);
        b.setTypeface(null, Typeface.BOLD);
        b.setBackground(criarCard(bgHex, strokeHex, 10));
        b.setPadding(10, 4, 10, 4);
        b.setMinimumWidth(0);
        b.setMinWidth(0);
        b.setMinimumHeight(0);
        b.setMinHeight(0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, 46);
        lp.setMargins(4, 0, 0, 0);
        b.setLayoutParams(lp);
        return b;
    }

    private Button criarBotaoInferior(String texto, String bgHex, String strokeHex) {
        Button b = new Button(this);
        b.setText(texto);
        b.setTextColor(Color.WHITE);
        b.setTextSize(10);
        b.setTypeface(null, Typeface.BOLD);
        b.setBackground(criarCard(bgHex, strokeHex, 12));
        b.setPadding(8, 6, 8, 6);
        b.setMinimumWidth(0);
        b.setMinWidth(0);
        b.setMinimumHeight(0);
        b.setMinHeight(0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, 54, 1f);
        lp.setMargins(3, 0, 3, 0);
        b.setLayoutParams(lp);
        return b;
    }

    private GradientDrawable criarCard(String bgHex, String strokeHex, int radius) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(bgHex));
        gd.setCornerRadius(radius);
        gd.setStroke(2, Color.parseColor(strokeHex));
        return gd;
    }

    private void atualizarPlacarUI() {
        txtWins.setText("WIN: " + wins);
        txtLosses.setText("LOSS: " + losses);
    }

    private void iniciarRelogioEControle() {
        final SimpleDateFormat sdf = new SimpleDateFormat("HH:mm:ss", Locale.getDefault());
        handler.post(new Runnable() {
            @Override
            public void run() {
                long agora = System.currentTimeMillis();
                if (txtRelogio != null) {
                    txtRelogio.setText("RELOGIO: " + sdf.format(new Date(agora)));
                }

                // Verifica fechamento de operacao ativa para placar automatico
                if (sinalTravado && timestampFimOperacao > 0 && agora >= timestampFimOperacao) {
                    verificarFechamentoOperacao();
                    sinalTravado = false;
                    timestampFimOperacao = 0L;
                    emCooldown = true;
                    timestampFimCooldown = agora + 3000L;
                }

                if (emCooldown && agora >= timestampFimCooldown) {
                    emCooldown = false;
                }

                if (escaneandoAuto && !sinalTravado && !emCooldown) {
                    executarAnaliseCompleta(false);
                }

                handler.postDelayed(this, 1000);
            }
        });
    }

    private Bitmap capturarFrameAtual() {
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

            Bitmap bmp = Bitmap.createBitmap(
                    screenWidth + rowPadding / pixelStride,
                    screenHeight,
                    Bitmap.Config.ARGB_8888
            );
            bmp.copyPixelsFromBuffer(buffer);
            return Bitmap.createBitmap(bmp, 0, 0, screenWidth, screenHeight);
        } catch (Exception e) {
            return null;
        } finally {
            if (image != null) {
                image.close();
            }
        }
    }

    private boolean estaDentroDoPainel(int x, int y) {
        if (rootView == null || rootView.getWidth() == 0) return false;
        int[] loc = new int[2];
        rootView.getLocationOnScreen(loc);
        int margem = 10;
        int left = loc[0] - margem;
        int top = loc[1] - margem;
        int right = loc[0] + rootView.getWidth() + margem;
        int bottom = loc[1] + rootView.getHeight() + margem;
        return x >= left && x <= right && y >= top && y <= bottom;
    }

    private List<VelaInfo> detectarVelasVisiveis(Bitmap bmp) {
        List<VelaInfo> velas = new ArrayList<>();
        if (bmp == null) return velas;

        int w = bmp.getWidth();
        int h = bmp.getHeight();

        // Area ampla do grafico (evita barra superior da conta e botoes inferiores de compra/venda)
        int xInicio = (int) (w * 0.04f);
        int xFim = (int) (w * 0.86f);
        int yInicio = (int) (h * 0.16f);
        int yFim = (int) (h * 0.72f);

        int passoX = 4;
        boolean dentroVela = false;
        int colInicio = -1;
        int greenTotal = 0;
        int redTotal = 0;
        int minY = yFim;
        int maxY = yInicio;
        List<Integer> ysVerdes = new ArrayList<>();
        List<Integer> ysVermelhos = new ArrayList<>();

        for (int x = xInicio; x <= xFim; x += passoX) {
            int gCol = 0;
            int rCol = 0;
            int colMinY = yFim;
            int colMaxY = yInicio;

            for (int y = yInicio; y <= yFim; y += 3) {
                // Ignora completamente qualquer pixel coberto pelo painel flutuante
                if (estaDentroDoPainel(x, y)) continue;

                int pixel = bmp.getPixel(x, y);
                int r = Color.red(pixel);
                int g = Color.green(pixel);
                int b = Color.blue(pixel);

                // Verde vela Pocket Option (alta)
                boolean isVerde = (g > 135 && g > r + 28 && g > b + 20);
                // Vermelho vela Pocket Option (baixa)
                boolean isVermelho = (r > 145 && r > g + 32 && r > b + 28);

                if (isVerde) {
                    gCol++;
                    if (y < colMinY) colMinY = y;
                    if (y > colMaxY) colMaxY = y;
                    ysVerdes.add(y);
                } else if (isVermelho) {
                    rCol++;
                    if (y < colMinY) colMinY = y;
                    if (y > colMaxY) colMaxY = y;
                    ysVermelhos.add(y);
                }
            }

            if (gCol + rCol >= 3) {
                if (!dentroVela) {
                    dentroVela = true;
                    colInicio = x;
                    greenTotal = 0;
                    redTotal = 0;
                    minY = yFim;
                    maxY = yInicio;
                }
                greenTotal += gCol;
                redTotal += rCol;
                if (colMinY < minY) minY = colMinY;
                if (colMaxY > maxY) maxY = colMaxY;
            } else {
                if (dentroVela) {
                    int larguraVela = x - colInicio;
                    if (larguraVela >= 4 && larguraVela <= 75 && (greenTotal + redTotal) >= 5) {
                        VelaInfo v = new VelaInfo();
                        v.colX = (colInicio + x) / 2;
                        v.topY = minY;
                        v.bottomY = maxY;
                        v.verde = greenTotal >= redTotal;
                        v.vermelha = redTotal > greenTotal;
                        int alturaTotal = Math.max(1, maxY - minY);
                        int pixelsDominantes = Math.max(greenTotal, redTotal) * 3;
                        v.forcaCorpo = Math.min(100f, (pixelsDominantes * 100f) / alturaTotal);
                        velas.add(v);
                    }
                    dentroVela = false;
                }
            }
        }

        if (dentroVela) {
            int larguraVela = xFim - colInicio;
            if (larguraVela >= 4 && (greenTotal + redTotal) >= 5) {
                VelaInfo v = new VelaInfo();
                v.colX = (colInicio + xFim) / 2;
                v.topY = minY;
                v.bottomY = maxY;
                v.verde = greenTotal >= redTotal;
                v.vermelha = redTotal > greenTotal;
                int alturaTotal = Math.max(1, maxY - minY);
                int pixelsDominantes = Math.max(greenTotal, redTotal) * 3;
                v.forcaCorpo = Math.min(100f, (pixelsDominantes * 100f) / alturaTotal);
                velas.add(v);
            }
        }

        return velas;
    }

    private float medirPrecoLinhaAtual(Bitmap bmp) {
        if (bmp == null) return -1f;
        int w = bmp.getWidth();
        int h = bmp.getHeight();
        int yInicio = (int) (h * 0.16f);
        int yFim = (int) (h * 0.72f);

        // Escala de preco na borda direita (etiqueta azul/branca do preco atual da Pocket Option)
        int xEtiqueta = (int) (w * 0.91f);
        int somaY = 0;
        int cont = 0;
        for (int y = yInicio; y <= yFim; y += 2) {
            int p = bmp.getPixel(xEtiqueta, y);
            int r = Color.red(p);
            int g = Color.green(p);
            int b = Color.blue(p);
            boolean etiquetaPreco = (b > 150 && g > 110 && r < 120) || (r > 180 && g > 180 && b > 180);
            if (etiquetaPreco) {
                somaY += y;
                cont++;
            }
        }
        if (cont >= 4) {
            return (float) somaY / cont;
        }

        List<VelaInfo> velas = detectarVelasVisiveis(bmp);
        if (!velas.isEmpty()) {
            VelaInfo ultima = velas.get(velas.size() - 1);
            return ultima.verde ? ultima.topY : ultima.bottomY;
        }
        return -1f;
    }

    private void verificarFechamentoOperacao() {
        if (!placarAuto && !placarAutomatico) return;
        Bitmap bmp = capturarFrameAtual();
        if (bmp == null) return;

        List<VelaInfo> velas = detectarVelasVisiveis(bmp);
        float precoSaidaY = medirPrecoLinhaAtual(bmp);

        boolean ganhou = false;
        boolean avaliado = false;

        if (precoEntradaY > 0 && precoSaidaY > 0 && Math.abs(precoSaidaY - precoEntradaY) > 2.5f) {
            // No Android, Y menor = mais alto no grafico (COMPRA ganha)
            if (direcaoOperacaoAtiva.equals("COMPRA")) {
                ganhou = precoSaidaY < precoEntradaY;
                avaliado = true;
            } else if (direcaoOperacaoAtiva.equals("VENDA")) {
                ganhou = precoSaidaY > precoEntradaY;
                avaliado = true;
            }
        } else if (!velas.isEmpty()) {
            VelaInfo ultimaFechada = velas.get(velas.size() - 1);
            if (direcaoOperacaoAtiva.equals("COMPRA")) {
                ganhou = ultimaFechada.verde;
                avaliado = true;
            } else if (direcaoOperacaoAtiva.equals("VENDA")) {
                ganhou = ultimaFechada.vermelha;
                avaliado = true;
            }
        }

        if (avaliado) {
            if (ganhou) {
                wins++;
            } else {
                losses++;
            }
            atualizarPlacarUI();
        }
    }

    private void executarAnaliseCompleta(boolean manual) {
        Bitmap bmp = capturarFrameAtual();
        if (bmp == null) {
            if (mediaProjection == null) {
                txtPrincipal.setText("SEM CAPTURA");
                txtSub.setText("Feche o app e toque em Iniciar -> Iniciar agora");
            }
            return;
        }

        List<VelaInfo> velas = detectarVelasVisiveis(bmp);
        if (velas.size() < 3) {
            txtPrincipal.setText("LENDO GRAFICO...");
            txtSub.setText("Posicione o painel sem cobrir todas as velas");
            txtForcaPct.setText("15%");
            barraForca.setProgress(15);
            return;
        }

        int total = velas.size();
        VelaInfo atual = velas.get(total - 1);
        VelaInfo ant1 = velas.get(total - 2);
        VelaInfo ant2 = velas.get(total - 3);

        // Atualiza card Vela Atual com base na vela mais a direita visivel
        if (atual.verde) {
            txtLastCandle.setText("Alta (Verde)");
            txtLastCandle.setTextColor(Color.parseColor("#00E676"));
        } else {
            txtLastCandle.setText("Baixa (Verm)");
            txtLastCandle.setTextColor(Color.parseColor("#FF5252"));
        }

        // Calcula tendencia macro lendo ate 18 velas visiveis
        int janela = Math.min(18, total);
        int verdes = 0;
        int vermelhas = 0;
        for (int i = total - janela; i < total; i++) {
            if (velas.get(i).verde) verdes++;
            else vermelhas++;
        }
        VelaInfo primeiraJanela = velas.get(total - janela);
        float centroInicio = (primeiraJanela.topY + primeiraJanela.bottomY) / 2f;
        float centroFim = (atual.topY + atual.bottomY) / 2f;
        float deslocamento = centroInicio - centroFim; // positivo = subindo

        String tendencia = "Neutra";
        if (deslocamento > 18 && verdes >= vermelhas) {
            tendencia = "Alta Forte";
            txtTrend.setTextColor(Color.parseColor("#00E676"));
        } else if (deslocamento < -18 && vermelhas >= verdes) {
            tendencia = "Baixa Forte";
            txtTrend.setTextColor(Color.parseColor("#FF5252"));
        } else if (verdes > vermelhas + 1) {
            tendencia = "Alta";
            txtTrend.setTextColor(Color.parseColor("#69F0AE"));
        } else if (vermelhas > verdes + 1) {
            tendencia = "Baixa";
            txtTrend.setTextColor(Color.parseColor("#FF8A80"));
        } else {
            txtTrend.setTextColor(Color.parseColor("#B0BEC5"));
        }
        txtTrend.setText(tendencia);

        // Calcula Suporte e Resistencia forte na janela de 18 velas
        int topoMaisAlto = Integer.MAX_VALUE;
        int fundoMaisBaixo = Integer.MIN_VALUE;
        for (int i = total - janela; i < total - 1; i++) {
            if (velas.get(i).topY < topoMaisAlto) topoMaisAlto = velas.get(i).topY;
            if (velas.get(i).bottomY > fundoMaisBaixo) fundoMaisBaixo = velas.get(i).bottomY;
        }
        int toquesResistencia = 0;
        int toquesSuporte = 0;
        int toleranciaSR = 14;
        for (int i = total - janela; i < total - 1; i++) {
            if (Math.abs(velas.get(i).topY - topoMaisAlto) <= toleranciaSR) toquesResistencia++;
            if (Math.abs(velas.get(i).bottomY - fundoMaisBaixo) <= toleranciaSR) toquesSuporte++;
        }

        // Consulta IA Gemini periodicamente (a cada 4s ou no clique manual) para validar oportunidades
        long agora = System.currentTimeMillis();
        if (!iaConsultando && (manual || (agora - timestampUltimaIA) > 4000L)) {
            consultarGeminiVisao(bmp, timeframeAtual, tendencia, atual.verde ? "VERDE" : "VERMELHA");
        }

        int segAtual = (int) ((agora / 1000L) % 60);
        int minAtual = (int) ((agora / 60000L) % 5);
        int segNaVelaM5 = minAtual * 60 + segAtual;
        int segRestantesM5 = 300 - segNaVelaM5;

        String sinal = "AGUARDAR";
        String estrategia = "Analisando";
        String subTexto = "Aguardando confirmacao limpa...";
        int forca = Math.min(95, Math.max(35, (int) atual.forcaCorpo));
        boolean preAlerta = false;

        if (timeframeAtual.equals("10s")) {
            // 10s: Mais oportunidades com filtro de 2 velas direcionais ou impulso forte + confirmacao IA
            int seg10 = segAtual % 10;
            boolean duasVerdes = atual.verde && ant1.verde && atual.forcaCorpo >= 55;
            boolean duasVermelhas = atual.vermelha && ant1.vermelha && atual.forcaCorpo >= 55;
            boolean impulsoVerde = atual.verde && atual.forcaCorpo >= 74 && !tendencia.startsWith("Baixa");
            boolean impulsoVermelho = atual.vermelha && atual.forcaCorpo >= 74 && !tendencia.startsWith("Alta");

            boolean iaConfortaCompra = !ultimoResultadoIA.contains("VENDA");
            boolean iaConfortaVenda = !ultimoResultadoIA.contains("COMPRA");

            if ((duasVerdes || impulsoVerde) && iaConfortaCompra) {
                estrategia = "Fluxo 10s IA";
                forca = Math.min(96, (int) ((atual.forcaCorpo + ant1.forcaCorpo) / 2f) + 12);
                if (seg10 >= 7 && seg10 <= 8 && !manual) {
                    sinal = "PREPARE COMPRA";
                    subTexto = "Entre em 00:0" + (10 - seg10) + " 鈥� Fluxo Alta 10s";
                    preAlerta = true;
                } else {
                    sinal = "COMPRA";
                    subTexto = "Entrada 10s 鈥� Fluxo Alta confirmado";
                }
            } else if ((duasVermelhas || impulsoVermelho) && iaConfortaVenda) {
                estrategia = "Fluxo 10s IA";
                forca = Math.min(96, (int) ((atual.forcaCorpo + ant1.forcaCorpo) / 2f) + 12);
                if (seg10 >= 7 && seg10 <= 8 && !manual) {
                    sinal = "PREPARE VENDA";
                    subTexto = "Entre em 00:0" + (10 - seg10) + " 鈥� Fluxo Baixa 10s";
                    preAlerta = true;
                } else {
                    sinal = "VENDA";
                    subTexto = "Entrada 10s 鈥� Fluxo Baixa confirmado";
                }
            } else {
                estrategia = "Filtro 10s";
                subTexto = "Filtrando ruido lateral em 10s...";
                forca = 42;
            }

        } else if (timeframeAtual.equals("M1")) {
            // M1: Retracao apenas em S/R forte (leitura 18 velas) ou continuidade limpa de fluxo
            boolean tocouResistenciaForte = toquesResistencia >= 2 && Math.abs(atual.topY - topoMaisAlto) <= toleranciaSR;
            boolean tocouSuporteForte = toquesSuporte >= 2 && Math.abs(atual.bottomY - fundoMaisBaixo) <= toleranciaSR;
            boolean fluxoLimpoAlta = atual.verde && ant1.verde && ant2.verde && atual.forcaCorpo >= 60 && !tocouResistenciaForte;
            boolean fluxoLimpoBaixa = atual.vermelha && ant1.vermelha && ant2.vermelha && atual.forcaCorpo >= 60 && !tocouSuporteForte;

            if (tocouResistenciaForte && segAtual >= 12 && segAtual <= 35 && atual.forcaCorpo <= 65) {
                sinal = "VENDA";
                estrategia = "Retracao Res. M1";
                subTexto = "Toque Resistencia Forte 鈥� Exp: " + expiracaoSegundos + "s";
                forca = 88;
            } else if (tocouSuporteForte && segAtual >= 12 && segAtual <= 35 && atual.forcaCorpo <= 65) {
                sinal = "COMPRA";
                estrategia = "Retracao Sup. M1";
                subTexto = "Toque Suporte Forte 鈥� Exp: " + expiracaoSegundos + "s";
                forca = 88;
            } else if (fluxoLimpoAlta) {
                estrategia = "Fluxo Limpo M1";
                forca = 86;
                if (segAtual >= 53 && segAtual <= 57 && !manual) {
                    sinal = "PREPARE COMPRA";
                    subTexto = "Entre em 00:0" + (60 - segAtual) + " 鈥� Exp: " + expiracaoSegundos + "s";
                    preAlerta = true;
                } else if (segAtual >= 58 || segAtual <= 4 || manual) {
                    sinal = "COMPRA";
                    subTexto = "Fluxo Alta M1 鈥� Exp: " + expiracaoSegundos + "s";
                }
            } else if (fluxoLimpoBaixa) {
                estrategia = "Fluxo Limpo M1";
                forca = 86;
                if (segAtual >= 53 && segAtual <= 57 && !manual) {
                    sinal = "PREPARE VENDA";
                    subTexto = "Entre em 00:0" + (60 - segAtual) + " 鈥� Exp: " + expiracaoSegundos + "s";
                    preAlerta = true;
                } else if (segAtual >= 58 || segAtual <= 4 || manual) {
                    sinal = "VENDA";
                    subTexto = "Fluxo Baixa M1 鈥� Exp: " + expiracaoSegundos + "s";
                }
            } else {
                estrategia = "Leitura 18 Velas";
                subTexto = "Aguardando S/R forte ou fluxo sem ruido...";
                forca = 45;
            }

        } else {
            // M5: Retracao S/R ate 2m30s (150s) do termino separada de Fluxo Vela M5
            boolean tocouResistenciaForte = toquesResistencia >= 2 && Math.abs(atual.topY - topoMaisAlto) <= toleranciaSR;
            boolean tocouSuporteForte = toquesSuporte >= 2 && Math.abs(atual.bottomY - fundoMaisBaixo) <= toleranciaSR;
            boolean fluxoM5Alta = atual.verde && ant1.verde && ant2.verde && atual.forcaCorpo >= 65 && !tocouResistenciaForte;
            boolean fluxoM5Baixa = atual.vermelha && ant1.vermelha && ant2.vermelha && atual.forcaCorpo >= 65 && !tocouSuporteForte;

            if (tocouResistenciaForte && segRestantesM5 <= 150 && segRestantesM5 >= 40) {
                sinal = "VENDA";
                estrategia = "Retracao S/R M5";
                subTexto = "Resistencia Forte M5 鈥� Mesma Vela";
                forca = 91;
            } else if (tocouSuporteForte && segRestantesM5 <= 150 && segRestantesM5 >= 40) {
                sinal = "COMPRA";
                estrategia = "Retracao S/R M5";
                subTexto = "Suporte Forte M5 鈥� Mesma Vela";
                forca = 91;
            } else if (fluxoM5Alta) {
                estrategia = "Fluxo Vela M5";
                forca = 89;
                if (segRestantesM5 <= 7 && segRestantesM5 >= 3 && !manual) {
                    sinal = "PREPARE COMPRA";
                    subTexto = "Entre em 00:0" + segRestantesM5 + " 鈥� Fluxo Alta M5";
                    preAlerta = true;
                } else if (segRestantesM5 <= 2 || segNaVelaM5 <= 8 || manual) {
                    sinal = "COMPRA";
                    subTexto = "Fluxo Alta M5 鈥� Sem obstaculo S/R";
                }
            } else if (fluxoM5Baixa) {
                estrategia = "Fluxo Vela M5";
                forca = 89;
                if (segRestantesM5 <= 7 && segRestantesM5 >= 3 && !manual) {
                    sinal = "PREPARE VENDA";
                    subTexto = "Entre em 00:0" + segRestantesM5 + " 鈥� Fluxo Baixa M5";
                    preAlerta = true;
                } else if (segRestantesM5 <= 2 || segNaVelaM5 <= 8 || manual) {
                    sinal = "VENDA";
                    subTexto = "Fluxo Baixa M5 鈥� Sem obstaculo S/R";
                }
            } else {
                estrategia = "Filtro M5";
                subTexto = "Monitorando S/R (<2m30s) e Fluxo M5...";
                forca = 48;
            }
        }

        // Atualiza UI
        txtForcaPct.setText(forca + "%");
        barraForca.setProgress(forca);
        txtPattern.setText(estrategia);

        if (forca >= 85) {
            txtQuality.setText("Alta");
            txtQuality.setTextColor(Color.parseColor("#00E676"));
        } else if (forca >= 65) {
            txtQuality.setText("Media");
            txtQuality.setTextColor(Color.parseColor("#FFD54F"));
        } else {
            txtQuality.setText("Baixa");
            txtQuality.setTextColor(Color.parseColor("#90A4AE"));
        }

        if (sinal.equals("COMPRA")) {
            txtPrincipal.setText("COMPRA");
            txtPrincipal.setTextColor(Color.parseColor("#00E676"));
            txtSub.setText(subTexto);
            visorBox.setBackground(criarCard("#0B2E1E", "#00E676", 16));
            iniciarContagemOperacao("COMPRA", bmp);
        } else if (sinal.equals("VENDA")) {
            txtPrincipal.setText("VENDA");
            txtPrincipal.setTextColor(Color.parseColor("#FF5252"));
            txtSub.setText(subTexto);
            visorBox.setBackground(criarCard("#2E1014", "#FF5252", 16));
            iniciarContagemOperacao("VENDA", bmp);
        } else if (preAlerta) {
            txtPrincipal.setText(sinal);
            txtPrincipal.setTextColor(Color.parseColor("#FFD54F"));
            txtSub.setText(subTexto);
            visorBox.setBackground(criarCard("#2E240B", "#FFD54F", 16));
        } else {
            txtPrincipal.setText("AGUARDANDO");
            txtPrincipal.setTextColor(Color.parseColor("#ECEFF1"));
            txtSub.setText(subTexto);
            visorBox.setBackground(criarCard("#101D26", "#233C4B", 16));
        }
    }

    private void iniciarContagemOperacao(String direcao, Bitmap bmp) {
        sinalTravado = true;
        direcaoOperacaoAtiva = direcao;
        precoEntradaY = medirPrecoLinhaAtual(bmp);
        timestampFimOperacao = System.currentTimeMillis() + (expiracaoSegundos * 1000L);
    }

    private void consultarGeminiVisao(Bitmap bmp, String tf, String trend, String corVelaAtual) {
        if (GEMINI_API_KEY == null || GEMINI_API_KEY.isEmpty()) return;
        iaConsultando = true;
        timestampUltimaIA = System.currentTimeMillis();

        final Bitmap reduzido = Bitmap.createScaledBitmap(bmp, 480, (int) (480f * bmp.getHeight() / bmp.getWidth()), true);
        iaExecutor.execute(() -> {
            try {
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                reduzido.compress(Bitmap.CompressFormat.JPEG, 65, baos);
                String base64Img = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);

                String prompt = "Analise as velas visiveis da Pocket Option em " + tf + ". Tendencia local: " + trend
                        + ", vela atual: " + corVelaAtual
                        + ". Responda APENAS em uma linha no formato: DIRECAO|MOTIVO (onde DIRECAO deve ser COMPRA, VENDA ou NEUTRO).";

                            org.json.JSONObject textPart = new org.json.JSONObject();
            textPart.put("text", prompt);
            org.json.JSONObject inlineData = new org.json.JSONObject();
            inlineData.put("mime_type", "image/jpeg");
            inlineData.put("data", base64Img);
            org.json.JSONObject imgPart = new org.json.JSONObject();
            imgPart.put("inline_data", inlineData);
            org.json.JSONArray parts = new org.json.JSONArray();
            parts.put(textPart);
            parts.put(imgPart);
            org.json.JSONObject contentObj = new org.json.JSONObject();
            contentObj.put("parts", parts);
            org.json.JSONArray contents = new org.json.JSONArray();
            contents.put(contentObj);
            org.json.JSONObject bodyObj = new org.json.JSONObject();
            bodyObj.put("contents", contents);
            String jsonBody = bodyObj.toString();


                URL url = new URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=" + GEMINI_API_KEY);
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setConnectTimeout(4500);
                conn.setReadTimeout(4500);
                conn.setDoOutput(true);

                try (OutputStream os = conn.getOutputStream()) {
                    os.write(jsonBody.getBytes("UTF-8"));
                }

                if (conn.getResponseCode() == 200) {
                    BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), "UTF-8"));
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = br.readLine()) != null) {
                        sb.append(line);
                    }
                    String resp = sb.toString().toUpperCase(Locale.ROOT);
                    if (resp.contains("COMPRA")) {
                        ultimoResultadoIA = "COMPRA";
                    } else if (resp.contains("VENDA")) {
                        ultimoResultadoIA = "VENDA";
                    } else {
                        ultimoResultadoIA = "NEUTRO";
                    }
                    String[] partes = ultimoResultadoIA.split(Pattern.quote("|"));
                    if (partes.length > 0) {
                        ultimoResultadoIA = partes[0];
                    }
                }
            } catch (Exception ignored) {
            } finally {
                iaConsultando = false;
            }
        });
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        escaneandoAuto = false;
        if (rootView != null && windowManager != null) {
            windowManager.removeView(rootView);
        }
        if (virtualDisplay != null) virtualDisplay.release();
        if (imageReader != null) imageReader.close();
        if (mediaProjection != null) mediaProjection.stop();
        if (captureThread != null) captureThread.quitSafely();
        iaExecutor.shutdownNow();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
