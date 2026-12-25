package com.scanner.velas;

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

    private static final String CHANNEL_ID = "kestrel_scanner_v19_po";
    private static final String GEMINI_API_KEY = "AQ.Ab8RN6K5ITwk_JZPgN4HdzU9qyALGMRKH-6eBMONKM_irkdP0g";

    private WindowManager windowManager;
    private LinearLayout rootView;
    private LinearLayout visorBox;

    private TextView txtWins, txtLosses;
    private TextView txtRelogio, txtStatusMercado;
    private TextView txtPrincipal, txtSub, txtForcaPct;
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

    private String timeframeAtual = "10s";
    private int expiracaoSegundos = 10;

    private int wins = 0;
    private int losses = 0;

    private String direcaoOperacao = "";
    private float precoEntradaY = -1f;
    private int corVelaEntrada = 0;
    private long fimOperacaoMillis = 0;
    private long fimCooldownMillis = 0;
    private long ultimaChamadaIAMillis = 0;
    private String ultimoErroCaptura = "";

    private static class VelaInfo {
        int cor; // 1 = verde, -1 = vermelha, 0 = neutra
        int topo;
        int fundo;
        int corpoTopo;
        int corpoFundo;
        int alturaCorpo;
        int pavioSup;
        int pavioInf;
        int centroY;
    }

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
            int resultCode = intent.getIntExtra("RESULT_CODE", intent.getIntExtra("resultCode", -1));
            Intent data = intent.getParcelableExtra("DATA_INTENT");
            if (data == null) {
                data = intent.getParcelableExtra("data");
            }
            if (resultCode == android.app.Activity.RESULT_OK && data != null) {
                try {
                    MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
                    if (mpm != null) {
                        mediaProjection = mpm.getMediaProjection(resultCode, data);
                        configurarCapturaClassica();
                    }
                } catch (Exception e) {
                    ultimoErroCaptura = "Erro MP: " + e.getMessage();
                }
            }
        }

        handler.removeCallbacks(tarefaAutoScan);
        if (escaneandoAuto) {
            handler.postDelayed(tarefaAutoScan, 800);
        }

        return START_STICKY;
    }

    private void iniciarNotificacao() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    "Kestrel Scanner Pocket Option",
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
                .setContentTitle("Kestrel Scanner IA Ativo")
                .setContentText("Analisando Pocket Option em tempo real")
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .build();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(1, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(1, notif);
        }
    }

    @SuppressWarnings("deprecation")
    private void configurarCapturaClassica() {
        try {
            if (mediaProjection == null) return;

            DisplayMetrics metrics = new DisplayMetrics();
            WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
            if (wm != null && wm.getDefaultDisplay() != null) {
                wm.getDefaultDisplay().getRealMetrics(metrics);
            } else {
                metrics = getResources().getDisplayMetrics();
            }

            screenWidth = metrics.widthPixels;
            screenHeight = metrics.heightPixels;
            screenDensity = metrics.densityDpi;

            if (screenWidth <= 0 || screenHeight <= 0) {
                screenWidth = 1080;
                screenHeight = 2400;
                screenDensity = 420;
            }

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
                imageReader = null;
            }
            if (virtualDisplay != null) {
                virtualDisplay.release();
                virtualDisplay = null;
            }

            imageReader = ImageReader.newInstance(screenWidth, screenHeight, PixelFormat.RGBA_8888, 2);
            virtualDisplay = mediaProjection.createVirtualDisplay(
                    "PocketScannerDisplay",
                    screenWidth,
                    screenHeight,
                    screenDensity,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    imageReader.getSurface(),
                    null,
                    handler
            );
            ultimoErroCaptura = "";
        } catch (Exception e) {
            ultimoErroCaptura = "Erro Cap: " + e.getClass().getSimpleName();
        }
    }

    private Bitmap capturarFrameAtual() {
        if (imageReader == null) {
            if (mediaProjection != null) {
                configurarCapturaClassica();
            }
            return null;
        }
        Image image = null;
        try {
            image = imageReader.acquireLatestImage();
            if (image == null) return null;

            Image.Plane[] planes = image.getPlanes();
            ByteBuffer buffer = planes[0].getBuffer();
            int pixelStride = planes[0].getPixelStride();
            int rowStride = planes[0].getRowStride();
            int rowPadding = rowStride - pixelStride * screenWidth;

            Bitmap bmpFull = Bitmap.createBitmap(
                    screenWidth + rowPadding / pixelStride,
                    screenHeight,
                    Bitmap.Config.ARGB_8888
            );
            bmpFull.copyPixelsFromBuffer(buffer);
            Bitmap cropped = Bitmap.createBitmap(bmpFull, 0, 0, screenWidth, screenHeight);
            bmpFull.recycle();
            return cropped;
        } catch (Exception e) {
            ultimoErroCaptura = "Frame: " + e.getClass().getSimpleName();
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
        rootView = new LinearLayout(this);
        rootView.setOrientation(LinearLayout.VERTICAL);

        int larguraPainel = 750;

        // 1. CARD SUPERIOR: PLACAR + AUTO/MANU + +WIN / +LOSS / ZERA
        LinearLayout cardPlacar = new LinearLayout(this);
        cardPlacar.setOrientation(LinearLayout.HORIZONTAL);
        cardPlacar.setGravity(Gravity.CENTER_VERTICAL);
        cardPlacar.setBackground(criarCard("#0B1318", "#1E3A47", 18));
        cardPlacar.setPadding(12, 10, 12, 10);

        txtWins = new TextView(this);
        txtWins.setText("WIN: 0");
        txtWins.setTextColor(Color.parseColor("#00E676"));
        txtWins.setTextSize(11);
        txtWins.setTypeface(null, Typeface.BOLD);

        txtLosses = new TextView(this);
        txtLosses.setText("  LOSS: 0");
        txtLosses.setTextColor(Color.parseColor("#FF5252"));
        txtLosses.setTextSize(11);
        txtLosses.setTypeface(null, Typeface.BOLD);

        LinearLayout placarTextos = new LinearLayout(this);
        placarTextos.setOrientation(LinearLayout.HORIZONTAL);
        placarTextos.addView(txtWins);
        placarTextos.addView(txtLosses);
        cardPlacar.addView(placarTextos, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        btnPlacarModo = criarBotaoMini("AUTO", "#004D40", "#00E676");
        btnPlacarModo.setOnClickListener(v -> {
            placarAuto = !placarAuto;
            placarAutomatico = placarAuto;
            btnPlacarModo.setText(placarAuto ? "AUTO" : "MANU");
            btnPlacarModo.setBackground(criarCard(placarAuto ? "#004D40" : "#37474F",
                    placarAuto ? "#00E676" : "#90A4AE", 10));
        });

        Button btnAddWin = criarBotaoMini("+WIN", "#102A22", "#00E676");
        btnAddWin.setOnClickListener(v -> {
            wins++;
            atualizarPlacarUI();
        });

        Button btnAddLoss = criarBotaoMini("+LOSS", "#2C1418", "#FF5252");
        btnAddLoss.setOnClickListener(v -> {
            losses++;
            atualizarPlacarUI();
        });

        Button btnZerar = criarBotaoMini("ZERA", "#1B2832", "#B0BEC5");
        btnZerar.setOnClickListener(v -> {
            wins = 0;
            losses = 0;
            atualizarPlacarUI();
            Toast.makeText(this, "Placar zerado", Toast.LENGTH_SHORT).show();
        });

        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(78, 44);
        mp.setMargins(4, 0, 0, 0);
        cardPlacar.addView(btnPlacarModo, mp);
        cardPlacar.addView(btnAddWin, mp);
        cardPlacar.addView(btnAddLoss, mp);
        cardPlacar.addView(btnZerar, mp);

        LinearLayout.LayoutParams topLp = new LinearLayout.LayoutParams(larguraPainel, LinearLayout.LayoutParams.WRAP_CONTENT);
        topLp.setMargins(0, 0, 0, 8);
        rootView.addView(cardPlacar, topLp);

        // 2. PAINEL PRINCIPAL
        LinearLayout painel = new LinearLayout(this);
        painel.setOrientation(LinearLayout.VERTICAL);
        painel.setBackground(criarCard("#0B1318", "#1E3A47", 20));
        painel.setPadding(16, 14, 16, 14);
        painel.setLayoutParams(new LinearLayout.LayoutParams(larguraPainel, LinearLayout.LayoutParams.WRAP_CONTENT));

        // TOPO: TITULO + MERCADO + BOTAO X
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView titulo = new TextView(this);
        titulo.setText("KESTREL POCKET IA");
        titulo.setTextColor(Color.WHITE);
        titulo.setTextSize(12);
        titulo.setTypeface(null, Typeface.BOLD);
        header.addView(titulo, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        btnMercado = new Button(this);
        btnMercado.setText("OTC");
        btnMercado.setTextColor(Color.parseColor("#80D8FF"));
        btnMercado.setTextSize(10);
        btnMercado.setTypeface(null, Typeface.BOLD);
        btnMercado.setPadding(10, 0, 10, 0);
        btnMercado.setBackground(criarCard("#122633", "#29B6F6", 12));
        btnMercado.setOnClickListener(v -> {
            mercadoAberto = !mercadoAberto;
            btnMercado.setText(mercadoAberto ? "ABERTO" : "OTC");
            btnMercado.setTextColor(Color.parseColor(mercadoAberto ? "#FFD54F" : "#80D8FF"));
            btnMercado.setBackground(criarCard(mercadoAberto ? "#332900" : "#122633",
                    mercadoAberto ? "#FFD54F" : "#29B6F6", 12));
            atualizarExpiracaoConformeMercado();
        });
        LinearLayout.LayoutParams mercLp = new LinearLayout.LayoutParams(110, 44);
        mercLp.setMargins(0, 0, 8, 0);
        header.addView(btnMercado, mercLp);

        Button btnFechar = new Button(this);
        btnFechar.setText("X");
        btnFechar.setTextColor(Color.WHITE);
        btnFechar.setTextSize(12);
        btnFechar.setTypeface(null, Typeface.BOLD);
        btnFechar.setPadding(0, 0, 0, 0);
        btnFechar.setBackground(criarCard("#B71C1C", "#FF5252", 12));
        btnFechar.setOnClickListener(v -> stopSelf());
        header.addView(btnFechar, new LinearLayout.LayoutParams(48, 44));

        painel.addView(header);

        // BARRA DE STATUS DO MODO
        txtStatusMercado = new TextView(this);
        txtStatusMercado.setText("MODO: 10s OTC  |  EXPIRACAO: 10s  |  POCKET OPTION");
        txtStatusMercado.setTextColor(Color.parseColor("#4DD0E1"));
        txtStatusMercado.setTextSize(10);
        txtStatusMercado.setTypeface(null, Typeface.BOLD);
        txtStatusMercado.setBackground(criarCard("#101D26", "#1F3B4D", 10));
        txtStatusMercado.setPadding(12, 8, 12, 8);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        stLp.setMargins(0, 10, 0, 10);
        painel.addView(txtStatusMercado, stLp);

        // VISOR CENTRAL DE SINAL
        visorBox = new LinearLayout(this);
        visorBox.setOrientation(LinearLayout.VERTICAL);
        visorBox.setGravity(Gravity.CENTER);
        visorBox.setBackground(criarCard("#101A22", "#223845", 16));
        visorBox.setPadding(14, 16, 14, 16);

        txtPrincipal = new TextView(this);
        txtPrincipal.setText("ESCANEANDO...");
        txtPrincipal.setTextColor(Color.WHITE);
        txtPrincipal.setTextSize(21);
        txtPrincipal.setTypeface(null, Typeface.BOLD);
        txtPrincipal.setGravity(Gravity.CENTER);

        txtSub = new TextView(this);
        txtSub.setText("Lendo velas da Pocket Option...");
        txtSub.setTextColor(Color.parseColor("#B0BEC5"));
        txtSub.setTextSize(11);
        txtSub.setGravity(Gravity.CENTER);
        txtSub.setPadding(0, 6, 0, 0);

        visorBox.addView(txtPrincipal);
        visorBox.addView(txtSub);
        painel.addView(visorBox);

        // FORCA DA VELA
        LinearLayout rowForca = new LinearLayout(this);
        rowForca.setOrientation(LinearLayout.HORIZONTAL);
        rowForca.setPadding(2, 12, 2, 4);

        TextView lblForca = new TextView(this);
        lblForca.setText("Forca da vela / sinal");
        lblForca.setTextColor(Color.parseColor("#90A4AE"));
        lblForca.setTextSize(10);

        txtForcaPct = new TextView(this);
        txtForcaPct.setText("0%");
        txtForcaPct.setTextColor(Color.parseColor("#00E5FF"));
        txtForcaPct.setTextSize(11);
        txtForcaPct.setTypeface(null, Typeface.BOLD);
        txtForcaPct.setGravity(Gravity.END);

        rowForca.addView(lblForca, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        rowForca.addView(txtForcaPct);
        painel.addView(rowForca);

        barraForca = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        barraForca.setMax(100);
        barraForca.setProgress(0);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 12);
        barLp.setMargins(0, 2, 0, 10);
        painel.addView(barraForca, barLp);

        // RELOGIO EM DESTAQUE ABAIXO DA BARRA DE FORCA
        LinearLayout boxRelogio = new LinearLayout(this);
        boxRelogio.setOrientation(LinearLayout.HORIZONTAL);
        boxRelogio.setGravity(Gravity.CENTER_VERTICAL);
        boxRelogio.setBackground(criarCard("#0D1C26", "#00ACC1", 12));
        boxRelogio.setPadding(12, 8, 12, 8);

        txtRelogio = new TextView(this);
        txtRelogio.setText("RELOGIO: 00:00:00");
        txtRelogio.setTextColor(Color.parseColor("#00E5FF"));
        txtRelogio.setTextSize(12);
        txtRelogio.setTypeface(null, Typeface.BOLD);

        TextView txtRegraInfo = new TextView(this);
        txtRegraInfo.setText("Pocket IA  Alta Precisao");
        txtRegraInfo.setTextColor(Color.parseColor("#90A4AE"));
        txtRegraInfo.setTextSize(10);
        txtRegraInfo.setGravity(Gravity.END);

        boxRelogio.addView(txtRelogio, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        boxRelogio.addView(txtRegraInfo);
        LinearLayout.LayoutParams relLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        relLp.setMargins(0, 0, 0, 10);
        painel.addView(boxRelogio, relLp);

        // 4 CARDS HORIZONTAIS DE DIAGNOSTICO
        LinearLayout gridDiag = new LinearLayout(this);
        gridDiag.setOrientation(LinearLayout.HORIZONTAL);

        txtTrend = criarCardDiagnostico(gridDiag, "Tendencia", "Analisando");
        txtLastCandle = criarCardDiagnostico(gridDiag, "Vela Atual", "--");
        txtPattern = criarCardDiagnostico(gridDiag, "Estrategia", "Aguardando");
        txtQuality = criarCardDiagnostico(gridDiag, "Qualidade", "--");

        LinearLayout.LayoutParams diagLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        diagLp.setMargins(0, 0, 0, 10);
        painel.addView(gridDiag, diagLp);

        // BARRA DE CONTROLES INFERIOR
        LinearLayout rowControles = new LinearLayout(this);
        rowControles.setOrientation(LinearLayout.HORIZONTAL);

        btnScan = new Button(this);
        btnScan.setText("ESCANEAR");
        btnScan.setTextColor(Color.BLACK);
        btnScan.setTextSize(10);
        btnScan.setTypeface(null, Typeface.BOLD);
        btnScan.setPadding(4, 0, 4, 0);
        btnScan.setBackground(criarCard("#00E5FF", "#80D8FF", 12));
        btnScan.setOnClickListener(v -> executarScanManual());

        btnAuto = new Button(this);
        btnAuto.setText("AUTO: ON");
        btnAuto.setTextColor(Color.parseColor("#00E676"));
        btnAuto.setTextSize(10);
        btnAuto.setTypeface(null, Typeface.BOLD);
        btnAuto.setPadding(4, 0, 4, 0);
        btnAuto.setBackground(criarCard("#003D33", "#00E676", 12));
        btnAuto.setOnClickListener(v -> {
            escaneandoAuto = !escaneandoAuto;
            btnAuto.setText(escaneandoAuto ? "AUTO: ON" : "AUTO: OFF");
            btnAuto.setTextColor(Color.parseColor(escaneandoAuto ? "#00E676" : "#B0BEC5"));
            btnAuto.setBackground(criarCard(escaneandoAuto ? "#003D33" : "#1B2832",
                    escaneandoAuto ? "#00E676" : "#455A64", 12));
            handler.removeCallbacks(tarefaAutoScan);
            if (escaneandoAuto) {
                handler.post(tarefaAutoScan);
            }
        });

        btn10s = criarBotaoTempo("10s", true);
        btnM1 = criarBotaoTempo("M1", false);
        btnM5 = criarBotaoTempo("M5", false);

        btn10s.setOnClickListener(v -> selecionarTimeframe("10s"));
        btnM1.setOnClickListener(v -> selecionarTimeframe("M1"));
        btnM5.setOnClickListener(v -> selecionarTimeframe("M5"));

        LinearLayout.LayoutParams lpScan = new LinearLayout.LayoutParams(0, 52, 1.35f);
        lpScan.setMargins(0, 0, 5, 0);
        LinearLayout.LayoutParams lpAuto = new LinearLayout.LayoutParams(0, 52, 1.35f);
        lpAuto.setMargins(0, 0, 5, 0);
        LinearLayout.LayoutParams lpTf = new LinearLayout.LayoutParams(0, 52, 0.85f);
        lpTf.setMargins(3, 0, 0, 0);

        rowControles.addView(btnScan, lpScan);
        rowControles.addView(btnAuto, lpAuto);
        rowControles.addView(btn10s, lpTf);
        rowControles.addView(btnM1, lpTf);
        rowControles.addView(btnM5, lpTf);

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
                PixelFormat.TRANSLUCENT
        );
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = 20;
        params.y = 140;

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
        painel.setOnTouchListener(dragListener);
        windowManager.addView(rootView, params);
    }

    private Button criarBotaoMini(String texto, String fundo, String corTexto) {
        Button b = new Button(this);
        b.setText(texto);
        b.setTextColor(Color.parseColor(corTexto));
        b.setTextSize(9);
        b.setTypeface(null, Typeface.BOLD);
        b.setPadding(2, 0, 2, 0);
        b.setBackground(criarCard(fundo, corTexto, 10));
        return b;
    }

    private TextView criarCardDiagnostico(LinearLayout pai, String titulo, String valorInicial) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(criarCard("#101A22", "#1E323E", 12));
        box.setPadding(8, 8, 8, 8);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(3, 0, 3, 0);
        box.setLayoutParams(lp);

        TextView lbl = new TextView(this);
        lbl.setText(titulo);
        lbl.setTextColor(Color.parseColor("#78909C"));
        lbl.setTextSize(9);

        TextView val = new TextView(this);
        val.setText(valorInicial);
        val.setTextColor(Color.WHITE);
        val.setTextSize(10);
        val.setTypeface(null, Typeface.BOLD);
        val.setSingleLine(true);

        box.addView(lbl);
        box.addView(val);
        pai.addView(box);
        return val;
    }

    private Button criarBotaoTempo(String texto, boolean ativo) {
        Button b = new Button(this);
        b.setText(texto);
        b.setTextSize(10);
        b.setTypeface(null, Typeface.BOLD);
        b.setPadding(0, 0, 0, 0);
        b.setTextColor(ativo ? Color.BLACK : Color.parseColor("#B0BEC5"));
        b.setBackground(criarCard(ativo ? "#00E676" : "#15222B", ativo ? "#00E676" : "#263B47", 12));
        return b;
    }

    private void selecionarTimeframe(String tf) {
        timeframeAtual = tf;
        sinalTravado = false;
        emPreAlerta = false;
        emCooldown = false;

        atualizarBotaoTempoVisual(btn10s, "10s".equals(tf));
        atualizarBotaoTempoVisual(btnM1, "M1".equals(tf));
        atualizarBotaoTempoVisual(btnM5, "M5".equals(tf));

        atualizarExpiracaoConformeMercado();
        analisarAgora(false);
    }

    private void atualizarExpiracaoConformeMercado() {
        if ("10s".equals(timeframeAtual)) {
            expiracaoSegundos = 10;
        } else if ("M1".equals(timeframeAtual)) {
            // Na Pocket Option, M1 no Mercado Aberto tem expiracao minima de 2 minutos (120s)
            expiracaoSegundos = mercadoAberto ? 120 : 60;
        } else {
            expiracaoSegundos = 300;
        }
        String tipoMerc = mercadoAberto ? "MERCADO ABERTO" : "OTC";
        txtStatusMercado.setText("MODO: " + timeframeAtual + " " + tipoMerc + "  |  EXP: " + expiracaoSegundos + "s  |  POCKET OPTION");
    }

    private void atualizarBotaoTempoVisual(Button b, boolean ativo) {
        b.setTextColor(ativo ? Color.BLACK : Color.parseColor("#B0BEC5"));
        b.setBackground(criarCard(ativo ? "#00E676" : "#15222B", ativo ? "#00E676" : "#263B47", 12));
    }

    private void atualizarPlacarUI() {
        txtWins.setText("WIN: " + wins);
        txtLosses.setText("  LOSS: " + losses);
    }

    private void iniciarRelogioEControle() {
        handler.post(new Runnable() {
            @Override
            public void run() {
                long agora = System.currentTimeMillis();
                String horaStr = new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date(agora));
                txtRelogio.setText("RELOGIO: " + horaStr);

                if (sinalTravado && fimOperacaoMillis > 0) {
                    long restante = (fimOperacaoMillis - agora) / 1000L;
                    if (restante > 0) {
                        txtSub.setText("Operacao ativa (" + direcaoOperacao + ")  Fecha em " + restante + "s");
                    } else {
                        verificarResultadoOperacaoPocket();
                        sinalTravado = false;
                        emCooldown = true;
                        fimCooldownMillis = agora + 4000L;
                        visorBox.setBackground(criarCard("#101A22", "#223845", 16));
                        txtPrincipal.setText("AGUARDANDO");
                        txtPrincipal.setTextColor(Color.WHITE);
                        txtSub.setText("Operacao finalizada  Preparando proxima leitura...");
                    }
                } else if (emCooldown && agora >= fimCooldownMillis) {
                    emCooldown = false;
                }

                handler.postDelayed(this, 500);
            }
        });
    }

    private final Runnable tarefaAutoScan = new Runnable() {
        @Override
        public void run() {
            if (escaneandoAuto) {
                if (!sinalTravado && !emCooldown) {
                    analisarAgora(false);
                }
                handler.postDelayed(this, 1000);
            }
        }
    };

    private void executarScanManual() {
        sinalTravado = false;
        emPreAlerta = false;
        emCooldown = false;
        visorBox.setBackground(criarCard("#102430", "#00E5FF", 16));
        txtPrincipal.setText("ANALISANDO...");
        txtPrincipal.setTextColor(Color.parseColor("#00E5FF"));
        txtSub.setText("Lendo velas da Pocket Option agora...");
        analisarAgora(true);
    }

    private void analisarAgora(boolean forcarManual) {
        Bitmap frame = capturarFrameAtual();
        if (frame == null) {
            visorBox.setBackground(criarCard("#261A0D", "#FF9800", 16));
            txtPrincipal.setText("SEM CAPTURA");
            txtPrincipal.setTextColor(Color.parseColor("#FFB74D"));
            String detalhe = ultimoErroCaptura.isEmpty()
                    ? "Feche o app e toque em Iniciar -> Iniciar agora"
                    : ultimoErroCaptura + "  Reabra o app";
            txtSub.setText(detalhe);
            return;
        }

        try {
            List<VelaInfo> velas = extrairVelasPocketOption(frame);
            if (velas.size() < 6) {
                txtSub.setText("Aguardando velas visiveis na Pocket Option (" + velas.size() + ")...");
                return;
            }

            VelaInfo atual = velas.get(velas.size() - 1);
            VelaInfo ant1 = velas.get(velas.size() - 2);
            VelaInfo ant2 = velas.get(velas.size() - 3);
            VelaInfo ant3 = velas.get(velas.size() - 4);

            // Calcula forca da vela atual (corpo em relacao ao tamanho total + comparacao com media)
            int alturaTotal = Math.max(4, atual.fundo - atual.topo);
            int forcaCorpo = Math.min(100, Math.max(15, (atual.alturaCorpo * 100) / alturaTotal));
            int verdes = 0, vermelhas = 0;
            int inicioTend = Math.max(0, velas.size() - 14);
            for (int i = inicioTend; i < velas.size(); i++) {
                if (velas.get(i).cor == 1) verdes++;
                else if (velas.get(i).cor == -1) vermelhas++;
            }

            int direcaoMacro = 0;
            String textoTendencia = "Lateral";
            if (verdes >= vermelhas + 3) {
                direcaoMacro = 1;
                textoTendencia = "Alta Forte";
            } else if (vermelhas >= verdes + 3) {
                direcaoMacro = -1;
                textoTendencia = "Baixa Forte";
            } else if (verdes > vermelhas) {
                direcaoMacro = 1;
                textoTendencia = "Alta Leve";
            } else if (vermelhas > verdes) {
                direcaoMacro = -1;
                textoTendencia = "Baixa Leve";
            }

            int forcaGeral = Math.min(98, Math.max(25, (forcaCorpo + Math.abs(verdes - vermelhas) * 6)));
            barraForca.setProgress(forcaGeral);
            txtForcaPct.setText(forcaGeral + "%");

            txtTrend.setText(textoTendencia);
            txtTrend.setTextColor(Color.parseColor(direcaoMacro == 1 ? "#00E676" : (direcaoMacro == -1 ? "#FF5252" : "#B0BEC5")));

            txtLastCandle.setText(atual.cor == 1 ? "Alta (" + forcaCorpo + "%)" : (atual.cor == -1 ? "Baixa (" + forcaCorpo + "%)" : "Doji"));
            txtLastCandle.setTextColor(Color.parseColor(atual.cor == 1 ? "#00E676" : (atual.cor == -1 ? "#FF5252" : "#FFD54F")));

            int seg = Integer.parseInt(new SimpleDateFormat("ss", Locale.getDefault()).format(new Date()));
            int min = Integer.parseInt(new SimpleDateFormat("mm", Locale.getDefault()).format(new Date()));

            String sinalDetectado = "";
            String estrategiaUsada = "Aguardando";
            String qualidade = "Baixa";
            boolean ehPreAlerta = false;
            int segundosParaEntrada = 0;

            // Zonas de Suporte e Resistencia fortes (leitura de ate 18 velas)
            int minSuporte = Integer.MAX_VALUE;
            int maxResistencia = Integer.MIN_VALUE;
            int inicioSR = Math.max(0, velas.size() - 18);
            for (int i = inicioSR; i < velas.size() - 1; i++) {
                if (velas.get(i).fundo > maxResistencia) maxResistencia = velas.get(i).fundo;
                if (velas.get(i).topo < minSuporte) minSuporte = velas.get(i).topo;
            }
            int amplitudeGrafico = Math.max(30, maxResistencia - minSuporte);
            int margemSR = Math.max(8, (int) (amplitudeGrafico * 0.08));

            int toquesRes = 0, toquesSup = 0;
            for (int i = inicioSR; i < velas.size() - 1; i++) {
                if (Math.abs(velas.get(i).topo - minSuporte) <= margemSR) toquesRes++;
                if (Math.abs(velas.get(i).fundo - maxResistencia) <= margemSR) toquesSup++;
            }

            if ("10s".equals(timeframeAtual)) {
                int resto10 = seg % 10;
                // Fluxo continuo de 3 velas alinhadas com a tendencia macro
                if (ant1.cor == 1 && ant2.cor == 1 && atual.cor == 1 && direcaoMacro == 1 && forcaGeral >= 65) {
                    if (resto10 >= 6 && resto10 <= 8 && !forcarManual) {
                        sinalDetectado = "COMPRA";
                        estrategiaUsada = "Fluxo 10s";
                        qualidade = "Alta";
                        ehPreAlerta = true;
                        segundosParaEntrada = 10 - resto10;
                    } else if (resto10 == 9 || resto10 == 0 || forcarManual) {
                        sinalDetectado = "COMPRA";
                        estrategiaUsada = "Fluxo 10s";
                        qualidade = "Alta";
                    }
                } else if (ant1.cor == -1 && ant2.cor == -1 && atual.cor == -1 && direcaoMacro == -1 && forcaGeral >= 65) {
                    if (resto10 >= 6 && resto10 <= 8 && !forcarManual) {
                        sinalDetectado = "VENDA";
                        estrategiaUsada = "Fluxo 10s";
                        qualidade = "Alta";
                        ehPreAlerta = true;
                        segundosParaEntrada = 10 - resto10;
                    } else if (resto10 == 9 || resto10 == 0 || forcarManual) {
                        sinalDetectado = "VENDA";
                        estrategiaUsada = "Fluxo 10s";
                        qualidade = "Alta";
                    }
                }
            } else if ("M1".equals(timeframeAtual)) {
                boolean tocouResForte = (toquesRes >= 2) && (atual.topo <= minSuporte + margemSR) && (atual.pavioSup > atual.alturaCorpo * 0.6);
                boolean tocouSupForte = (toquesSup >= 2) && (atual.fundo >= maxResistencia - margemSR) && (atual.pavioInf > atual.alturaCorpo * 0.6);

                // 1) Retracao nos primeiros 30s SOMENTE em Suporte ou Resistencia forte
                if (seg >= 5 && seg <= 30 && (tocouResForte || tocouSupForte)) {
                    if (tocouSupForte) {
                        sinalDetectado = "COMPRA";
                        estrategiaUsada = "Retracao S/R M1";
                        qualidade = "Alta";
                    } else {
                        sinalDetectado = "VENDA";
                        estrategiaUsada = "Retracao S/R M1";
                        qualidade = "Alta";
                    }
                }
                // 2) Continuidade limpa de fluxo sem alta volatilidade
                else {
                    boolean baixaVolatilidade = (atual.pavioSup < atual.alturaCorpo * 0.8) && (atual.pavioInf < atual.alturaCorpo * 0.8);
                    if (baixaVolatilidade && ant1.cor == 1 && ant2.cor == 1 && atual.cor == 1 && direcaoMacro == 1 && !tocouResForte) {
                        if (seg >= 52 && seg <= 57 && !forcarManual) {
                            sinalDetectado = "COMPRA";
                            estrategiaUsada = "Fluxo Limpo M1";
                            qualidade = "Alta";
                            ehPreAlerta = true;
                            segundosParaEntrada = 60 - seg;
                        } else if (seg >= 58 || seg <= 2 || forcarManual) {
                            sinalDetectado = "COMPRA";
                            estrategiaUsada = "Fluxo Limpo M1";
                            qualidade = "Alta";
                        }
                    } else if (baixaVolatilidade && ant1.cor == -1 && ant2.cor == -1 && atual.cor == -1 && direcaoMacro == -1 && !tocouSupForte) {
                        if (seg >= 52 && seg <= 57 && !forcarManual) {
                            sinalDetectado = "VENDA";
                            estrategiaUsada = "Fluxo Limpo M1";
                            qualidade = "Alta";
                            ehPreAlerta = true;
                            segundosParaEntrada = 60 - seg;
                        } else if (seg >= 58 || seg <= 2 || forcarManual) {
                            sinalDetectado = "VENDA";
                            estrategiaUsada = "Fluxo Limpo M1";
                            qualidade = "Alta";
                        }
                    }
                }
            } else if ("M5".equals(timeframeAtual)) {
                int segNoCicloM5 = (min % 5) * 60 + seg;
                int faltamM5 = 300 - segNoCicloM5;

                boolean tocouResForteM5 = (toquesRes >= 2) && (atual.topo <= minSuporte + margemSR) && (atual.pavioSup > atual.alturaCorpo * 0.65);
                boolean tocouSupForteM5 = (toquesSup >= 2) && (atual.fundo >= maxResistencia - margemSR) && (atual.pavioInf > atual.alturaCorpo * 0.65);

                // Estrategia A: Retracao M5 em S/R forte quando faltam ate 2m30s (150s)
                if (faltamM5 <= 150 && faltamM5 >= 20 && (tocouResForteM5 || tocouSupForteM5)) {
                    if (tocouSupForteM5) {
                        sinalDetectado = "COMPRA";
                        estrategiaUsada = "Retracao S/R M5";
                        qualidade = "Alta";
                    } else {
                        sinalDetectado = "VENDA";
                        estrategiaUsada = "Retracao S/R M5";
                        qualidade = "Alta";
                    }
                }
                // Estrategia B: Fluxo de vela M5 sem obstaculo de S/R
                else if (!tocouResForteM5 && !tocouSupForteM5 && forcaCorpo >= 55) {
                    if (ant1.cor == 1 && ant2.cor == 1 && atual.cor == 1 && direcaoMacro == 1) {
                        if (faltamM5 <= 8 && faltamM5 >= 3 && !forcarManual) {
                            sinalDetectado = "COMPRA";
                            estrategiaUsada = "Fluxo Vela M5";
                            qualidade = "Alta";
                            ehPreAlerta = true;
                            segundosParaEntrada = faltamM5;
                        } else if (faltamM5 <= 2 || segNoCicloM5 <= 5 || forcarManual) {
                            sinalDetectado = "COMPRA";
                            estrategiaUsada = "Fluxo Vela M5";
                            qualidade = "Alta";
                        }
                    } else if (ant1.cor == -1 && ant2.cor == -1 && atual.cor == -1 && direcaoMacro == -1) {
                        if (faltamM5 <= 8 && faltamM5 >= 3 && !forcarManual) {
                            sinalDetectado = "VENDA";
                            estrategiaUsada = "Fluxo Vela M5";
                            qualidade = "Alta";
                            ehPreAlerta = true;
                            segundosParaEntrada = faltamM5;
                        } else if (faltamM5 <= 2 || segNoCicloM5 <= 5 || forcarManual) {
                            sinalDetectado = "VENDA";
                            estrategiaUsada = "Fluxo Vela M5";
                            qualidade = "Alta";
                        }
                    }
                }
            }

            txtPattern.setText(estrategiaUsada);
            txtQuality.setText(qualidade);
            txtQuality.setTextColor(Color.parseColor("Alta".equals(qualidade) ? "#00E676" : "#B0BEC5"));

            if (!sinalDetectado.isEmpty()) {
                if (ehPreAlerta) {
                    emPreAlerta = true;
                    visorBox.setBackground(criarCard("#2E2300", "#FFD54F", 16));
                    txtPrincipal.setText("PREPARE " + sinalDetectado);
                    txtPrincipal.setTextColor(Color.parseColor("#FFD54F"));
                    txtSub.setText("Entre em 00:0" + segundosParaEntrada + "  " + estrategiaUsada + " (" + expiracaoSegundos + "s)");
                } else {
                    emPreAlerta = false;
                    confirmarEntrada(sinalDetectado, estrategiaUsada, atual, frame);
                }
            } else {
                emPreAlerta = false;
                visorBox.setBackground(criarCard("#101A22", "#223845", 16));
                txtPrincipal.setText("AGUARDANDO");
                txtPrincipal.setTextColor(Color.WHITE);
                String modoStr = mercadoAberto ? "Mercado Aberto" : "OTC";
                txtSub.setText("Monitorando " + timeframeAtual + " " + modoStr + "  Sem gatilho claro");
            }
        } finally {
            frame.recycle();
        }
    }

    private void confirmarEntrada(String direcao, String estrategia, VelaInfo velaAtual, Bitmap frame) {
        sinalTravado = true;
        direcaoOperacao = direcao;
        precoEntradaY = velaAtual.centroY;
        corVelaEntrada = velaAtual.cor;
        fimOperacaoMillis = System.currentTimeMillis() + (expiracaoSegundos * 1000L);

        boolean isCompra = "COMPRA".equals(direcao);
        visorBox.setBackground(criarCard(isCompra ? "#092B1C" : "#2E0D14", isCompra ? "#00E676" : "#FF5252", 16));
        txtPrincipal.setText(direcao + " AGORA");
        txtPrincipal.setTextColor(Color.parseColor(isCompra ? "#00E676" : "#FF5252"));
        txtSub.setText(estrategia + "  Exp: " + expiracaoSegundos + "s  " + (mercadoAberto ? "ABERTO" : "OTC"));

        // Consulta Gemini Cloud em segundo plano para reforco de leitura se disponivel
        long agora = System.currentTimeMillis();
        if (!GEMINI_API_KEY.isEmpty() && (agora - ultimaChamadaIAMillis > 12000L)) {
            ultimaChamadaIAMillis = agora;
            Bitmap copy = frame.copy(Bitmap.Config.ARGB_8888, false);
            iaExecutor.execute(() -> consultarGeminiPocket(copy, direcao, estrategia));
        }
    }

    private void consultarGeminiPocket(Bitmap bmp, String direcaoLocal, String estrategia) {
        try {
            Bitmap reduzido = Bitmap.createScaledBitmap(bmp, 480, (bmp.getHeight() * 480) / Math.max(1, bmp.getWidth()), true);
            bmp.recycle();
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            reduzido.compress(Bitmap.CompressFormat.JPEG, 65, baos);
            reduzido.recycle();
            String base64Img = android.util.Base64.encodeToString(baos.toByteArray(), android.util.Base64.NO_WRAP);

            String prompt = "Analise este grafico da Pocket Option em " + timeframeAtual + " (" + (mercadoAberto ? "Mercado Aberto" : "OTC") + "). " +
                    "Sinal detectado: " + direcaoLocal + " por " + estrategia + ". Responda apenas: CONFIRMA|motivo curto ou CAUTELA|motivo curto.";

            JSONObject partText = new JSONObject().put("text", prompt);
            JSONObject inlineData = new JSONObject().put("mime_type", "image/jpeg").put("data", base64Img);
            JSONObject partImg = new JSONObject().put("inline_data", inlineData);
            JSONArray parts = new JSONArray().put(partText).put(partImg);
            JSONObject content = new JSONObject().put("parts", parts);
            JSONObject body = new JSONObject().put("contents", new JSONArray().put(content));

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
                BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), "UTF-8"));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
                br.close();

                JSONObject resp = new JSONObject(sb.toString());
                String texto = resp.getJSONArray("candidates")
                        .getJSONObject(0)
                        .getJSONObject("content")
                        .getJSONArray("parts")
                        .getJSONObject(0)
                        .getString("text")
                        .trim();

                String[] partes = texto.split(Pattern.quote("|"));
                if (partes.length >= 2 && sinalTravado) {
                    String tag = partes[0].trim();
                    String motivo = partes[1].trim();
                    handler.post(() -> {
                        if (sinalTravado) {
                            txtSub.setText("IA " + tag + ": " + motivo);
                        }
                    });
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void verificarResultadoOperacaoPocket() {
        if (!placarAuto) return;
        Bitmap frame = capturarFrameAtual();
        if (frame == null) return;

        try {
            List<VelaInfo> velas = extrairVelasPocketOption(frame);
            if (velas.size() < 2) return;

            VelaInfo ultima = velas.get(velas.size() - 1);
            VelaInfo penultima = velas.get(velas.size() - 2);

            // Se a ultima vela acabou de nascer muito pequena, avalia a vela que acabou de fechar (penultima)
            VelaInfo velaAvaliada = (ultima.alturaCorpo < 6) ? penultima : ultima;

            boolean ganhou = false;
            if ("COMPRA".equals(direcaoOperacao)) {
                ganhou = (velaAvaliada.cor == 1) || (velaAvaliada.centroY < precoEntradaY - 3);
            } else if ("VENDA".equals(direcaoOperacao)) {
                ganhou = (velaAvaliada.cor == -1) || (velaAvaliada.centroY > precoEntradaY + 3);
            }

            if (ganhou) {
                wins++;
            } else {
                losses++;
            }
            atualizarPlacarUI();
        } finally {
            frame.recycle();
        }
    }

    private List<VelaInfo> extrairVelasPocketOption(Bitmap bmp) {
        List<VelaInfo> lista = new ArrayList<>();
        int w = bmp.getWidth();
        int h = bmp.getHeight();

        // Area das velas na Pocket Option (ignora topo com par/saldo e base com botoes Comprar/Vender)
        int xStart = (int) (w * 0.06);
        int xEnd = (int) (w * 0.84);
        int yStart = (int) (h * 0.22);
        int yEnd = (int) (h * 0.72);

        int[] pixels = new int[w * h];
        bmp.getPixels(pixels, 0, w, 0, 0, w, h);

        int stepX = Math.max(3, (xEnd - xStart) / 90);
        boolean emVela = false;
        int velaXInicio = 0;

        for (int x = xStart; x <= xEnd; x += stepX) {
            int verdesCol = 0;
            int vermelhosCol = 0;

            for (int y = yStart; y <= yEnd; y += 3) {
                // Ignora a area coberta pelo proprio painel flutuante (canto superior esquerdo)
                if (x < 780 && y < 780) continue;

                int c = pixels[y * w + x];
                int r = Color.red(c);
                int g = Color.green(c);
                int b = Color.blue(c);

                if (g > r + 28 && g > b + 20 && g > 85) {
                    verdesCol++;
                } else if (r > g + 28 && r > b + 20 && r > 95) {
                    vermelhosCol++;
                }
            }

            boolean temCorVela = (verdesCol + vermelhosCol) >= 3;
            if (temCorVela && !emVela) {
                emVela = true;
                velaXInicio = x;
            } else if ((!temCorVela || x + stepX > xEnd) && emVela) {
                emVela = false;
                int xCentro = (velaXInicio + x) / 2;
                VelaInfo v = analisarColunaVela(pixels, w, xCentro, yStart, yEnd);
                if (v != null) {
                    lista.add(v);
                }
            }
        }
        return lista;
    }

    private VelaInfo analisarColunaVela(int[] pixels, int w, int x, int yStart, int yEnd) {
        int topo = yEnd, fundo = yStart;
        int corpoTopo = yEnd, corpoFundo = yStart;
        int verdes = 0, vermelhos = 0;

        for (int y = yStart; y <= yEnd; y++) {
            if (x < 780 && y < 780) continue;
            int c = pixels[y * w + x];
            int r = Color.red(c);
            int g = Color.green(c);
            int b = Color.blue(c);

            boolean isVerde = (g > r + 28 && g > b + 20 && g > 85);
            boolean isVermelho = (r > g + 28 && r > b + 20 && r > 95);

            if (isVerde || isVermelho) {
                if (y < topo) topo = y;
                if (y > fundo) fundo = y;
                if (isVerde) verdes++;
                else vermelhos++;

                // Verifica largura horizontal para diferenciar corpo de pavio
                int cEsq = pixels[y * w + Math.max(0, x - 2)];
                int cDir = pixels[y * w + Math.min(w - 1, x + 2)];
                boolean largo = (Color.green(cEsq) > Color.red(cEsq) + 20 || Color.red(cEsq) > Color.green(cEsq) + 20)
                        && (Color.green(cDir) > Color.red(cDir) + 20 || Color.red(cDir) > Color.green(cDir) + 20);
                if (largo) {
                    if (y < corpoTopo) corpoTopo = y;
                    if (y > corpoFundo) corpoFundo = y;
                }
            }
        }

        if (fundo <= topo) return null;
        if (corpoFundo <= corpoTopo) {
            corpoTopo = topo;
            corpoFundo = fundo;
        }

        VelaInfo info = new VelaInfo();
        info.cor = verdes >= vermelhos ? 1 : -1;
        info.topo = topo;
        info.fundo = fundo;
        info.corpoTopo = corpoTopo;
        info.corpoFundo = corpoFundo;
        info.alturaCorpo = Math.max(2, corpoFundo - corpoTopo);
        info.pavioSup = Math.max(0, corpoTopo - topo);
        info.pavioInf = Math.max(0, fundo - corpoFundo);
        info.centroY = (corpoTopo + corpoFundo) / 2;
        return info;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        escaneandoAuto = false;
        handler.removeCallbacksAndMessages(null);
        iaExecutor.shutdownNow();
        if (rootView != null && windowManager != null) {
            windowManager.removeView(rootView);
        }
        if (virtualDisplay != null) virtualDisplay.release();
        if (imageReader != null) imageReader.close();
        if (mediaProjection != null) mediaProjection.stop();
    }
}
