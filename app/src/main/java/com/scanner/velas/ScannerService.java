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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

public class ScannerService extends Service {

    private static final String CHANNEL_ID = "kestrel_scanner_channel";
    private static final String GEMINI_API_KEY = "AQ.Ab8RN6K5ITwk_JZPgN4HdzU9qyALGMRKH-6eBMONKM_irkdP0g";

    private WindowManager windowManager;
    private LinearLayout rootView;
    private LinearLayout visorBox;

    private TextView txtWins, txtLosses;
    private TextView txtRelogio, txtSubRelogio;
    private TextView txtPrincipal, txtSub, txtForcaPct, txtModoInfo;
    private TextView txtTrend, txtLastCandle, txtPattern, txtQuality;
    private Button btnAuto, btnScan, btn10s, btnM1, btnM5;
    private Button btnMercado, btnPlacarModo, btnAddWin, btnAddLoss, btnZerar, btnFechar;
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
    private boolean analisandoAgora = false;

    private String timeframeAtual = "M1";
    private int wins = 0;
    private int losses = 0;

    private String ultimaDirecaoSinal = "";
    private double precoEntradaY = -1;
    private long timestampFimOperacao = 0;
    private int ultimaForcaCalculada = 0;

    private final Runnable tarefaRelogio = new Runnable() {
        @Override
        public void run() {
            atualizarRelogioEContadores();
            handler.postDelayed(this, 500);
        }
    };

