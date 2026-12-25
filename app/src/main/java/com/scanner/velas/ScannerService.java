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

    private static final String CHANNEL_ID = "ScannerPocketChannelV20";
    private static final String GEMINI_API_KEY = "AQ.Ab8RN6K5ITwk_JZPgN4HdzU9qyALGMRKH-6eBMONKM_irkdP0g";

    private WindowManager windowManager;
    private LinearLayout rootView;
    private LinearLayout visorBox;

    private TextView txtWins, txtLosses;
    private TextView txtRelogio, txtModoInfo, txtExpiracaoInfo;
    private TextView txtPrincipal, txtSub, txtForcaPct;
    private TextView txtTrend, txtLastCandle, txtEstrategia, txtQuality;
    private Button btnAuto, btnScan, btn10s, btnM1, btnM5;
    private Button btnMercado, btnPlacarModo;
    private ProgressBar barraForca;

    private MediaProjection mediaProjection;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private HandlerThread captureThread;
    private Handler captureHandler;
    private int screenWidth, screenHeight, screenDensity;
    private String ultimoErroCaptura = "";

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
    private double yEntradaOperacao = -1;
    private long timestampFimOperacao = 0;
    private long timestampFimCooldown = 0;
    private long timestampInicioSinal = 0;

    private static class VelaInfo {
        int dir;
        int top;
        int bottom;
        int high;
        int low;
        int corpo;
        int pavioSup;
        int pavioInf;
    }

    private final Runnable tarefaRelogio = new Runnable() {
        @Override
        public void run() {
            long agora = System.currentTimeMillis();
            String horaStr = new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date(agora));
            if (txtRelogio != null) {
                txtRelogio.setText("RELOGIO: " + horaStr);
            }

            if (sinalTravado && timestampFimOperacao > 0) {
                long restante = (timestampFimOperacao - agora) / 1000L;
                if (restante > 0) {
                    if (txtSub != null) {
                        txtSub.setText("Operacao ativa | Fecha em " + restante + "s");
                    }
                } else {
                    sinalTravado = false;
                    verificarResultadoOperacao();
                    emCooldown = true;
                    timestampFimCooldown = agora + 3000L;
                }
            } else if (emCooldown) {
                if (agora >= timestampFimCooldown) {
                    emCooldown = false;
                    resetarVisorAguardando("Pronto - monitorando velas...");
                }
            }

            handler.postDelayed(this, 1000L);
        }
    };

    private final Runnable tarefaAutoScan = new Runnable() {
        @Override
        public void run() {
            if (escaneandoAuto && !sinalTravado && !emCooldown) {
                executarAnaliseCompleta(false);
            }
            handler.postDelayed(this, 1000L);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        DisplayMetrics metrics = new DisplayMetrics();
        if (windowManager != null) {
            windowManager.getDefaultDisplay().getRealMetrics(metrics);
        } else {
            metrics = getResources().getDisplayMetrics();
        }
        screenWidth = Math.max(metrics.widthPixels, 720);
        screenHeight = Math.max(metrics.heightPixels, 1280);
        screenDensity = Math.max(metrics.densityDpi, 160);

        captureThread = new HandlerThread("KestrelCaptureThread");
        captureThread.start();
        captureHandler = new Handler(captureThread.getLooper());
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
            handler.removeCallbacks(tarefaRelogio);
            handler.post(tarefaRelogio);
            handler.removeCallbacks(tarefaAutoScan);
            handler.postDelayed(tarefaAutoScan, 1200L);
        }

        if (intent != null && mediaProjection == null) {
            int resultCode = intent.getIntExtra("RESULT_CODE",
                    intent.getIntExtra("resultCode", intent.getIntExtra("code", -1)));
            Intent data = intent.getParcelableExtra("DATA");
            if (data == null) data = intent.getParcelableExtra("DATA_INTENT");
            if (data == null) data = intent.getParcelableExtra("data");
            if (data == null) data = intent.getParcelableExtra("intent");

            if (resultCode == android.app.Activity.RESULT_OK && data != null) {
                try {
                    MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
                    if (mpm != null) {
                        mediaProjection = mpm.getMediaProjection(resultCode, data);
                        configurarCaptura();
                    } else {
                        ultimoErroCaptura = "Servico MediaProjection indisponivel";
                    }
                } catch (Exception e) {
                    ultimoErroCaptura = "Erro Projection: " + e.getMessage();
                }
            } else {
                ultimoErroCaptura = "Intent sem permissao (code=" + resultCode + ")";
            }
        }
        return START_STICKY;
    }

    private void iniciarNotificacao() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "Kestrel Pocket IA", NotificationManager.IMPORTANCE_LOW);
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
        if (mediaProjection == null) return;
        try {
            if (virtualDisplay != null) {
                virtualDisplay.release();
                virtualDisplay = null;
            }
            if (imageReader != null) {
                imageReader.close();
                imageReader = null;
            }

            mediaProjection.registerCallback(new MediaProjection.Callback() {
                @Override
                public void onStop() {
                    super.onStop();
                    ultimoErroCaptura = "Captura encerrada pelo sistema";
                }
            }, captureHandler);

            imageReader = ImageReader.newInstance(screenWidth, screenHeight, PixelFormat.RGBA_8888, 2);
            virtualDisplay = mediaProjection.createVirtualDisplay(
                    "KestrelPocketCapture",
                    screenWidth,
                    screenHeight,
                    screenDensity,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    imageReader.getSurface(),
                    null,
                    captureHandler
            );
            ultimoErroCaptura = "";
        } catch (Exception e) {
            ultimoErroCaptura = "Falha VirtualDisplay: " + e.getMessage();
        }
    }

    private Bitmap capturarTela() {
        if (imageReader == null) {
            if (mediaProjection != null) {
                configurarCaptura();
            }
            if (imageReader == null) return null;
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

            Bitmap bitmap = Bitmap.createBitmap(
                    screenWidth + rowPadding / pixelStride,
                    screenHeight,
                    Bitmap.Config.ARGB_8888
            );
            bitmap.copyPixelsFromBuffer(buffer);
            Bitmap cropped = Bitmap.createBitmap(bitmap, 0, 0, screenWidth, screenHeight);
            bitmap.recycle();
            return cropped;
        } catch (Exception e) {
            ultimoErroCaptura = "Erro leitura frame: " + e.getMessage();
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
        if (corBorda != null) {
            gd.setStroke(2, Color.parseColor(corBorda));
        }
        return gd;
    }

    private void iniciarJanelaFlutuante() {
        int larguraPainel = 780;

        rootView = new LinearLayout(this);
        rootView.setOrientation(LinearLayout.VERTICAL);

        // 1. CARD PLACAR SUPERIOR
        LinearLayout cardPlacar = new LinearLayout(this);
        cardPlacar.setOrientation(LinearLayout.HORIZONTAL);
        cardPlacar.setGravity(Gravity.CENTER_VERTICAL);
        cardPlacar.setBackground(criarCard("#0A1318", "#1E3542", 18));
        cardPlacar.setPadding(16, 12, 16, 12);
        LinearLayout.LayoutParams lpPlacar = new LinearLayout.LayoutParams(larguraPainel, LinearLayout.LayoutParams.WRAP_CONTENT);
        lpPlacar.setMargins(0, 0, 0, 8);
        cardPlacar.setLayoutParams(lpPlacar);

        txtWins = new TextView(this);
        txtWins.setText("WIN: 0");
        txtWins.setTextColor(Color.parseColor("#00E676"));
        txtWins.setTextSize(14);
        txtWins.setTypeface(null, Typeface.BOLD);

        txtLosses = new TextView(this);
        txtLosses.setText("LOSS: 0");
        txtLosses.setTextColor(Color.parseColor("#FF5252"));
        txtLosses.setTextSize(14);
        txtLosses.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams lpLoss = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lpLoss.setMargins(14, 0, 8, 0);
        txtLosses.setLayoutParams(lpLoss);

        btnPlacarModo = criarBotaoPlacar("AUTO", "#152834", "#00E5FF", 95);
        btnPlacarModo.setOnClickListener(v -> {
            placarAuto = !placarAuto;
            placarAutomatico = placarAuto;
            btnPlacarModo.setText(placarAuto ? "AUTO" : "MANUAL");
            btnPlacarModo.setTextColor(Color.parseColor(placarAuto ? "#00E5FF" : "#FFD54F"));
        });

        Button btnAddWin = criarBotaoPlacar("+WIN", "#0F2B1D", "#00E676", 88);
        btnAddWin.setOnClickListener(v -> {
            wins++;
            atualizarPlacar();
        });

        Button btnAddLoss = criarBotaoPlacar("+LOSS", "#2E1216", "#FF5252", 95);
        btnAddLoss.setOnClickListener(v -> {
            losses++;
            atualizarPlacar();
        });

        Button btnZerar = criarBotaoPlacar("ZERAR", "#1B2830", "#CFD8DC", 95);
        btnZerar.setOnClickListener(v -> {
            wins = 0;
            losses = 0;
            atualizarPlacar();
        });

        cardPlacar.addView(txtWins);
        cardPlacar.addView(txtLosses);
        cardPlacar.addView(btnPlacarModo);
        cardPlacar.addView(btnAddWin);
        cardPlacar.addView(btnAddLoss);
        cardPlacar.addView(btnZerar);
        rootView.addView(cardPlacar);

        // 2. PAINEL PRINCIPAL
        LinearLayout painel = new LinearLayout(this);
        painel.setOrientation(LinearLayout.VERTICAL);
        painel.setBackground(criarCard("#0B141A", "#1C313D", 22));
        painel.setPadding(18, 14, 18, 16);
        painel.setLayoutParams(new LinearLayout.LayoutParams(larguraPainel, LinearLayout.LayoutParams.WRAP_CONTENT));

        // TOPO: MARCA + MERCADO + FECHAR (X)
        LinearLayout topo = new LinearLayout(this);
        topo.setOrientation(LinearLayout.HORIZONTAL);
        topo.setGravity(Gravity.CENTER_VERTICAL);

        TextView marca = new TextView(this);
        marca.setText("KESTREL POCKET IA");
        marca.setTextColor(Color.parseColor("#E0F7FA"));
        marca.setTextSize(13);
        marca.setTypeface(null, Typeface.BOLD);
        marca.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        btnMercado = new Button(this);
        btnMercado.setText("OTC");
        btnMercado.setTextColor(Color.parseColor("#00E5FF"));
        btnMercado.setTextSize(11);
        btnMercado.setTypeface(null, Typeface.BOLD);
        btnMercado.setPadding(12, 0, 12, 0);
        btnMercado.setBackground(criarCard("#122633", "#00B0FF", 12));
        LinearLayout.LayoutParams lpMerc = new LinearLayout.LayoutParams(125, 44);
        lpMerc.setMargins(0, 0, 10, 0);
        btnMercado.setLayoutParams(lpMerc);
        btnMercado.setOnClickListener(v -> alternarMercado());

        Button btnFechar = new Button(this);
        btnFechar.setText("X");
        btnFechar.setTextColor(Color.WHITE);
        btnFechar.setTextSize(13);
        btnFechar.setTypeface(null, Typeface.BOLD);
        btnFechar.setPadding(0, 0, 0, 0);
        btnFechar.setBackground(criarCard("#B71C1C", "#FF5252", 12));
        btnFechar.setLayoutParams(new LinearLayout.LayoutParams(54, 44));
        btnFechar.setOnClickListener(v -> stopSelf());

        topo.addView(marca);
        topo.addView(btnMercado);
        topo.addView(btnFechar);
        painel.addView(topo);

        // FAIXA STATUS MODO E EXPIRACAO
        txtModoInfo = new TextView(this);
        txtModoInfo.setText("MODO: 10s OTC | EXPIRACAO: 10s | POCKET OPTION");
        txtModoInfo.setTextColor(Color.parseColor("#80DEEA"));
        txtModoInfo.setTextSize(10);
        txtModoInfo.setTypeface(null, Typeface.BOLD);
        txtModoInfo.setBackground(criarCard("#102029", "#1E3A4A", 10));
        txtModoInfo.setPadding(12, 8, 12, 8);
        LinearLayout.LayoutParams lpModo = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lpModo.setMargins(0, 10, 0, 10);
        painel.addView(txtModoInfo, lpModo);

        // VISOR CENTRAL DE SINAL
        visorBox = new LinearLayout(this);
        visorBox.setOrientation(LinearLayout.VERTICAL);
        visorBox.setGravity(Gravity.CENTER);
        visorBox.setBackground(criarCard("#101D24", "#233C4B", 16));
        visorBox.setPadding(14, 16, 14, 16);
        LinearLayout.LayoutParams lpVisor = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lpVisor.setMargins(0, 0, 0, 10);
        visorBox.setLayoutParams(lpVisor);

        txtPrincipal = new TextView(this);
        txtPrincipal.setText("ESCANEANDO...");
        txtPrincipal.setTextColor(Color.parseColor("#00E5FF"));
        txtPrincipal.setTextSize(22);
        txtPrincipal.setTypeface(null, Typeface.BOLD);
        txtPrincipal.setGravity(Gravity.CENTER);

        txtSub = new TextView(this);
        txtSub.setText("Lendo velas da Pocket Option...");
        txtSub.setTextColor(Color.parseColor("#B0BEC5"));
        txtSub.setTextSize(11);
        txtSub.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lpSub = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lpSub.setMargins(0, 6, 0, 0);
        txtSub.setLayoutParams(lpSub);

        visorBox.addView(txtPrincipal);
        visorBox.addView(txtSub);
        painel.addView(visorBox);

        // BARRA FORCA DA VELA / SINAL
        LinearLayout rowForca = new LinearLayout(this);
        rowForca.setOrientation(LinearLayout.HORIZONTAL);
        TextView lblForca = new TextView(this);
        lblForca.setText("Forca da vela / sinal");
        lblForca.setTextColor(Color.parseColor("#90A4AE"));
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
        LinearLayout.LayoutParams lpBarra = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 14);
        lpBarra.setMargins(0, 6, 0, 10);
        painel.addView(barraForca, lpBarra);

        // RELOGIO ILUMINADO ABAIXO DA FORCA
        LinearLayout rowRelogio = new LinearLayout(this);
        rowRelogio.setOrientation(LinearLayout.HORIZONTAL);
        rowRelogio.setGravity(Gravity.CENTER_VERTICAL);
        rowRelogio.setBackground(criarCard("#0D1F29", "#00ACC1", 10));
        rowRelogio.setPadding(12, 8, 12, 8);
        LinearLayout.LayoutParams lpRel = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lpRel.setMargins(0, 0, 0, 10);
        rowRelogio.setLayoutParams(lpRel);

        txtRelogio = new TextView(this);
        txtRelogio.setText("RELOGIO: 00:00:00");
        txtRelogio.setTextColor(Color.parseColor("#00E5FF"));
        txtRelogio.setTextSize(13);
        txtRelogio.setTypeface(null, Typeface.BOLD);
        txtRelogio.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        txtExpiracaoInfo = new TextView(this);
        txtExpiracaoInfo.setText("Min. 80% | Exp: 10s");
        txtExpiracaoInfo.setTextColor(Color.parseColor("#B0BEC5"));
        txtExpiracaoInfo.setTextSize(10);

        rowRelogio.addView(txtRelogio);
        rowRelogio.addView(txtExpiracaoInfo);
        painel.addView(rowRelogio);

        // 4 CARDS DE DIAGNOSTICO LADO A LADO
        LinearLayout rowCards = new LinearLayout(this);
        rowCards.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpCards = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lpCards.setMargins(0, 0, 0, 12);
        rowCards.setLayoutParams(lpCards);

        txtTrend = criarCardDiagnostico(rowCards, "Tendencia", "Analisando");
        txtLastCandle = criarCardDiagnostico(rowCards, "Vela Atual", "--");
        txtEstrategia = criarCardDiagnostico(rowCards, "Estrategia", "Aguardando");
        txtQuality = criarCardDiagnostico(rowCards, "Qualidade", "--");
        painel.addView(rowCards);

        // BARRA DE COMANDOS INFERIOR
        LinearLayout rowBotoes = new LinearLayout(this);
        rowBotoes.setOrientation(LinearLayout.HORIZONTAL);
        rowBotoes.setGravity(Gravity.CENTER_VERTICAL);

        btnScan = new Button(this);
        btnScan.setText("ESCANEAR");
        btnScan.setTextColor(Color.BLACK);
        btnScan.setTextSize(11);
        btnScan.setTypeface(null, Typeface.BOLD);
        btnScan.setPadding(6, 0, 6, 0);
        btnScan.setBackground(criarCard("#00E5FF", "#80DEEA", 12));
        LinearLayout.LayoutParams lpScan = new LinearLayout.LayoutParams(0, 52, 1.4f);
        lpScan.setMargins(0, 0, 6, 0);
        btnScan.setLayoutParams(lpScan);
        btnScan.setOnClickListener(v -> {
            sinalTravado = false;
            emCooldown = false;
            emPreAlerta = false;
            txtPrincipal.setText("ANALISANDO...");
            txtPrincipal.setTextColor(Color.parseColor("#00E5FF"));
            executarAnaliseCompleta(true);
        });

        btnAuto = new Button(this);
        btnAuto.setText("AUTO: ON");
        btnAuto.setTextColor(Color.parseColor("#00E676"));
        btnAuto.setTextSize(11);
        btnAuto.setTypeface(null, Typeface.BOLD);
        btnAuto.setPadding(6, 0, 6, 0);
        btnAuto.setBackground(criarCard("#0E291E", "#00E676", 12));
        LinearLayout.LayoutParams lpAuto = new LinearLayout.LayoutParams(0, 52, 1.3f);
        lpAuto.setMargins(0, 0, 6, 0);
        btnAuto.setLayoutParams(lpAuto);
        btnAuto.setOnClickListener(v -> {
            escaneandoAuto = !escaneandoAuto;
            btnAuto.setText(escaneandoAuto ? "AUTO: ON" : "AUTO: OFF");
            btnAuto.setTextColor(Color.parseColor(escaneandoAuto ? "#00E676" : "#FF5252"));
            btnAuto.setBackground(criarCard(escaneandoAuto ? "#0E291E" : "#291214",
                    escaneandoAuto ? "#00E676" : "#FF5252", 12));
            if (escaneandoAuto) {
                executarAnaliseCompleta(false);
            }
        });

        btn10s = criarBotaoTempo("10s", true);
        btnM1 = criarBotaoTempo("M1", false);
        btnM5 = criarBotaoTempo("M5", false);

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
        params.y = 180;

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

    private Button criarBotaoPlacar(String texto, String corBg, String corTxt, int largura) {
        Button b = new Button(this);
        b.setText(texto);
        b.setTextColor(Color.parseColor(corTxt));
        b.setTextSize(10);
        b.setTypeface(null, Typeface.BOLD);
        b.setPadding(4, 0, 4, 0);
        b.setBackground(criarCard(corBg, corTxt, 10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(largura, 44);
        lp.setMargins(4, 0, 0, 0);
        b.setLayoutParams(lp);
        return b;
    }

    private TextView criarCardDiagnostico(LinearLayout parent, String titulo, String valorInicial) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(criarCard("#101D24", "#1D323F", 12));
        box.setPadding(8, 8, 8, 8);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(3, 0, 3, 0);
        box.setLayoutParams(lp);

        TextView lbl = new TextView(this);
        lbl.setText(titulo);
        lbl.setTextColor(Color.parseColor("#78909C"));
        lbl.setTextSize(10);

        TextView val = new TextView(this);
        val.setText(valorInicial);
        val.setTextColor(Color.WHITE);
        val.setTextSize(11);
        val.setTypeface(null, Typeface.BOLD);
        val.setSingleLine(true);
        LinearLayout.LayoutParams lpVal = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lpVal.setMargins(0, 4, 0, 0);
        val.setLayoutParams(lpVal);

        box.addView(lbl);
        box.addView(val);
        parent.addView(box);
        return val;
    }

    private Button criarBotaoTempo(String texto, boolean ativo) {
        Button b = new Button(this);
        b.setText(texto);
        b.setTextColor(ativo ? Color.BLACK : Color.parseColor("#CFD8DC"));
        b.setTextSize(11);
        b.setTypeface(null, Typeface.BOLD);
        b.setPadding(0, 0, 0, 0);
        b.setBackground(criarCard(ativo ? "#00E676" : "#15232B", ativo ? "#00E676" : "#263D4A", 12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, 52, 0.85f);
        lp.setMargins(4, 0, 0, 0);
        b.setLayoutParams(lp);
        return b;
    }

    private void alternarMercado() {
        mercadoAberto = !mercadoAberto;
        btnMercado.setText(mercadoAberto ? "ABERTO" : "OTC");
        btnMercado.setTextColor(Color.parseColor(mercadoAberto ? "#FFD54F" : "#00E5FF"));
        btnMercado.setBackground(criarCard(mercadoAberto ? "#2B220B" : "#122633",
                mercadoAberto ? "#FFD54F" : "#00B0FF", 12));
        atualizarExpiracaoEMensagem();
    }

    private void selecionarTimeframe(String tf) {
        timeframeAtual = tf;
        sinalTravado = false;
        emPreAlerta = false;
        emCooldown = false;

        atualizarEstiloBotaoTempo(btn10s, "10s".equals(tf));
        atualizarEstiloBotaoTempo(btnM1, "M1".equals(tf));
        atualizarEstiloBotaoTempo(btnM5, "M5".equals(tf));
        atualizarExpiracaoEMensagem();
    }

    private void atualizarEstiloBotaoTempo(Button b, boolean ativo) {
        b.setTextColor(ativo ? Color.BLACK : Color.parseColor("#CFD8DC"));
        b.setBackground(criarCard(ativo ? "#00E676" : "#15232B", ativo ? "#00E676" : "#263D4A", 12));
    }

    private void atualizarExpiracaoEMensagem() {
        if ("10s".equals(timeframeAtual)) {
            expiracaoSegundos = 10;
        } else if ("M1".equals(timeframeAtual)) {
            expiracaoSegundos = mercadoAberto ? 120 : 60;
        } else {
            expiracaoSegundos = 300;
        }
        String mercLabel = mercadoAberto ? "MERCADO ABERTO" : "OTC";
        txtModoInfo.setText("MODO: " + timeframeAtual + " " + mercLabel + " | EXP: " + expiracaoSegundos + "s");
        txtExpiracaoInfo.setText("Min. 80% | Exp: " + expiracaoSegundos + "s");
    }

    private void atualizarPlacar() {
        txtWins.setText("WIN: " + wins);
        txtLosses.setText("LOSS: " + losses);
    }

    private void resetarVisorAguardando(String msgSub) {
        visorBox.setBackground(criarCard("#101D24", "#233C4B", 16));
        txtPrincipal.setText("AGUARDANDO");
        txtPrincipal.setTextColor(Color.parseColor("#00E5FF"));
        txtSub.setText(msgSub);
        txtEstrategia.setText("Aguardando");
    }

    private boolean estaDentroDoPainel(int x, int y) {
        if (rootView == null || rootView.getVisibility() != View.VISIBLE) return false;
        int[] loc = new int[2];
        rootView.getLocationOnScreen(loc);
        int px = loc[0];
        int py = loc[1];
        int pw = rootView.getWidth();
        int ph = rootView.getHeight();
        return x >= (px - 10) && x <= (px + pw + 10) && y >= (py - 10) && y <= (py + ph + 10);
    }

    private int classificarCorVela(int pixel) {
        int r = Color.red(pixel);
        int g = Color.green(pixel);
        int b = Color.blue(pixel);
        if (g > 115 && g > r + 25 && g > b + 15) return 1;
        if (r > 125 && r > g + 30 && r > b + 20) return -1;
        return 0;
    }

    private List<VelaInfo> extrairVelasDoGrafico(Bitmap bmp) {
        List<VelaInfo> velas = new ArrayList<>();
        int w = bmp.getWidth();
        int h = bmp.getHeight();

        int xIni = (int) (w * 0.08);
        int xFim = (int) (w * 0.86);
        int yIni = (int) (h * 0.22);
        int yFim = (int) (h * 0.72);

        int stepX = Math.max(3, (xFim - xIni) / 70);
        VelaInfo atual = null;
        int colunasVazias = 0;

        for (int x = xIni; x <= xFim; x += stepX) {
            int verdeCount = 0, vermCount = 0;
            int minY = h, maxY = 0;

            for (int y = yIni; y <= yFim; y += 3) {
                if (estaDentroDoPainel(x, y)) continue;
                int c = classificarCorVela(bmp.getPixel(x, y));
                if (c == 1) {
                    verdeCount++;
                    if (y < minY) minY = y;
                    if (y > maxY) maxY = y;
                } else if (c == -1) {
                    vermCount++;
                    if (y < minY) minY = y;
                    if (y > maxY) maxY = y;
                }
            }

            int dirCol = 0;
            if (verdeCount >= 3 && verdeCount > vermCount) dirCol = 1;
            else if (vermCount >= 3 && vermCount > verdeCount) dirCol = -1;

            if (dirCol != 0 && maxY > minY) {
                colunasVazias = 0;
                if (atual == null) {
                    atual = new VelaInfo();
                    atual.dir = dirCol;
                    atual.top = minY;
                    atual.bottom = maxY;
                    atual.high = minY;
                    atual.low = maxY;
                } else {
                    if (minY < atual.high) atual.high = minY;
                    if (maxY > atual.low) atual.low = maxY;
                    if (minY < atual.top) atual.top = minY;
                    if (maxY > atual.bottom) atual.bottom = maxY;
                    atual.dir = dirCol;
                }
            } else {
                if (atual != null) {
                    colunasVazias++;
                    if (colunasVazias >= 2) {
                        atual.corpo = Math.max(4, atual.bottom - atual.top);
                        atual.pavioSup = Math.max(0, atual.top - atual.high);
                        atual.pavioInf = Math.max(0, atual.low - atual.bottom);
                        velas.add(atual);
                        atual = null;
                    }
                }
            }
        }

        if (atual != null) {
            atual.corpo = Math.max(4, atual.bottom - atual.top);
            atual.pavioSup = Math.max(0, atual.top - atual.high);
            atual.pavioInf = Math.max(0, atual.low - atual.bottom);
            velas.add(atual);
        }

        return velas;
    }

    private void executarAnaliseCompleta(boolean forcarManual) {
        Bitmap bmp = capturarTela();
        if (bmp == null) {
            if (txtPrincipal != null) {
                txtPrincipal.setText("SEM CAPTURA");
                txtPrincipal.setTextColor(Color.parseColor("#FFB74D"));
                String detalhe = ultimoErroCaptura.isEmpty()
                        ? "Abra o app -> Iniciar -> Permitir gravacao"
                        : ultimoErroCaptura;
                txtSub.setText(detalhe);
            }
            return;
        }

        List<VelaInfo> velas = extrairVelasDoGrafico(bmp);
        if (velas.size() < 4) {
            bmp.recycle();
            if (forcarManual) {
                resetarVisorAguardando("Poucas velas visiveis - aguarde...");
            }
            return;
        }

        int n = velas.size();
        VelaInfo vAtual = velas.get(n - 1);
        VelaInfo v1 = velas.get(n - 2);
        VelaInfo v2 = velas.get(n - 3);
        VelaInfo v3 = velas.get(n - 4);

        // Tendencia macro com ate 18 velas
        int inicioMacro = Math.max(0, n - 18);
        int saldoMacro = 0;
        int maxTopo = Integer.MAX_VALUE;
        int minFundo = 0;
        for (int i = inicioMacro; i < n - 1; i++) {
            saldoMacro += velas.get(i).dir;
            if (velas.get(i).top < maxTopo) maxTopo = velas.get(i).top;
            if (velas.get(i).bottom > minFundo) minFundo = velas.get(i).bottom;
        }

        String tendenciaTxt = "Neutra";
        int tendDir = 0;
        if (saldoMacro >= 3) {
            tendenciaTxt = "Alta Forte";
            tendDir = 1;
        } else if (saldoMacro <= -3) {
            tendenciaTxt = "Baixa Forte";
            tendDir = -1;
        } else if (saldoMacro > 0) {
            tendenciaTxt = "Alta Leve";
            tendDir = 1;
        } else if (saldoMacro < 0) {
            tendenciaTxt = "Baixa Leve";
            tendDir = -1;
        }

        txtTrend.setText(tendenciaTxt);
        txtTrend.setTextColor(Color.parseColor(tendDir > 0 ? "#00E676" : (tendDir < 0 ? "#FF5252" : "#CFD8DC")));

        txtLastCandle.setText(vAtual.dir > 0 ? "Alta" : "Baixa");
        txtLastCandle.setTextColor(Color.parseColor(vAtual.dir > 0 ? "#00E676" : "#FF5252"));

        // Forca da vela atual
        int alturaGraf = Math.max(100, (int) (bmp.getHeight() * 0.45));
        int forcaPct = Math.min(98, Math.max(25, (vAtual.corpo * 100) / (alturaGraf / 5)));
        txtForcaPct.setText(forcaPct + "%");
        barraForca.setProgress(forcaPct);

        // Relogio segundo atual
        int seg = Integer.parseInt(new SimpleDateFormat("ss", Locale.getDefault()).format(new Date()));
        int min = Integer.parseInt(new SimpleDateFormat("mm", Locale.getDefault()).format(new Date()));

        String sinalDir = "";
        String estrategiaNome = "Aguardando";
        String qualidadeTxt = "Media";
        boolean isPreAlerta = false;
        int segsParaEntrada = 0;

        int tolSR = Math.max(12, alturaGraf / 18);
        int toquesRes = 0;
        int toquesSup = 0;
        for (int i = inicioMacro; i < n - 1; i++) {
            if (Math.abs(velas.get(i).top - maxTopo) <= tolSR) toquesRes++;
            if (Math.abs(velas.get(i).bottom - minFundo) <= tolSR) toquesSup++;
        }

        if ("10s".equals(timeframeAtual)) {
            int segCiclo10 = seg % 10;
            if (v1.dir == v2.dir && v2.dir == v3.dir && v1.dir == tendDir && forcaPct >= 62) {
                sinalDir = v1.dir > 0 ? "COMPRA" : "VENDA";
                estrategiaNome = "Fluxo 10s";
                qualidadeTxt = "Alta";
                if (segCiclo10 >= 6 && segCiclo10 <= 8) {
                    isPreAlerta = true;
                    segsParaEntrada = 10 - segCiclo10;
                }
            }
        } else if ("M1".equals(timeframeAtual)) {
            boolean tocouResForte = (toquesRes >= 2) && (Math.abs(vAtual.top - maxTopo) <= tolSR);
            boolean tocouSupForte = (toquesSup >= 2) && (Math.abs(vAtual.bottom - minFundo) <= tolSR);

            if (seg >= 3 && seg <= 30 && (tocouResForte || tocouSupForte) && forcaPct >= 58) {
                if (tocouResForte && vAtual.dir < 0) {
                    sinalDir = "VENDA";
                    estrategiaNome = "Retracao Res.";
                    qualidadeTxt = "Alta";
                } else if (tocouSupForte && vAtual.dir > 0) {
                    sinalDir = "COMPRA";
                    estrategiaNome = "Retracao Sup.";
                    qualidadeTxt = "Alta";
                }
            } else if (v1.dir == v2.dir && v2.dir == v3.dir && v1.dir == tendDir && forcaPct >= 65 && forcaPct <= 92) {
                sinalDir = v1.dir > 0 ? "COMPRA" : "VENDA";
                estrategiaNome = mercadoAberto ? "Fluxo M1 (2m)" : "Fluxo M1";
                qualidadeTxt = "Alta";
                if (seg >= 52 && seg <= 58) {
                    isPreAlerta = true;
                    segsParaEntrada = 60 - seg;
                }
            }
        } else if ("M5".equals(timeframeAtual)) {
            int segNoM5 = (min % 5) * 60 + seg;
            int segRestantesM5 = 300 - segNoM5;
            boolean tocouResForte = (toquesRes >= 2) && (Math.abs(vAtual.top - maxTopo) <= tolSR);
            boolean tocouSupForte = (toquesSup >= 2) && (Math.abs(vAtual.bottom - minFundo) <= tolSR);

            if (segRestantesM5 <= 150 && segRestantesM5 >= 20 && (tocouResForte || tocouSupForte) && forcaPct >= 60) {
                if (tocouResForte && vAtual.dir < 0) {
                    sinalDir = "VENDA";
                    estrategiaNome = "Retracao M5";
                    qualidadeTxt = "Alta";
                } else if (tocouSupForte && vAtual.dir > 0) {
                    sinalDir = "COMPRA";
                    estrategiaNome = "Retracao M5";
                    qualidadeTxt = "Alta";
                }
            } else if (!tocouResForte && !tocouSupForte && v1.dir == v2.dir && v2.dir == v3.dir && v1.dir == tendDir && forcaPct >= 66) {
                sinalDir = v1.dir > 0 ? "COMPRA" : "VENDA";
                estrategiaNome = "Fluxo Vela M5";
                qualidadeTxt = "Alta";
                if (segRestantesM5 <= 10 && segRestantesM5 >= 3) {
                    isPreAlerta = true;
                    segsParaEntrada = segRestantesM5;
                }
            }
        }

        txtEstrategia.setText(estrategiaNome);
        txtQuality.setText(qualidadeTxt);

        if (!sinalDir.isEmpty()) {
            if (isPreAlerta && !forcarManual) {
                emPreAlerta = true;
                visorBox.setBackground(criarCard("#2B2107", "#FFD54F", 16));
                txtPrincipal.setText("PREPARE " + sinalDir);
                txtPrincipal.setTextColor(Color.parseColor("#FFD54F"));
                txtSub.setText("Entre em " + segsParaEntrada + "s | " + estrategiaNome);
            } else {
                emPreAlerta = false;
                sinalTravado = true;
                direcaoOperacao = sinalDir;
                yEntradaOperacao = "COMPRA".equals(sinalDir) ? vAtual.top : vAtual.bottom;
                timestampInicioSinal = System.currentTimeMillis();
                timestampFimOperacao = timestampInicioSinal + (expiracaoSegundos * 1000L);

                boolean isCompra = "COMPRA".equals(sinalDir);
                visorBox.setBackground(criarCard(isCompra ? "#0B291B" : "#2B0E13",
                        isCompra ? "#00E676" : "#FF5252", 16));
                txtPrincipal.setText(sinalDir + " AGORA");
                txtPrincipal.setTextColor(Color.parseColor(isCompra ? "#00E676" : "#FF5252"));
                txtSub.setText("Estrategia: " + estrategiaNome + " | Exp: " + expiracaoSegundos + "s");

                consultarGeminiConfirmacao(bmp, sinalDir, estrategiaNome);
                return;
            }
        } else if (!forcarManual) {
            resetarVisorAguardando("Monitorando " + timeframeAtual + " (" + forcaPct + "%)...");
        } else {
            resetarVisorAguardando("Sem gatilho claro agora (" + forcaPct + "%)");
        }

        bmp.recycle();
    }

    private void verificarResultadoOperacao() {
        if (!placarAuto || direcaoOperacao.isEmpty() || yEntradaOperacao < 0) return;
        Bitmap bmp = capturarTela();
        if (bmp == null) return;
        List<VelaInfo> velas = extrairVelasDoGrafico(bmp);
        bmp.recycle();
        if (velas.isEmpty()) return;

        VelaInfo ultima = velas.get(velas.size() - 1);
        double yFechamento = ultima.dir > 0 ? ultima.top : ultima.bottom;

        boolean ganhou;
        if ("COMPRA".equals(direcaoOperacao)) {
            ganhou = (yFechamento < yEntradaOperacao) || (ultima.dir > 0 && Math.abs(yFechamento - yEntradaOperacao) < 6);
        } else {
            ganhou = (yFechamento > yEntradaOperacao) || (ultima.dir < 0 && Math.abs(yFechamento - yEntradaOperacao) < 6);
        }

        if (ganhou) wins++;
        else losses++;
        atualizarPlacar();
        direcaoOperacao = "";
        yEntradaOperacao = -1;
    }

    private void consultarGeminiConfirmacao(Bitmap bmp, String direcao, String estrategia) {
        if (GEMINI_API_KEY == null || GEMINI_API_KEY.isEmpty()) {
            bmp.recycle();
            return;
        }
        Bitmap scaled = Bitmap.createScaledBitmap(bmp, 480, 270, true);
        bmp.recycle();

        iaExecutor.execute(() -> {
            try {
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                scaled.compress(Bitmap.CompressFormat.JPEG, 65, baos);
                scaled.recycle();
                String b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);

                URL url = new URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent?key=" + GEMINI_API_KEY);
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setConnectTimeout(4000);
                conn.setReadTimeout(4000);
                conn.setDoOutput(true);

                String prompt = "Analise este grafico Pocket Option (" + timeframeAtual + "). Sinal local: " + direcao +
                        " (" + estrategia + "). Responda apenas: CONFIRMA|MOTIVO_CURTO ou CAUTELA|MOTIVO_CURTO";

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

                OutputStream os = conn.getOutputStream();
                os.write(body.toString().getBytes("UTF-8"));
                os.flush();
                os.close();

                if (conn.getResponseCode() == 200) {
                    BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                    br.close();

                    JSONObject respJson = new JSONObject(sb.toString());
                    String textoIa = respJson.getJSONArray("candidates")
                            .getJSONObject(0)
                            .getJSONObject("content")
                            .getJSONArray("parts")
                            .getJSONObject(0)
                            .getString("text").trim();

                    String[] partes = textoIa.split(Pattern.quote("|"));
                    if (partes.length >= 2) {
                        String motivo = partes[1].trim();
                        handler.post(() -> {
                            if (sinalTravado && txtSub != null) {
                                txtSub.setText("IA: " + motivo);
                            }
                        });
                    }
                }
            } catch (Exception ignored) {
            }
        });
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        handler.removeCallbacks(tarefaRelogio);
        handler.removeCallbacks(tarefaAutoScan);
        if (virtualDisplay != null) virtualDisplay.release();
        if (imageReader != null) imageReader.close();
        if (mediaProjection != null) mediaProjection.stop();
        if (captureThread != null) captureThread.quitSafely();
        if (rootView != null && windowManager != null) {
            windowManager.removeView(rootView);
        }
        iaExecutor.shutdownNow();
    }
}