    private final Runnable tarefaAutoScan = new Runnable() {
        @Override
        public void run() {
            if (escaneandoAuto && !sinalTravado && !analisandoAgora) {
                executarAnaliseCompleta(false);
            }
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        DisplayMetrics metrics = new DisplayMetrics();
        WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        if (wm != null) {
            wm.getDefaultDisplay().getRealMetrics(metrics);
            screenWidth = metrics.widthPixels;
            screenHeight = metrics.heightPixels;
            screenDensity = metrics.densityDpi;
        }
        iniciarNotificacao();
        iniciarJanelaFlutuante();
        handler.post(tarefaRelogio);
        handler.postDelayed(tarefaAutoScan, 1000);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        iniciarNotificacao();
        if (rootView == null) {
            iniciarJanelaFlutuante();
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
                    try {
                        mediaProjection = mpm.getMediaProjection(resultCode, data);
                        if (mediaProjection != null) {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                                mediaProjection.registerCallback(new MediaProjection.Callback() {
                                    @Override
                                    public void onStop() {
                                        limparCaptura();
                                    }
                                }, handler);
                            }
                            configurarCaptura();
                        }
                    } catch (Exception e) {
                        atualizarVisor("ERRO CAPTURA", e.getMessage(), "#FF5252", "#2A1215", 0);
                    }
                }
            }
        }
        return START_STICKY;
    }

    private void iniciarNotificacao() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "Kestrel Scanner IA", NotificationManager.IMPORTANCE_LOW);
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) {
                manager.createNotificationChannel(channel);
            }
        }
        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        Notification notif = builder
                .setContentTitle("Kestrel Scanner IA Ativo")
                .setContentText("Analisando grafico em tempo real")
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .build();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(1, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(1, notif);
        }
    }

    private void configurarCaptura() {
        if (mediaProjection == null || screenWidth <= 0 || screenHeight <= 0) return;
        if (virtualDisplay != null) {
            virtualDisplay.release();
            virtualDisplay = null;
        }
        if (imageReader != null) {
            imageReader.close();
            imageReader = null;
        }
        imageReader = ImageReader.newInstance(screenWidth, screenHeight, PixelFormat.RGBA_8888, 2);
        virtualDisplay = mediaProjection.createVirtualDisplay(
                "KestrelCapture",
                screenWidth, screenHeight, screenDensity,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                imageReader.getSurface(), null, handler);
    }

    private void limparCaptura() {
        if (virtualDisplay != null) {
            virtualDisplay.release();
            virtualDisplay = null;
        }
        if (imageReader != null) {
            imageReader.close();
            imageReader = null;
        }
        mediaProjection = null;
    }

    private GradientDrawable criarCard(String corFundo, String corBorda, int raio) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(corFundo));
        gd.setStroke(2, Color.parseColor(corBorda));
        gd.setCornerRadius(raio);
        return gd;
    }

    private void iniciarJanelaFlutuante() {
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        int larguraPainel = Math.min(760, (int) (screenWidth * 0.72));
        if (larguraPainel < 660) larguraPainel = 660;

        rootView = new LinearLayout(this);
        rootView.setOrientation(LinearLayout.VERTICAL);

        // 1. CARD SUPERIOR: PLACAR E CONTROLES MANUAIS/AUTO
        LinearLayout cardPlacar = new LinearLayout(this);
        cardPlacar.setOrientation(LinearLayout.HORIZONTAL);
        cardPlacar.setGravity(Gravity.CENTER_VERTICAL);
        cardPlacar.setBackground(criarCard("#0D171E", "#1E3542", 18));
        cardPlacar.setPadding(12, 8, 12, 8);
        LinearLayout.LayoutParams lpCard1 = new LinearLayout.LayoutParams(larguraPainel, LinearLayout.LayoutParams.WRAP_CONTENT);
        lpCard1.setMargins(0, 0, 0, 6);
        cardPlacar.setLayoutParams(lpCard1);

        txtWins = new TextView(this);
        txtWins.setText("WIN: 0");
        txtWins.setTextColor(Color.parseColor("#00E676"));
        txtWins.setTextSize(12);
        txtWins.setTypeface(null, Typeface.BOLD);

        txtLosses = new TextView(this);
        txtLosses.setText("  LOSS: 0");
        txtLosses.setTextColor(Color.parseColor("#FF5252"));
        txtLosses.setTextSize(12);
        txtLosses.setTypeface(null, Typeface.BOLD);

        View espacoPlacar = new View(this);
        LinearLayout.LayoutParams lpEsp = new LinearLayout.LayoutParams(0, 1, 1f);

        btnPlacarModo = criarBotaoMini("AUTO", "#004D40", "#00E676");
        btnPlacarModo.setOnClickListener(v -> {
            placarAuto = !placarAuto;
            placarAutomatico = placarAuto;
            btnPlacarModo.setText(placarAuto ? "AUTO" : "MANU");
            btnPlacarModo.setBackground(criarCard(placarAuto ? "#004D40" : "#37474F", placarAuto ? "#00E676" : "#90A4AE", 10));
            btnPlacarModo.setTextColor(Color.parseColor(placarAuto ? "#00E676" : "#FFFFFF"));
        });

        btnAddWin = criarBotaoMini("+WIN", "#102A1E", "#00E676");
        btnAddWin.setOnClickListener(v -> {
            wins++;
            atualizarPlacarUI();
        });

        btnAddLoss = criarBotaoMini("+LOSS", "#2C1417", "#FF5252");
        btnAddLoss.setOnClickListener(v -> {
            losses++;
            atualizarPlacarUI();
        });

        btnZerar = criarBotaoMini("ZERAR", "#1B2832", "#B0BEC5");
        btnZerar.setOnClickListener(v -> {
            wins = 0;
            losses = 0;
            atualizarPlacarUI();
        });

        cardPlacar.addView(txtWins);
        cardPlacar.addView(txtLosses);
        cardPlacar.addView(espacoPlacar, lpEsp);
        cardPlacar.addView(btnPlacarModo);
        cardPlacar.addView(btnAddWin);
        cardPlacar.addView(btnAddLoss);
        cardPlacar.addView(btnZerar);
        rootView.addView(cardPlacar);

        // 2. PAINEL PRINCIPAL
        LinearLayout painel = new LinearLayout(this);
        painel.setOrientation(LinearLayout.VERTICAL);
        painel.setBackground(criarCard("#0A1217", "#1C313D", 20));
        painel.setPadding(14, 10, 14, 12);
        painel.setLayoutParams(new LinearLayout.LayoutParams(larguraPainel, LinearLayout.LayoutParams.WRAP_CONTENT));

        // TOPO: MARCA + MERCADO + BOTAO X
        LinearLayout rowTopo = new LinearLayout(this);
        rowTopo.setOrientation(LinearLayout.HORIZONTAL);
        rowTopo.setGravity(Gravity.CENTER_VERTICAL);

        TextView txtMarca = new TextView(this);
        txtMarca.setText("KESTREL SCANNER IA");
        txtMarca.setTextColor(Color.parseColor("#E0F7FA"));
        txtMarca.setTextSize(11);
        txtMarca.setTypeface(null, Typeface.BOLD);

        View espTopo = new View(this);
        LinearLayout.LayoutParams lpEspTopo = new LinearLayout.LayoutParams(0, 1, 1f);

        btnMercado = criarBotaoMini("OTC", "#0D2B45", "#40C4FF");
        btnMercado.setOnClickListener(v -> {
            mercadoAberto = !mercadoAberto;
            btnMercado.setText(mercadoAberto ? "ABERTO" : "OTC");
            btnMercado.setBackground(criarCard(mercadoAberto ? "#3E2723" : "#0D2B45", mercadoAberto ? "#FFD54F" : "#40C4FF", 10));
            btnMercado.setTextColor(Color.parseColor(mercadoAberto ? "#FFD54F" : "#40C4FF"));
            atualizarBarraModo();
        });

        btnFechar = criarBotaoMini("X", "#3B1216", "#FF5252");
        btnFechar.setOnClickListener(v -> stopSelf());

        rowTopo.addView(txtMarca);
        rowTopo.addView(espTopo, lpEspTopo);
        rowTopo.addView(btnMercado);
        rowTopo.addView(btnFechar);
        painel.addView(rowTopo);

        // FAIXA STATUS MODO / EXPIRACAO
        txtModoInfo = new TextView(this);
        txtModoInfo.setText("MODO: M1 OTC  |  EXPIRACAO: 60s  |  TEMPO REAL");
        txtModoInfo.setTextColor(Color.parseColor("#80DEEA"));
        txtModoInfo.setTextSize(10);
        txtModoInfo.setTypeface(null, Typeface.BOLD);
        txtModoInfo.setBackground(criarCard("#0E1D26", "#1B3644", 10));
        txtModoInfo.setPadding(10, 6, 10, 6);
        LinearLayout.LayoutParams lpModo = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lpModo.setMargins(0, 6, 0, 8);
        painel.addView(txtModoInfo, lpModo);

        // VISOR CENTRAL DE SINAL
        visorBox = new LinearLayout(this);
        visorBox.setOrientation(LinearLayout.VERTICAL);
        visorBox.setGravity(Gravity.CENTER);
        visorBox.setBackground(criarCard("#0F1C24", "#243B4A", 14));
        visorBox.setPadding(12, 12, 12, 12);
        LinearLayout.LayoutParams lpVisor = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lpVisor.setMargins(0, 0, 0, 8);

        txtPrincipal = new TextView(this);
        txtPrincipal.setText("AGUARDANDO");
        txtPrincipal.setTextColor(Color.WHITE);
        txtPrincipal.setTextSize(20);
        txtPrincipal.setTypeface(null, Typeface.BOLD);
        txtPrincipal.setGravity(Gravity.CENTER);

        txtSub = new TextView(this);
        txtSub.setText("Monitorando velas e zonas fortes...");
        txtSub.setTextColor(Color.parseColor("#B0BEC5"));
        txtSub.setTextSize(11);
        txtSub.setGravity(Gravity.CENTER);

        visorBox.addView(txtPrincipal);
        visorBox.addView(txtSub);
        painel.addView(visorBox, lpVisor);

        // BARRA DE FORCA DA VELA
        LinearLayout rowForca = new LinearLayout(this);
        rowForca.setOrientation(LinearLayout.HORIZONTAL);
        TextView lblForca = new TextView(this);
        lblForca.setText("Forca da vela / sinal");
        lblForca.setTextColor(Color.parseColor("#90A4AE"));
        lblForca.setTextSize(10);

        View espForca = new View(this);
        txtForcaPct = new TextView(this);
        txtForcaPct.setText("0%");
        txtForcaPct.setTextColor(Color.parseColor("#00E5FF"));
        txtForcaPct.setTextSize(11);
        txtForcaPct.setTypeface(null, Typeface.BOLD);

        rowForca.addView(lblForca);
        rowForca.addView(espForca, new LinearLayout.LayoutParams(0, 1, 1f));
        rowForca.addView(txtForcaPct);
        painel.addView(rowForca);

        barraForca = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        barraForca.setMax(100);
        barraForca.setProgress(0);
        LinearLayout.LayoutParams lpBar = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 12);
        lpBar.setMargins(0, 4, 0, 8);
        painel.addView(barraForca, lpBar);

        // RELOGIO ILUMINADO ABAIXO DA FORCA
        LinearLayout rowRelogio = new LinearLayout(this);
        rowRelogio.setOrientation(LinearLayout.HORIZONTAL);
        rowRelogio.setGravity(Gravity.CENTER_VERTICAL);
        rowRelogio.setBackground(criarCard("#0D1F29", "#1E4254", 10));
        rowRelogio.setPadding(10, 6, 10, 6);
        LinearLayout.LayoutParams lpRel = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lpRel.setMargins(0, 0, 0, 8);

        txtRelogio = new TextView(this);
        txtRelogio.setText("RELOGIO: 00:00:00");
        txtRelogio.setTextColor(Color.parseColor("#00E5FF"));
        txtRelogio.setTextSize(12);
        txtRelogio.setTypeface(null, Typeface.BOLD);

        View espRel = new View(this);
        txtSubRelogio = new TextView(this);
        txtSubRelogio.setText("Min. 80% | Exp: 60s");
        txtSubRelogio.setTextColor(Color.parseColor("#B0BEC5"));
        txtSubRelogio.setTextSize(10);

        rowRelogio.addView(txtRelogio);
        rowRelogio.addView(espRel, new LinearLayout.LayoutParams(0, 1, 1f));
        rowRelogio.addView(txtSubRelogio);
        painel.addView(rowRelogio, lpRel);

        // 4 CARDS LADO A LADO
        LinearLayout rowCards = new LinearLayout(this);
        rowCards.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpCards = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lpCards.setMargins(0, 0, 0, 8);

        txtTrend = criarCardInfo(rowCards, "Tendencia", "Neutra");
        txtLastCandle = criarCardInfo(rowCards, "Vela Atual", "--");
        txtPattern = criarCardInfo(rowCards, "Estrategia", "Nenhuma");
        txtQuality = criarCardInfo(rowCards, "Qualidade", "--");
        painel.addView(rowCards, lpCards);

        // BOTOES INFERIORES: ESCANEAR | AUTO | 10s | M1 | M5
        LinearLayout rowBotoes = new LinearLayout(this);
        rowBotoes.setOrientation(LinearLayout.HORIZONTAL);

        btnScan = criarBotaoAcao("ESCANEAR", "#00695C", "#00E676", 1.3f);
        btnScan.setOnClickListener(v -> {
            sinalTravado = false;
            emCooldown = false;
            executarAnaliseCompleta(true);
        });

        btnAuto = criarBotaoAcao("AUTO: ON", "#0D2B45", "#40C4FF", 1.1f);
        btnAuto.setOnClickListener(v -> {
            escaneandoAuto = !escaneandoAuto;
            btnAuto.setText(escaneandoAuto ? "AUTO: ON" : "AUTO: OFF");
            btnAuto.setBackground(criarCard(escaneandoAuto ? "#0D2B45" : "#263238", escaneandoAuto ? "#40C4FF" : "#78909C", 10));
            btnAuto.setTextColor(Color.parseColor(escaneandoAuto ? "#40C4FF" : "#B0BEC5"));
        });

        btn10s = criarBotaoAcao("10s", "#14222B", "#455A64", 0.75f);
        btnM1 = criarBotaoAcao("M1", "#004D40", "#00E676", 0.75f);
        btnM5 = criarBotaoAcao("M5", "#14222B", "#455A64", 0.75f);

        btn10s.setOnClickListener(v -> selecionarTimeframe("10s"));
        btnM1.setOnClickListener(v -> selecionarTimeframe("M1"));
        btnM5.setOnClickListener(v -> selecionarTimeframe("M5"));

        rowBotoes.addView(btnScan);
        rowBotoes.addView(btnAuto);
        rowBotoes.addView(btn10s);
        rowBotoes.addView(btnM1);
        rowBotoes.addView(btnM5);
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
        params.x = 20;
        params.y = 160;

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
                        windowManager.updateViewLayout(rootView, params);
                        return true;
                }
                return false;
            }
        };

        cardPlacar.setOnTouchListener(dragListener);
        txtMarca.setOnTouchListener(dragListener);
        windowManager.addView(rootView, params);
        atualizarBarraModo();
    }

    private Button criarBotaoMini(String texto, String fundo, String borda) {
        Button b = new Button(this);
        b.setText(texto);
        b.setTextColor(Color.parseColor(borda));
        b.setTextSize(9);
        b.setTypeface(null, Typeface.BOLD);
        b.setBackground(criarCard(fundo, borda, 10));
        b.setPadding(12, 4, 12, 4);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, 44);
        lp.setMargins(4, 0, 0, 0);
        b.setLayoutParams(lp);
        return b;
    }

    private Button criarBotaoAcao(String texto, String fundo, String borda, float peso) {
        Button b = new Button(this);
        b.setText(texto);
        b.setTextColor(Color.WHITE);
        b.setTextSize(10);
        b.setTypeface(null, Typeface.BOLD);
        b.setBackground(criarCard(fundo, borda, 10));
        b.setPadding(4, 4, 4, 4);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, 52, peso);
        lp.setMargins(3, 0, 3, 0);
        b.setLayoutParams(lp);
        return b;
    }

    private TextView criarCardInfo(LinearLayout pai, String titulo, String valor) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(criarCard("#0E1A22", "#1C313D", 10));
        box.setPadding(8, 6, 8, 6);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(3, 0, 3, 0);
        box.setLayoutParams(lp);

        TextView lbl = new TextView(this);
        lbl.setText(titulo);
        lbl.setTextColor(Color.parseColor("#78909C"));
        lbl.setTextSize(9);

        TextView val = new TextView(this);
        val.setText(valor);
        val.setTextColor(Color.WHITE);
        val.setTextSize(10);
        val.setTypeface(null, Typeface.BOLD);
        val.setSingleLine(true);

        box.addView(lbl);
        box.addView(val);
        pai.addView(box);
        return val;
    }

    private void selecionarTimeframe(String tf) {
        timeframeAtual = tf;
        sinalTravado = false;
        emPreAlerta = false;
        btn10s.setBackground(criarCard(tf.equals("10s") ? "#004D40" : "#14222B", tf.equals("10s") ? "#00E676" : "#455A64", 10));
        btnM1.setBackground(criarCard(tf.equals("M1") ? "#004D40" : "#14222B", tf.equals("M1") ? "#00E676" : "#455A64", 10));
        btnM5.setBackground(criarCard(tf.equals("M5") ? "#004D40" : "#14222B", tf.equals("M5") ? "#00E676" : "#455A64", 10));
        atualizarBarraModo();
        executarAnaliseCompleta(true);
    }

    private int getExpiracaoSegundos() {
        if (timeframeAtual.equals("10s")) return 10;
        if (timeframeAtual.equals("M1")) return mercadoAberto ? 120 : 60;
        return 300;
    }

    private void atualizarBarraModo() {
        int exp = getExpiracaoSegundos();
        String mStr = mercadoAberto ? "ABERTO" : "OTC";
        txtModoInfo.setText("MODO: " + timeframeAtual + " " + mStr + "  |  EXPIRACAO: " + exp + "s  |  UNIVERSAL");
        txtSubRelogio.setText("Min. 80% | Exp: " + exp + "s");
    }

    private void atualizarPlacarUI() {
        txtWins.setText("WIN: " + wins);
        txtLosses.setText("  LOSS: " + losses);
    }

    private void atualizarRelogioEContadores() {
        long agora = System.currentTimeMillis();
        String hora = new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date(agora));
        txtRelogio.setText("RELOGIO: " + hora);

        if (sinalTravado && timestampFimOperacao > 0) {
            long restante = (timestampFimOperacao - agora) / 1000L;
            if (restante > 0) {
                txtSub.setText("Operacao ativa (" + ultimaDirecaoSinal + ") - Fecha em " + restante + "s");
            } else {
                sinalTravado = false;
                if (placarAuto && precoEntradaY > 0) {
                    Bitmap bmp = capturarTela();
                    if (bmp != null) {
                        double precoSaidaY = medirPrecoAtualY(bmp);
                        bmp.recycle();
                        if (precoSaidaY > 0) {
                            boolean ganhou = ultimaDirecaoSinal.equals("COMPRA")
                                    ? (precoSaidaY < precoEntradaY - 2)
                                    : (precoSaidaY > precoEntradaY + 2);
                            if (ganhou) wins++; else losses++;
                            atualizarPlacarUI();
                        }
                    }
                }
                precoEntradaY = -1;
                timestampFimOperacao = 0;
                atualizarVisor("AGUARDANDO", "Buscando proxima oportunidade...", "#FFFFFF", "#0F1C24", ultimaForcaCalculada);
            }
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
            Bitmap bitmap = Bitmap.createBitmap(
                    screenWidth + rowPadding / pixelStride, screenHeight, Bitmap.Config.ARGB_8888);
            bitmap.copyPixelsFromBuffer(buffer);
            return Bitmap.createBitmap(bitmap, 0, 0, screenWidth, screenHeight);
        } catch (Exception e) {
            return null;
        } finally {
            if (image != null) image.close();
        }
    }

    private static class VelaInfo {
        int topY, bottomY, centroY, altura;
        boolean verde;
    }

    private List<VelaInfo> detectarVelas(Bitmap bmp) {
        List<VelaInfo> velas = new ArrayList<>();
        int w = bmp.getWidth();
        int h = bmp.getHeight();
        boolean retrato = h > w;

        int xIni = retrato ? (int) (w * 0.08) : (int) (w * 0.14);
        int xFim = retrato ? (int) (w * 0.86) : (int) (w * 0.80);
        int yIni = retrato ? (int) (h * 0.22) : (int) (h * 0.18);
        int yFim = retrato ? (int) (h * 0.68) : (int) (h * 0.78);

        int[] loc = new int[2];
        int pLeft = 0, pTop = 0, pRight = 0, pBottom = 0;
        if (rootView != null) {
            rootView.getLocationOnScreen(loc);
            pLeft = loc[0] - 8;
            pTop = loc[1] - 8;
            pRight = loc[0] + rootView.getWidth() + 8;
            pBottom = loc[1] + rootView.getHeight() + 8;
        }

        int passoX = Math.max(4, (xFim - xIni) / 48);
        for (int x = xIni; x <= xFim; x += passoX) {
            int verdes = 0, vermelhas = 0;
            int minY = h, maxY = 0;
            for (int y = yIni; y <= yFim; y += 3) {
                if (x >= pLeft && x <= pRight && y >= pTop && y <= pBottom) continue;
                int c = bmp.getPixel(x, y);
                int r = Color.red(c);
                int g = Color.green(c);
                int b = Color.blue(c);

                boolean isVerde = (g > r + 28 && g > 95) || (g > 130 && b > 120 && r < 90);
                boolean isVermelha = (r > g + 28 && r > 105) || (r > 140 && b > 90 && g < 85);

                if (isVerde) {
                    verdes++;
                    if (y < minY) minY = y;
                    if (y > maxY) maxY = y;
                } else if (isVermelha) {
                    vermelhas++;
                    if (y < minY) minY = y;
                    if (y > maxY) maxY = y;
                }
            }
            if (verdes + vermelhas >= 4 && maxY > minY) {
                VelaInfo v = new VelaInfo();
                v.topY = minY;
                v.bottomY = maxY;
                v.centroY = (minY + maxY) / 2;
                v.altura = maxY - minY;
                v.verde = verdes >= vermelhas;
                velas.add(v);
            }
        }
        return velas;
    }

    private double medirPrecoAtualY(Bitmap bmp) {
        List<VelaInfo> velas = detectarVelas(bmp);
        if (velas.isEmpty()) return -1;
        VelaInfo ultima = velas.get(velas.size() - 1);
        return ultima.verde ? ultima.topY : ultima.bottomY;
    }

    private void executarAnaliseCompleta(boolean forcarManual) {
        if (analisandoAgora && !forcarManual) return;
        Bitmap bmp = capturarTela();
        if (bmp == null) {
            atualizarVisor("SEM CAPTURA", "Reabra o app e toque em Iniciar agora", "#FFB74D", "#261A0D", 0);
            return;
        }

        List<VelaInfo> velas = detectarVelas(bmp);
        if (velas.size() < 6) {
            bmp.recycle();
            atualizarVisor("LENDO GRAFICO", "Posicione as velas visiveis na tela...", "#80DEEA", "#0F1C24", 15);
            return;
        }

        int n = velas.size();
        VelaInfo v1 = velas.get(n - 1);
        VelaInfo v2 = velas.get(n - 2);
        VelaInfo v3 = velas.get(n - 3);

        int verdesTotal = 0;
        int minGeral = Integer.MAX_VALUE;
        int maxGeral = Integer.MIN_VALUE;
        int somaAlturas = 0;

        int inicioJanela = Math.max(0, n - 18);
        for (int i = inicioJanela; i < n; i++) {
            VelaInfo v = velas.get(i);
            if (v.verde) verdesTotal++;
            if (v.topY < minGeral) minGeral = v.topY;
            if (v.bottomY > maxGeral) maxGeral = v.bottomY;
            somaAlturas += v.altura;
        }
        int qtdJanela = n - inicioJanela;
        double mediaAltura = (double) somaAlturas / Math.max(1, qtdJanela);
        int amplitude = Math.max(20, maxGeral - minGeral);

        boolean tendenciaAlta = verdesTotal >= (qtdJanela * 0.58) && v1.centroY < velas.get(inicioJanela).centroY;
        boolean tendenciaBaixa = (qtdJanela - verdesTotal) >= (qtdJanela * 0.58) && v1.centroY > velas.get(inicioJanela).centroY;

        String trendStr = tendenciaAlta ? "Alta Forte" : (tendenciaBaixa ? "Baixa Forte" : "Lateral");
        String velaAtualStr = v1.verde ? "Alta (Verde)" : "Baixa (Verm.)";
        txtTrend.setText(trendStr);
        txtTrend.setTextColor(Color.parseColor(tendenciaAlta ? "#00E676" : (tendenciaBaixa ? "#FF5252" : "#FFD54F")));
        txtLastCandle.setText(velaAtualStr);
        txtLastCandle.setTextColor(Color.parseColor(v1.verde ? "#00E676" : "#FF5252"));

        int toquesTopo = 0, toquesFundo = 0;
        double tolZona = amplitude * 0.10;
        for (int i = inicioJanela; i < n - 1; i++) {
            if (Math.abs(velas.get(i).topY - minGeral) <= tolZona) toquesTopo++;
            if (Math.abs(velas.get(i).bottomY - maxGeral) <= tolZona) toquesFundo++;
        }

        boolean pertoResistenciaForte = (v1.topY <= minGeral + tolZona) && toquesTopo >= 2;
        boolean pertoSuporteForte = (v1.bottomY >= maxGeral - tolZona) && toquesFundo >= 2;
        boolean volatilidadeAlta = v1.altura > mediaAltura * 2.1;

        int forca = (int) Math.min(98, Math.max(35, (v1.altura / Math.max(1.0, mediaAltura)) * 55 + (tendenciaAlta || tendenciaBaixa ? 25 : 0)));
        ultimaForcaCalculada = forca;
        txtForcaPct.setText(forca + "%");
        barraForca.setProgress(forca);

        int sec = (int) ((System.currentTimeMillis() / 1000L) % 60);
        int min = (int) ((System.currentTimeMillis() / 60000L) % 5);
        int segsRestantesM5 = (4 - min) * 60 + (60 - sec);

        String direcao = "AGUARDAR";
        String estrategia = "Monitorando";
        String qualidade = forca >= 80 ? "Alta" : (forca >= 60 ? "Media" : "Baixa");
        boolean preAlerta = false;

        if (timeframeAtual.equals("10s")) {
            if (v1.verde && v2.verde && v3.verde && tendenciaAlta && forca >= 75) {
                direcao = "COMPRA";
                estrategia = "Fluxo 10s Alta";
            } else if (!v1.verde && !v2.verde && !v3.verde && tendenciaBaixa && forca >= 75) {
                direcao = "VENDA";
                estrategia = "Fluxo 10s Baixa";
            }
        } else if (timeframeAtual.equals("M1")) {
            if (sec >= 53 && sec <= 58) {
                if (v1.verde && v2.verde && tendenciaAlta && !volatilidadeAlta && !pertoResistenciaForte) {
                    direcao = "COMPRA";
                    estrategia = "Pre-Fluxo M1";
                    preAlerta = true;
                } else if (!v1.verde && !v2.verde && tendenciaBaixa && !volatilidadeAlta && !pertoSuporteForte) {
                    direcao = "VENDA";
                    estrategia = "Pre-Fluxo M1";
                    preAlerta = true;
                }
            } else if (sec >= 3 && sec <= 30) {
                if (pertoSuporteForte && v1.verde) {
                    direcao = "COMPRA";
                    estrategia = "Retracao Sup. M1";
                } else if (pertoResistenciaForte && !v1.verde) {
                    direcao = "VENDA";
                    estrategia = "Retracao Res. M1";
                }
            }
            if (direcao.equals("AGUARDAR") && forcarManual) {
                if (v1.verde && v2.verde && !pertoResistenciaForte && !volatilidadeAlta) {
                    direcao = "COMPRA";
                    estrategia = "Continuidade M1";
                } else if (!v1.verde && !v2.verde && !pertoSuporteForte && !volatilidadeAlta) {
                    direcao = "VENDA";
                    estrategia = "Continuidade M1";
                }
            }
        } else {
            // M5: Retracao S/R ate 2m30s (150s) do termino OU Fluxo de velas separado
            if (segsRestantesM5 <= 150 && segsRestantesM5 >= 20) {
                if (pertoSuporteForte && v1.verde) {
                    direcao = "COMPRA";
                    estrategia = "Retracao S/R M5";
                } else if (pertoResistenciaForte && !v1.verde) {
                    direcao = "VENDA";
                    estrategia = "Retracao S/R M5";
                }
            }
            if (direcao.equals("AGUARDAR") && !pertoSuporteForte && !pertoResistenciaForte) {
                if (v1.verde && v2.verde && v3.verde && tendenciaAlta && !volatilidadeAlta) {
                    direcao = "COMPRA";
                    estrategia = "Fluxo Vela M5";
                } else if (!v1.verde && !v2.verde && !v3.verde && tendenciaBaixa && !volatilidadeAlta) {
                    direcao = "VENDA";
                    estrategia = "Fluxo Vela M5";
                }
            }
        }

        txtPattern.setText(estrategia);
        txtQuality.setText(qualidade);
        txtQuality.setTextColor(Color.parseColor(qualidade.equals("Alta") ? "#00E676" : "#FFD54F"));

        if (!direcao.equals("AGUARDAR") && (forca >= 75 || forcarManual)) {
            if (forcarManual && !GEMINI_API_KEY.isEmpty()) {
                consultarGeminiComConfirmacao(bmp, direcao, estrategia, forca, preAlerta);
                return;
            }
            bmp.recycle();
            aplicarSinalNaTela(direcao, estrategia, forca, preAlerta);
        } else {
            bmp.recycle();
            atualizarVisor("AGUARDANDO", "Sem gatilho limpo (" + trendStr + ")", "#FFFFFF", "#0F1C24", forca);
        }
    }

    private void aplicarSinalNaTela(String direcao, String estrategia, int forca, boolean preAlerta) {
        if (preAlerta) {
            int falta = 60 - (int) ((System.currentTimeMillis() / 1000L) % 60);
            atualizarVisor("PREPARE " + direcao, estrategia + " - Entre em " + falta + "s", "#FFD54F", "#2B220A", forca);
            return;
        }
        ultimaDirecaoSinal = direcao;
        sinalTravado = true;
        int exp = getExpiracaoSegundos();
        timestampFimOperacao = System.currentTimeMillis() + (exp * 1000L);

        Bitmap bmpEntrada = capturarTela();
        if (bmpEntrada != null) {
            precoEntradaY = medirPrecoAtualY(bmpEntrada);
            bmpEntrada.recycle();
        }

        String corTexto = direcao.equals("COMPRA") ? "#00E676" : "#FF5252";
        String corFundo = direcao.equals("COMPRA") ? "#0B291B" : "#2C1115";
        atualizarVisor(direcao + " AGORA", estrategia + " | Forca " + forca + "%", corTexto, corFundo, forca);
    }

    private void consultarGeminiComConfirmacao(Bitmap bmp, String direcaoLocal, String estrategia, int forca, boolean preAlerta) {
        analisandoAgora = true;
        atualizarVisor("ANALISANDO IA...", "Confirmando " + direcaoLocal + " na nuvem...", "#40C4FF", "#0E2230", forca);

        Bitmap reduzido = Bitmap.createScaledBitmap(bmp, Math.min(640, bmp.getWidth()), Math.min(360, bmp.getHeight()), true);
        bmp.recycle();

        iaExecutor.execute(() -> {
            String dirFinal = direcaoLocal;
            try {
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                reduzido.compress(Bitmap.CompressFormat.JPEG, 70, baos);
                String b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);

                String prompt = "Analise este grafico de opcoes binarias no timeframe " + timeframeAtual
                        + ". Sinal local sugerido: " + direcaoLocal + " (" + estrategia + "). "
                        + "Responda APENAS no formato DIRECAO|ESTRATEGIA onde DIRECAO seja COMPRA, VENDA ou AGUARDAR.";

                JSONObject inlineData = new JSONObject();
                inlineData.put("mime_type", "image/jpeg");
                inlineData.put("data", b64);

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
                    JSONObject resp = new JSONObject(sb.toString());
                    String txt = resp.getJSONArray("candidates").getJSONObject(0)
                            .getJSONObject("content").getJSONArray("parts").getJSONObject(0)
                            .getString("text").trim().toUpperCase(Locale.ROOT);
                    String[] p = txt.split(Pattern.quote("|"));
                    if (p[0].contains("COMPRA")) dirFinal = "COMPRA";
                    else if (p[0].contains("VENDA")) dirFinal = "VENDA";
                }
            } catch (Exception ignored) {
            } finally {
                reduzido.recycle();
            }

            final String resultado = dirFinal;
            handler.post(() -> {
                analisandoAgora = false;
                aplicarSinalNaTela(resultado, estrategia, forca, preAlerta);
            });
        });
    }

    private void atualizarVisor(String titulo, String subtitulo, String corTitulo, String corFundo, int forca) {
        txtPrincipal.setText(titulo);
        txtPrincipal.setTextColor(Color.parseColor(corTitulo));
        txtSub.setText(subtitulo);
        visorBox.setBackground(criarCard(corFundo, corTitulo, 14));
        txtForcaPct.setText(forca + "%");
        barraForca.setProgress(forca);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        handler.removeCallbacks(tarefaRelogio);
        handler.removeCallbacks(tarefaAutoScan);
        limparCaptura();
        if (rootView != null && windowManager != null) {
            windowManager.removeView(rootView);
        }
        iaExecutor.shutdownNow();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
