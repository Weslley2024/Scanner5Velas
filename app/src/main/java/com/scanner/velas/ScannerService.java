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
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStreamReader;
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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

public class ScannerService extends Service {
    // Cole aqui sua chave gratuita do Google AI Studio (Gemini) para ativar a IA Cloud Online:
    private static final String GEMINI_API_KEY = "AQ.Ab8RN6KwTa0Y52wFw8cy7G-ZCEJ1GDMmN4FOaibpKkWX_y7R6Q";

    private WindowManager windowManager;
    private WindowManager.LayoutParams windowParams;
    private LinearLayout rootView, visorBox;
    private TextView txtRelogio, txtMicroTendencia, txtStatusAtivo, txtWins, txtLosses;
    private TextView txtPrincipal, txtSub, txtForcaValor, txtLiveScan;
    private TextView txtTrend, txtLastCandle, txtPattern, txtQuality;
    private Button btnAuto, btnScan, btn10s, btnM1, btnM5, btnIA;
    private ProgressBar barraForca;

    private MediaProjection mediaProjection;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private int screenWidth, screenHeight, screenDensity;
    private Handler handler = new Handler(Looper.getMainLooper());
    private ExecutorService iaExecutor = Executors.newSingleThreadExecutor();

    private boolean escaneandoAuto = false;
    private boolean sinalTravado = false;
    private boolean validandoLeitura = false;
    private boolean iaOnlineAtiva = true;
    private boolean iaOcupada = false;
    private int segundosRestantes = 0;
    private int tempoTravaAtual = 60;
    private String modoTempo = "M1";

    // Validacao rapida em 2 frames (~0.7s) para M1 sem travar nem atrasar
    private String candidatoSinal = "";
    private int framesConfirmados = 0;
    private static final int FRAMES_NECESSARIOS_AUTO = 2;

    // Contabilidade automatica Win / Loss
    private String ultimaDirecaoOperada = "";
    private int precoYEntrada = 0;
    private boolean aguardandoResultadoAuto = false;
    private int wins = 0;
    private int losses = 0;

    // Deteccao automatica de mudanca de ativo
    private long assinaturaAtivoAnterior = -1;
    private int contadorTrocaAtivo = 0;

    // Animacao ao vivo do scanner
    private int frameAnimacao = 0;
    private final String[] barrasLive = {
        "SCANNER AO VIVO: ▮▮▯▯▯▯▯▯",
        "SCANNER AO VIVO: ▯▮▮▯▯▯▯▯",
        "SCANNER AO VIVO: ▯▯▮▮▯▯▯▯",
        "SCANNER AO VIVO: ▯▯▯▮▮▯▯▯",
        "SCANNER AO VIVO: ▯▯▯▯▮▮▯▯",
        "SCANNER AO VIVO: ▯▯▯▯▯▮▮▯",
        "SCANNER AO VIVO: ▯▯▯▯▯▯▮▮",
        "SCANNER AO VIVO: ▮▯▯▯▯▯▯▮"
    };

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        criarNotificacao();
        if (rootView == null) {
            iniciarJanelaFlutuante();
            iniciarRelogioETrava();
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
                        public void onStop() { stopSelf(); }
                    }, handler);
                    configurarCaptura();
                }
            }
        }
        return START_NOT_STICKY;
    }

    private void criarNotificacao() {
        NotificationChannel channel = new NotificationChannel("scanner_ch", "Scanner Pro IA", NotificationManager.IMPORTANCE_LOW);
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
        Notification notification = new Notification.Builder(this, "scanner_ch")
                .setContentTitle("Scanner Pro • Motor Híbrido + IA")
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

        LinearLayout painel = new LinearLayout(this);
        painel.setOrientation(LinearLayout.VERTICAL);
        painel.setBackground(criarCard("#F20C1016", "#2B3440", 22));
        painel.setPadding(10, 8, 10, 8);

        // 1. TOPO: Marca + Badge IA + Relogio + Fechar
        LinearLayout topo = new LinearLayout(this);
        topo.setOrientation(LinearLayout.HORIZONTAL);
        topo.setGravity(Gravity.CENTER_VERTICAL);

        TextView marca = new TextView(this);
        marca.setText("◉ SCANNER IA");
        marca.setTextColor(Color.WHITE);
        marca.setTextSize(9);
        marca.setTypeface(null, Typeface.BOLD);
        marca.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        btnIA = new Button(this);
        btnIA.setText(GEMINI_API_KEY.isEmpty() ? "IA: HÍBRIDA" : "IA: CLOUD ON");
        btnIA.setTextColor(Color.BLACK);
        btnIA.setTextSize(7);
        btnIA.setPadding(4, 0, 4, 0);
        btnIA.setTypeface(null, Typeface.BOLD);
        btnIA.setBackground(criarCard("#00E5FF", "#84FFFF", 6));
        btnIA.setOnClickListener(v -> {
            iaOnlineAtiva = !iaOnlineAtiva;
            btnIA.setText(iaOnlineAtiva ? (GEMINI_API_KEY.isEmpty() ? "IA: HÍBRIDA" : "IA: CLOUD ON") : "IA: OFF");
            btnIA.setBackground(criarCard(iaOnlineAtiva ? "#00E5FF" : "#37474F", "#455A64", 6));
            btnIA.setTextColor(iaOnlineAtiva ? Color.BLACK : Color.WHITE);
        });

        txtRelogio = new TextView(this);
        txtRelogio.setText("00:00:00");
        txtRelogio.setTextColor(Color.parseColor("#00E5FF"));
        txtRelogio.setTextSize(9);
        txtRelogio.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        txtRelogio.setBackground(criarCard("#161E28", "#2B3440", 6));
        txtRelogio.setPadding(6, 2, 6, 2);
        LinearLayout.LayoutParams relLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        relLp.setMargins(4, 0, 0, 0);
        txtRelogio.setLayoutParams(relLp);

        TextView btnFechar = new TextView(this);
        btnFechar.setText(" ✕ ");
        btnFechar.setTextColor(Color.parseColor("#90A4AE"));
        btnFechar.setTextSize(12);
        btnFechar.setOnClickListener(v -> stopSelf());

        topo.addView(marca);
        topo.addView(btnIA, new LinearLayout.LayoutParams(98, 34));
        topo.addView(txtRelogio);
        topo.addView(btnFechar);
        painel.addView(topo);

        // 2. PLACAR COMPACTO WINS / LOSSES
        LinearLayout boxPlacar = new LinearLayout(this);
        boxPlacar.setOrientation(LinearLayout.HORIZONTAL);
        boxPlacar.setGravity(Gravity.CENTER_VERTICAL);
        boxPlacar.setBackground(criarGradiente("#121A22", "#18242E", "#2C3A47", 12));
        boxPlacar.setPadding(8, 4, 6, 4);
        LinearLayout.LayoutParams placarLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        placarLp.setMargins(0, 4, 0, 4);
        boxPlacar.setLayoutParams(placarLp);

        LinearLayout colWin = new LinearLayout(this);
        colWin.setOrientation(LinearLayout.VERTICAL);
        colWin.setGravity(Gravity.CENTER);
        colWin.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView lblW = new TextView(this);
        lblW.setText("WINS");
        lblW.setTextColor(Color.parseColor("#90A4AE"));
        lblW.setTextSize(7);
        txtWins = new TextView(this);
        txtWins.setText("0");
        txtWins.setTextColor(Color.parseColor("#00E676"));
        txtWins.setTextSize(15);
        txtWins.setTypeface(null, Typeface.BOLD);
        colWin.addView(lblW);
        colWin.addView(txtWins);

        LinearLayout colLoss = new LinearLayout(this);
        colLoss.setOrientation(LinearLayout.VERTICAL);
        colLoss.setGravity(Gravity.CENTER);
        colLoss.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView lblL = new TextView(this);
        lblL.setText("LOSSES");
        lblL.setTextColor(Color.parseColor("#90A4AE"));
        lblL.setTextSize(7);
        txtLosses = new TextView(this);
        txtLosses.setText("0");
        txtLosses.setTextColor(Color.parseColor("#FF5252"));
        txtLosses.setTextSize(15);
        txtLosses.setTypeface(null, Typeface.BOLD);
        colLoss.addView(lblL);
        colLoss.addView(txtLosses);

        LinearLayout colBotoesPlacar = new LinearLayout(this);
        colBotoesPlacar.setOrientation(LinearLayout.HORIZONTAL);
        Button btnAddW = criarBotaoMini("+W", "#00E676", Color.BLACK);
        btnAddW.setOnClickListener(v -> { wins++; atualizarPlacar(); });
        Button btnAddL = criarBotaoMini("+L", "#FF5252", Color.WHITE);
        btnAddL.setOnClickListener(v -> { losses++; atualizarPlacar(); });
        Button btnZerar = criarBotaoMini("APAGAR", "#37474F", Color.WHITE);
        btnZerar.setOnClickListener(v -> {
            wins = 0;
            losses = 0;
            aguardandoResultadoAuto = false;
            atualizarPlacar();
        });

        colBotoesPlacar.addView(btnAddW, new LinearLayout.LayoutParams(44, 38));
        LinearLayout.LayoutParams lpB2 = new LinearLayout.LayoutParams(44, 38);
        lpB2.setMargins(3, 0, 3, 0);
        colBotoesPlacar.addView(btnAddL, lpB2);
        colBotoesPlacar.addView(btnZerar, new LinearLayout.LayoutParams(68, 38));

        boxPlacar.addView(colWin);
        boxPlacar.addView(colLoss);
        boxPlacar.addView(colBotoesPlacar);
        painel.addView(boxPlacar);

        // 3. JANELINHA DE MICRO TENDENCIA + SYNC ATIVO
        LinearLayout boxMicro = new LinearLayout(this);
        boxMicro.setOrientation(LinearLayout.HORIZONTAL);
        boxMicro.setGravity(Gravity.CENTER_VERTICAL);
        boxMicro.setBackground(criarCard("#131B24", "#263238", 8));
        boxMicro.setPadding(8, 3, 8, 3);
        LinearLayout.LayoutParams microLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        microLp.setMargins(0, 0, 0, 4);
        boxMicro.setLayoutParams(microLp);

        txtMicroTendencia = new TextView(this);
        txtMicroTendencia.setText("MICRO: PRONTO");
        txtMicroTendencia.setTextColor(Color.parseColor("#FFD600"));
        txtMicroTendencia.setTextSize(8);
        txtMicroTendencia.setTypeface(null, Typeface.BOLD);
        txtMicroTendencia.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.35f));

        txtStatusAtivo = new TextView(this);
        txtStatusAtivo.setText("SYNC ATIVO");
        txtStatusAtivo.setTextColor(Color.parseColor("#80D8FF"));
        txtStatusAtivo.setTextSize(7);
        txtStatusAtivo.setTypeface(null, Typeface.BOLD);
        txtStatusAtivo.setGravity(Gravity.END);
        txtStatusAtivo.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.65f));

        boxMicro.addView(txtMicroTendencia);
        boxMicro.addView(txtStatusAtivo);
        painel.addView(boxMicro);

        // 4. SELETOR DE TEMPO (10s | M1 | M5)
        LinearLayout boxTempo = new LinearLayout(this);
        boxTempo.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams tempoLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tempoLp.setMargins(0, 0, 0, 4);
        boxTempo.setLayoutParams(tempoLp);

        btn10s = criarBotaoTempo("10 SEG", false);
        btnM1 = criarBotaoTempo("M1 (Tend.)", true);
        btnM5 = criarBotaoTempo("M5 (S/R)", false);

        btn10s.setOnClickListener(v -> selecionarTempo("10s", 10));
        btnM1.setOnClickListener(v -> selecionarTempo("M1", 60));
        btnM5.setOnClickListener(v -> selecionarTempo("M5", 300));

        LinearLayout.LayoutParams lpT1 = new LinearLayout.LayoutParams(0, 38, 1f);
        LinearLayout.LayoutParams lpT2 = new LinearLayout.LayoutParams(0, 38, 1f);
        lpT2.setMargins(4, 0, 4, 0);
        LinearLayout.LayoutParams lpT3 = new LinearLayout.LayoutParams(0, 38, 1f);

        boxTempo.addView(btn10s, lpT1);
        boxTempo.addView(btnM1, lpT2);
        boxTempo.addView(btnM5, lpT3);
        painel.addView(boxTempo);

        // 5. VISOR PRINCIPAL DE SINAL (BUY / SELL)
        visorBox = new LinearLayout(this);
        visorBox.setOrientation(LinearLayout.VERTICAL);
        visorBox.setGravity(Gravity.CENTER);
        visorBox.setBackground(criarCard("#161E28", "#2B3440", 12));
        visorBox.setPadding(6, 6, 6, 6);

        txtPrincipal = new TextView(this);
        txtPrincipal.setText("PRONTO (" + modoTempo + ")");
        txtPrincipal.setTextColor(Color.WHITE);
        txtPrincipal.setTextSize(16);
        txtPrincipal.setTypeface(null, Typeface.BOLD);
        txtPrincipal.setGravity(Gravity.CENTER);

        txtSub = new TextView(this);
        txtSub.setText("Análise rápida • Toque em SCAN ou AUTO");
        txtSub.setTextColor(Color.parseColor("#CFD8DC"));
        txtSub.setTextSize(8);
        txtSub.setGravity(Gravity.CENTER);

        visorBox.addView(txtPrincipal);
        visorBox.addView(txtSub);
        painel.addView(visorBox);

        // Indicador de Scanner Ao Vivo
        txtLiveScan = new TextView(this);
        txtLiveScan.setText("SCANNER AO VIVO: AGUARDANDO");
        txtLiveScan.setTextColor(Color.parseColor("#00E5FF"));
        txtLiveScan.setTextSize(7);
        txtLiveScan.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        txtLiveScan.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams liveLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        liveLp.setMargins(0, 2, 0, 1);
        txtLiveScan.setLayoutParams(liveLp);
        painel.addView(txtLiveScan);

        // 6. SIGNAL STRENGTH
        LinearLayout boxForcaHeader = new LinearLayout(this);
        boxForcaHeader.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams fhLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        fhLp.setMargins(2, 1, 2, 1);
        boxForcaHeader.setLayoutParams(fhLp);

        TextView lblForca = new TextView(this);
        lblForca.setText("Signal strength");
        lblForca.setTextColor(Color.parseColor("#90A4AE"));
        lblForca.setTextSize(7);
        lblForca.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        txtForcaValor = new TextView(this);
        txtForcaValor.setText("0%");
        txtForcaValor.setTextColor(Color.parseColor("#00E676"));
        txtForcaValor.setTextSize(7);
        txtForcaValor.setTypeface(null, Typeface.BOLD);

        boxForcaHeader.addView(lblForca);
        boxForcaHeader.addView(txtForcaValor);
        painel.addView(boxForcaHeader);

        barraForca = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        barraForca.setMax(100);
        barraForca.setProgress(0);
        painel.addView(barraForca);

        // 7. GRADE 2x2 COMPACTA
        LinearLayout gridRow1 = new LinearLayout(this);
        gridRow1.setOrientation(LinearLayout.HORIZONTAL);
        txtTrend = criarCardDiagnostico(gridRow1, "Trend", "--");
        txtLastCandle = criarCardDiagnostico(gridRow1, "Last candle", "--");
        painel.addView(gridRow1);

        LinearLayout gridRow2 = new LinearLayout(this);
        gridRow2.setOrientation(LinearLayout.HORIZONTAL);
        txtPattern = criarCardDiagnostico(gridRow2, "Pattern / IA", "--");
        txtQuality = criarCardDiagnostico(gridRow2, "Quality", "--");
        painel.addView(gridRow2);

        // 8. BOTOES INFERIORES
        LinearLayout botoes = new LinearLayout(this);
        botoes.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams btnRowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        btnRowLp.setMargins(0, 5, 0, 0);
        botoes.setLayoutParams(btnRowLp);

        btnScan = new Button(this);
        btnScan.setText("SCAN RÁPIDO");
        btnScan.setTextColor(Color.BLACK);
        btnScan.setTextSize(9);
        btnScan.setPadding(2, 0, 2, 0);
        btnScan.setTypeface(null, Typeface.BOLD);
        btnScan.setBackground(criarGradiente("#00E5FF", "#00B8D4", "#84FFFF", 10));
        btnScan.setLayoutParams(new LinearLayout.LayoutParams(0, 48, 1f));
        btnScan.setOnClickListener(v -> executarScanManualRapido());

        btnAuto = new Button(this);
        btnAuto.setText("AUTO: OFF");
        btnAuto.setTextColor(Color.WHITE);
        btnAuto.setTextSize(9);
        btnAuto.setPadding(2, 0, 2, 0);
        btnAuto.setTypeface(null, Typeface.BOLD);
        btnAuto.setBackground(criarCard("#263238", "#37474F", 10));
        LinearLayout.LayoutParams autoLp = new LinearLayout.LayoutParams(0, 48, 1f);
        autoLp.setMargins(5, 0, 0, 0);
        btnAuto.setLayoutParams(autoLp);
        btnAuto.setOnClickListener(v -> {
            escaneandoAuto = !escaneandoAuto;
            candidatoSinal = "";
            framesConfirmados = 0;
            btnAuto.setText(escaneandoAuto ? "AUTO: ON" : "AUTO: OFF");
            btnAuto.setBackground(criarCard(escaneandoAuto ? "#00E676" : "#263238", "#37474F", 10));
            btnAuto.setTextColor(escaneandoAuto ? Color.BLACK : Color.WHITE);
            if (escaneandoAuto) {
                loopAuto();
            } else {
                txtLiveScan.setText("SCANNER AO VIVO: PAUSADO");
            }
        });

        botoes.addView(btnScan);
        botoes.addView(btnAuto);
        painel.addView(botoes);

        // Largura compacta (445px) para caber no canto superior/inferior sem cobrir as velas!
        rootView.addView(painel, new LinearLayout.LayoutParams(445, LinearLayout.LayoutParams.WRAP_CONTENT));
        int layoutFlag = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        windowParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                layoutFlag,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        windowParams.gravity = Gravity.TOP | Gravity.START;
        windowParams.x = 12;
        windowParams.y = 45;

        painel.setOnTouchListener(new View.OnTouchListener() {
            private int initialX, initialY;
            private float initialTouchX, initialTouchY;
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        initialX = windowParams.x; initialY = windowParams.y;
                        initialTouchX = event.getRawX(); initialTouchY = event.getRawY();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        windowParams.x = initialX + (int) (event.getRawX() - initialTouchX);
                        windowParams.y = initialY + (int) (event.getRawY() - initialTouchY);
                        windowManager.updateViewLayout(rootView, windowParams);
                        return true;
                }
                return false;
            }
        });

        windowManager.addView(rootView, windowParams);
    }

    // Scan manual rapido em ~0.6s (2 frames + IA online) sem demora excessiva
    private void executarScanManualRapido() {
        if (validandoLeitura) return;
        validandoLeitura = true;
        sinalTravado = false;
        aguardandoResultadoAuto = false;
        candidatoSinal = "";
        framesConfirmados = 0;

        btnScan.setText("LENDO...");
        visorBox.setBackground(criarCard("#161E28", "#00E5FF", 12));
        txtPrincipal.setText("ANALISANDO...");
        txtPrincipal.setTextColor(Color.parseColor("#00E5FF"));
        txtSub.setText("Leitura rápida + IA do gráfico...");
        animarScannerAoVivo("MANUAL");

        handler.postDelayed(() -> {
            animarScannerAoVivo("MANUAL");
            capturarEAnalisar(true, 1);
        }, 250);

        handler.postDelayed(() -> {
            animarScannerAoVivo("MANUAL");
            capturarEAnalisar(true, 2);
            btnScan.setText("SCAN RÁPIDO");
            validandoLeitura = false;
        }, 550);
    }

    private void animarScannerAoVivo(String modo) {
        frameAnimacao = (frameAnimacao + 1) % barrasLive.length;
        txtLiveScan.setText(barrasLive[frameAnimacao] + " [" + modo + "]");
    }

    private TextView criarCardDiagnostico(LinearLayout linha, String titulo, String valorInicial) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(criarCard("#151D26", "#263238", 8));
        box.setPadding(6, 3, 6, 3);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(2, 2, 2, 0);
        box.setLayoutParams(lp);

        TextView lbl = new TextView(this);
        lbl.setText(titulo);
        lbl.setTextColor(Color.parseColor("#78909C"));
        lbl.setTextSize(7);

        TextView val = new TextView(this);
        val.setText(valorInicial);
        val.setTextColor(Color.WHITE);
        val.setTextSize(8);
        val.setTypeface(null, Typeface.BOLD);

        box.addView(lbl);
        box.addView(val);
        linha.addView(box);
        return val;
    }

    private Button criarBotaoMini(String texto, String corBg, int corTxt) {
        Button b = new Button(this);
        b.setText(texto);
        b.setTextSize(8);
        b.setPadding(0, 0, 0, 0);
        b.setTextColor(corTxt);
        b.setTypeface(null, Typeface.BOLD);
        b.setBackground(criarCard(corBg, corBg, 6));
        return b;
    }

    private Button criarBotaoTempo(String texto, boolean ativo) {
        Button b = new Button(this);
        b.setText(texto);
        b.setTextSize(8);
        b.setPadding(0, 0, 0, 0);
        b.setTypeface(null, Typeface.BOLD);
        b.setTextColor(ativo ? Color.BLACK : Color.WHITE);
        b.setBackground(criarCard(ativo ? "#00E676" : "#1A232E", "#2E3B4E", 6));
        return b;
    }

    private void selecionarTempo(String modo, int segundosTrava) {
        modoTempo = modo;
        tempoTravaAtual = segundosTrava;
        sinalTravado = false;
        aguardandoResultadoAuto = false;
        candidatoSinal = "";
        framesConfirmados = 0;

        btn10s.setBackground(criarCard(modo.equals("10s") ? "#00E676" : "#1A232E", "#2E3B4E", 6));
        btn10s.setTextColor(modo.equals("10s") ? Color.BLACK : Color.WHITE);

        btnM1.setBackground(criarCard(modo.equals("M1") ? "#00E676" : "#1A232E", "#2E3B4E", 6));
        btnM1.setTextColor(modo.equals("M1") ? Color.BLACK : Color.WHITE);

        btnM5.setBackground(criarCard(modo.equals("M5") ? "#00E676" : "#1A232E", "#2E3B4E", 6));
        btnM5.setTextColor(modo.equals("M5") ? Color.BLACK : Color.WHITE);

        visorBox.setBackground(criarCard("#161E28", "#2B3440", 12));
        txtPrincipal.setText("MODO " + modoTempo);
        txtPrincipal.setTextColor(Color.WHITE);
        txtSub.setText(modo.equals("M5")
                ? "M5: Suporte/Resistência e Retração"
                : "M1/10s: Seguidor de Tendência Rápido");
    }

    private void atualizarPlacar() {
        txtWins.setText(String.valueOf(wins));
        txtLosses.setText(String.valueOf(losses));
    }

    private void iniciarRelogioETrava() {
        final SimpleDateFormat sdf = new SimpleDateFormat("HH:mm:ss", Locale.getDefault());
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (txtRelogio != null) {
                    txtRelogio.setText(sdf.format(new Date()));
                }
                if (sinalTravado && segundosRestantes > 0) {
                    segundosRestantes--;
                    if (segundosRestantes > tempoTravaAtual) {
                        int aviso = segundosRestantes - tempoTravaAtual;
                        txtSub.setText("Enter within 00:0" + aviso + " (" + modoTempo + ")");
                    } else {
                        txtSub.setText("🔒 OPERAÇÃO ATIVA • " + segundosRestantes + "s");
                    }
                    if (segundosRestantes == 0) {
                        sinalTravado = false;
                        candidatoSinal = "";
                        framesConfirmados = 0;
                        if (aguardandoResultadoAuto) {
                            verificarResultadoOperacaoAutomatico();
                        } else {
                            visorBox.setBackground(criarCard("#161E28", "#2B3440", 12));
                            txtPrincipal.setText("PRONTO");
                            txtPrincipal.setTextColor(Color.WHITE);
                            txtSub.setText("Aguardando próxima vela (" + modoTempo + ")");
                        }
                    }
                }
                handler.postDelayed(this, 1000);
            }
        }, 250);
    }

    private void verificarResultadoOperacaoAutomatico() {
        aguardandoResultadoAuto = false;
        if (imageReader == null) return;
        Image image = imageReader.acquireLatestImage();
        if (image == null) return;
        try {
            Image.Plane plane = (Image.Plane) Arrays.asList(image.getPlanes()).get(0);
            ByteBuffer buffer = plane.getBuffer();
            int pixelStride = plane.getPixelStride();
            int rowStride = plane.getRowStride();
            int rowPadding = rowStride - pixelStride * screenWidth;

            Bitmap tela = Bitmap.createBitmap(screenWidth + rowPadding / pixelStride, screenHeight, Bitmap.Config.ARGB_8888);
            tela.copyPixelsFromBuffer(buffer);

            int areaX = (int) (screenWidth * 0.72);
            int areaFimX = (int) (screenWidth * 0.95);
            int areaY = (int) (screenHeight * 0.14);
            int areaFimY = (int) (screenHeight * 0.80);

            int somaY = 0, totalPx = 0;
            for (int x = areaX; x < areaFimX; x += 2) {
                for (int y = areaY; y < areaFimY; y += 2) {
                    if (estaDentroDoPainel(x, y)) continue;
                    int p = tela.getPixel(x, y);
                    int r = Color.red(p), g = Color.green(p), b = Color.blue(p);
                    if ((g > r + 25 && g > b + 25) || (r > g + 25 && r > b + 25)) {
                        somaY += y;
                        totalPx++;
                    }
                }
            }
            tela.recycle();

            if (totalPx > 4 && precoYEntrada > 0) {
                int precoYSaida = somaY / totalPx;
                boolean ganhou = false;
                if (ultimaDirecaoOperada.equals("BUY") && precoYSaida < precoYEntrada - 3) {
                    ganhou = true;
                } else if (ultimaDirecaoOperada.equals("SELL") && precoYSaida > precoYEntrada + 3) {
                    ganhou = true;
                }

                if (ganhou) {
                    wins++;
                    atualizarPlacar();
                    visorBox.setBackground(criarCard("#0D2B1D", "#00E676", 12));
                    txtPrincipal.setText("WIN ✓");
                    txtPrincipal.setTextColor(Color.parseColor("#00E676"));
                    txtSub.setText("Vitória registrada no placar");
                } else {
                    losses++;
                    atualizarPlacar();
                    visorBox.setBackground(criarCard("#2B1115", "#FF5252", 12));
                    txtPrincipal.setText("LOSS ✕");
                    txtPrincipal.setTextColor(Color.parseColor("#FF5252"));
                    txtSub.setText("Derrota registrada no placar");
                }
            }
        } finally {
            image.close();
        }
    }

    private void loopAuto() {
        if (!escaneandoAuto) return;
        animarScannerAoVivo("AUTO");
        if (!sinalTravado && !validandoLeitura) {
            capturarEAnalisar(false, 0);
        }
        // Ciclo rapido de 400ms (2 frames = 0.8s para confirmar sem travar a leitura!)
        handler.postDelayed(this::loopAuto, 400);
    }

    private void capturarEAnalisar(boolean leituraManual, int passoManual) {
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

            detectarMudancaDeAtivoNaCorretora(fullBitmap);

            // Varredura ampla da tela inteira do grafico (5% a 96% largura, 14% a 82% altura)
            // Funciona perfeitamente mesmo com o painel guardado la no topo ou rodape!
            int graficoX = (int) (screenWidth * 0.05);
            int graficoY = (int) (screenHeight * 0.14);
            int graficoW = (int) (screenWidth * 0.91);
            int graficoH = (int) (screenHeight * 0.68);

            if (graficoW > 50 && graficoH > 50) {
                analisarGraficoRapidoEInteligente(fullBitmap, graficoX, graficoY, graficoW, graficoH, leituraManual, passoManual);
            }
            fullBitmap.recycle();
        } finally {
            image.close();
        }
    }

    private void detectarMudancaDeAtivoNaCorretora(Bitmap tela) {
        int xIni = (int) (screenWidth * 0.08);
        int xFim = (int) (screenWidth * 0.58);
        int yIni = (int) (screenHeight * 0.03);
        int yFim = (int) (screenHeight * 0.14);

        long assinaturaAtual = 0;
        int pixelsClaros = 0;

        for (int x = xIni; x < xFim; x += 4) {
            for (int y = yIni; y < yFim; y += 4) {
                if (estaDentroDoPainel(x, y)) continue;
                int p = tela.getPixel(x, y);
                int brilho = (Color.red(p) + Color.green(p) + Color.blue(p)) / 3;
                if (brilho > 160) {
                    pixelsClaros++;
                    assinaturaAtual += ((long) (x % 37) * (y % 19));
                }
            }
        }

        if (pixelsClaros > 12) {
            if (assinaturaAtivoAnterior != -1 && Math.abs(assinaturaAtual - assinaturaAtivoAnterior) > 320) {
                contadorTrocaAtivo++;
                sinalTravado = false;
                aguardandoResultadoAuto = false;
                candidatoSinal = "";
                framesConfirmados = 0;
                txtStatusAtivo.setText("ATIVO #" + contadorTrocaAtivo);
                txtStatusAtivo.setTextColor(Color.parseColor("#00E676"));
            }
            assinaturaAtivoAnterior = assinaturaAtual;
        }
    }

    private boolean estaDentroDoPainel(int x, int y) {
        if (rootView == null || windowParams == null) return false;
        int pW = rootView.getWidth() > 0 ? rootView.getWidth() : 445;
        int pH = rootView.getHeight() > 0 ? rootView.getHeight() : 390;
        int margem = 4;
        return x >= (windowParams.x - margem) && x <= (windowParams.x + pW + margem)
            && y >= (windowParams.y - margem) && y <= (windowParams.y + pH + margem);
    }

    private void analisarGraficoRapidoEInteligente(Bitmap tela, int areaX, int areaY, int areaW, int areaH, boolean leituraManual, int passoManual) {
        int colunas = 20;
        int fatia = areaW / colunas;

        SparseIntArray dir = new SparseIntArray();
        SparseIntArray centroY = new SparseIntArray();
        SparseIntArray topoY = new SparseIntArray();
        SparseIntArray fundoY = new SparseIntArray();
        SparseIntArray amplitudeVela = new SparseIntArray();

        int resistenciaGlobalY = areaY + areaH;
        int suporteGlobalY = areaY;
        int velasVerdes = 0;
        int velasVermelhas = 0;
        int somaAmplitude = 0;
        int countVelas = 0;

        int ultimaColunaValida = -1;
        int penultimaColunaValida = -1;

        for (int i = 0; i < colunas; i++) {
            int pxV = 0, pxR = 0;
            int somaY = 0, totalPx = 0;
            int minY = areaY + areaH, maxY = areaY;

            int colXInicio = areaX + (i * fatia) + 2;
            int colXFim = areaX + ((i + 1) * fatia) - 2;

            for (int x = colXInicio; x < colXFim; x += 2) {
                for (int y = areaY + 4; y < areaY + areaH - 4; y += 2) {
                    if (estaDentroDoPainel(x, y)) continue;

                    int p = tela.getPixel(x, y);
                    int r = Color.red(p), g = Color.green(p), b = Color.blue(p);

                    // Tolerancia ampliada (22) para detectar velas mesmo com brilho reduzido ou temas diferentes
                    boolean isVerde = (g > r + 22 && g > b + 22);
                    boolean isVermelho = (r > g + 22 && r > b + 22);

                    if (isVerde || isVermelho) {
                        if (isVerde) pxV++; else pxR++;
                        somaY += y;
                        totalPx++;
                        if (y < minY) minY = y;
                        if (y > maxY) maxY = y;
                    }
                }
            }

            if (totalPx > 3) {
                int direcao = (pxV >= pxR) ? 1 : -1;
                int amp = Math.max(1, maxY - minY);
                dir.put(i, direcao);
                centroY.put(i, somaY / totalPx);
                topoY.put(i, minY);
                fundoY.put(i, maxY);
                amplitudeVela.put(i, amp);

                somaAmplitude += amp;
                countVelas++;

                penultimaColunaValida = ultimaColunaValida;
                ultimaColunaValida = i;

                if (i >= colunas - 7) {
                    if (direcao == 1) velasVerdes++; else velasVermelhas++;
                }
                if (i < colunas - 2) {
                    if (minY < resistenciaGlobalY) resistenciaGlobalY = minY;
                    if (maxY > suporteGlobalY) suporteGlobalY = maxY;
                }
            }
        }

        // 1. MACRO TENDENCIA (Sensibilidade calibrada: 2.5% da altura ja detecta tendencia clara em M1)
        int yMacroIni = 0, cMacroIni = 0;
        for (int i = 0; i < 8; i++) {
            if (centroY.get(i) > 0) { yMacroIni += centroY.get(i); cMacroIni++; }
        }
        int yMacroFim = 0, cMacroFim = 0;
        for (int i = 12; i < colunas; i++) {
            if (centroY.get(i) > 0) { yMacroFim += centroY.get(i); cMacroFim++; }
        }
        int inclinacaoMacro = (cMacroIni > 0 && cMacroFim > 0) ? (yMacroIni / cMacroIni) - (yMacroFim / cMacroFim) : 0;

        // 2. MICRO TENDENCIA (Ultimas 5 velas)
        int yMicroIni = 0, cMicroIni = 0;
        for (int i = colunas - 6; i <= colunas - 4; i++) {
            if (i >= 0 && centroY.get(i) > 0) { yMicroIni += centroY.get(i); cMicroIni++; }
        }
        int yMicroFim = 0, cMicroFim = 0;
        for (int i = colunas - 3; i < colunas; i++) {
            if (i >= 0 && centroY.get(i) > 0) { yMicroFim += centroY.get(i); cMicroFim++; }
        }
        int inclinacaoMicro = (cMicroIni > 0 && cMicroFim > 0) ? (yMicroIni / cMicroIni) - (yMicroFim / cMicroFim) : 0;

        String microLabel = "MICRO: LATERAL ➔";
        int corMicro = Color.parseColor("#FFD600");
        if (inclinacaoMicro > (areaH * 0.02)) {
            microLabel = "MICRO: ALTA ▲";
            corMicro = Color.parseColor("#00E676");
        } else if (inclinacaoMicro < -(areaH * 0.02)) {
            microLabel = "MICRO: BAIXA ▼";
            corMicro = Color.parseColor("#FF5252");
        }
        txtMicroTendencia.setText(microLabel);
        txtMicroTendencia.setTextColor(corMicro);

        // 3. REDE NEURAL LOCAL (PERCEPTRON) + FILTRO DE VOLATILIDADE
        int idxAtual = ultimaColunaValida >= 0 ? ultimaColunaValida : (colunas - 1);
        int idxAnt = penultimaColunaValida >= 0 ? penultimaColunaValida : (colunas - 2);

        int mediaAmplitude = countVelas > 0 ? (somaAmplitude / countVelas) : 1;
        int ampAtual = amplitudeVela.get(idxAtual);
        boolean spikeExtremo = (ampAtual > mediaAmplitude * 2.6) || (ampAtual > areaH * 0.65);

        String macroStr = "Neutral";
        if (inclinacaoMacro >= (areaH * 0.025)) macroStr = "Up ▲";
        else if (inclinacaoMacro <= -(areaH * 0.025)) macroStr = "Down ▼";

        int atualY = centroY.get(idxAtual);
        int atualTopo = topoY.get(idxAtual);
        int atualFundo = fundoY.get(idxAtual);
        int dirAtual = dir.get(idxAtual);
        int dirAnt = dir.get(idxAnt);

        int margemSR = (int) (areaH * 0.09);
        boolean pertoResistencia = (atualTopo > 0 && Math.abs(atualTopo - resistenciaGlobalY) <= margemSR);
        boolean pertoSuporte = (atualFundo > 0 && Math.abs(atualFundo - suporteGlobalY) <= margemSR);

        // Calculo de probabilidade da IA Local (0 a 100%)
        double probAlta = 50.0;
        probAlta += (inclinacaoMacro / (double) Math.max(1, areaH)) * 120.0;
        probAlta += (inclinacaoMicro / (double) Math.max(1, areaH)) * 150.0;
        probAlta += (velasVerdes - velasVermelhas) * 4.5;
        if (dirAtual == 1) probAlta += 7.0; else if (dirAtual == -1) probAlta -= 7.0;
        if (pertoSuporte) probAlta += 8.0;
        if (pertoResistencia) probAlta -= 8.0;
        probAlta = Math.max(5.0, Math.min(96.0, probAlta));

        int forcaAlta = (int) Math.round(probAlta);
        int forcaBaixa = 100 - forcaAlta;

        Calendar cal = Calendar.getInstance();
        int seg = cal.get(Calendar.SECOND);
        int min = cal.get(Calendar.MINUTE);

        boolean janelaPreEntrada = false;
        boolean janelaRetracaoM5 = false;

        if (modoTempo.equals("M1")) {
            // Janela ampliada (:52 a :59) para dar tempo folgado de detectar e entrar na abertura (:00)
            janelaPreEntrada = (seg >= 52 && seg <= 59);
        } else if (modoTempo.equals("M5")) {
            int restoMin = min % 5;
            janelaPreEntrada = (restoMin == 4 && seg >= 52 && seg <= 59);
            janelaRetracaoM5 = (restoMin >= 1 && restoMin <= 3);
        } else {
            janelaPreEntrada = true;
        }

        String sinalBruto = "AGUARDAR";
        String patternStr = "IA Scanning";
        String subMsg = "";
        int score = 0;
        int tempoAvisoExtra = 0;

        if (modoTempo.equals("M5") && !spikeExtremo) {
            if (pertoSuporte && (atualY - atualTopo) < (atualFundo - atualY) && (janelaRetracaoM5 || leituraManual)) {
                sinalBruto = "BUY";
                patternStr = "IA • Suporte Retrac.";
                score = Math.max(72, forcaAlta);
                subMsg = "Toque Suporte • Mesma vela M5";
            } else if (pertoResistencia && (atualFundo - atualY) < (atualY - atualTopo) && (janelaRetracaoM5 || leituraManual)) {
                sinalBruto = "SELL";
                patternStr = "IA • Resist. Retrac.";
                score = Math.max(72, forcaBaixa);
                subMsg = "Toque Resistência • Mesma vela M5";
            } else if ((janelaPreEntrada || leituraManual) && forcaAlta >= 58 && dirAtual == 1) {
                sinalBruto = "BUY";
                patternStr = "IA • M5 Trend";
                score = forcaAlta;
                tempoAvisoExtra = leituraManual ? 0 : 2;
                subMsg = "Enter within 00:02 • Fluxo Alta M5";
            } else if ((janelaPreEntrada || leituraManual) && forcaBaixa >= 58 && dirAtual == -1) {
                sinalBruto = "SELL";
                patternStr = "IA • M5 Trend";
                score = forcaBaixa;
                tempoAvisoExtra = leituraManual ? 0 : 2;
                subMsg = "Enter within 00:02 • Fluxo Baixa M5";
            }
        } else if (!spikeExtremo) {
            // M1 e 10s: IA Hibrida ágil (libera compra/venda quando probabilidade > 55% na janela ou no SCAN MANUAL)
            if (janelaPreEntrada || leituraManual) {
                if (forcaAlta >= 56 && (dirAtual == 1 || macroStr.equals("Up ▲"))) {
                    sinalBruto = "BUY";
                    patternStr = (dirAnt == -1 && dirAtual == 1) ? "IA • Pullback ▲" : "IA • Trend Flow ▲";
                    score = forcaAlta;
                    tempoAvisoExtra = (modoTempo.equals("M1") && !leituraManual && seg <= 58) ? 2 : 0;
                    subMsg = tempoAvisoExtra > 0 ? "Enter within 00:02 (" + modoTempo + ")" : "Tendência Alta (" + modoTempo + ")";
                } else if (forcaBaixa >= 56 && (dirAtual == -1 || macroStr.equals("Down ▼"))) {
                    sinalBruto = "SELL";
                    patternStr = (dirAnt == 1 && dirAtual == -1) ? "IA • Pullback ▼" : "IA • Trend Flow ▼";
                    score = forcaBaixa;
                    tempoAvisoExtra = (modoTempo.equals("M1") && !leituraManual && seg <= 58) ? 2 : 0;
                    subMsg = tempoAvisoExtra > 0 ? "Enter within 00:02 (" + modoTempo + ")" : "Tendência Baixa (" + modoTempo + ")";
                }
            }
        }

        // Validacao rapida em 2 frames
        if (!sinalBruto.equals("AGUARDAR")) {
            if (sinalBruto.equals(candidatoSinal)) {
                framesConfirmados++;
            } else {
                candidatoSinal = sinalBruto;
                framesConfirmados = 1;
            }
        } else {
            candidatoSinal = "";
            framesConfirmados = 0;
        }

        int metaFrames = leituraManual ? 2 : FRAMES_NECESSARIOS_AUTO;
        boolean confirmadoFinal = (!sinalBruto.equals("AGUARDAR") && framesConfirmados >= metaFrames && score > 50);

        if (leituraManual && passoManual < 2) {
            txtTrend.setText(macroStr);
            txtLastCandle.setText(dirAtual == 1 ? "Bullish" : (dirAtual == -1 ? "Bearish" : "--"));
            txtPattern.setText(patternStr);
            txtQuality.setText(framesConfirmados + "/2");
            return;
        }

        txtTrend.setText(macroStr);
        txtLastCandle.setText(dirAtual == 1 ? "Bullish" : (dirAtual == -1 ? "Bearish" : "--"));
        txtPattern.setText(patternStr);
        txtQuality.setText(confirmadoFinal ? "High (" + score + "%)" : (spikeExtremo ? "Spike" : "Live IA"));

        // Atualiza barra de forca continuamente com a probabilidade da IA mesmo fora do painel!
        int parcialAtual = Math.max(forcaAlta, forcaBaixa);
        barraForca.setProgress(confirmadoFinal ? score : parcialAtual);
        txtForcaValor.setText((confirmadoFinal ? score : parcialAtual) + "%");

        if (confirmadoFinal) {
            sinalTravado = true;
            segundosRestantes = tempoTravaAtual + tempoAvisoExtra;
            ultimaDirecaoOperada = sinalBruto;
            precoYEntrada = atualY;
            aguardandoResultadoAuto = true;

            txtLiveScan.setText("SINAL IA CONFIRMADO • TRAVADO");

            if (sinalBruto.equals("BUY")) {
                visorBox.setBackground(criarGradiente("#00C853", "#00E676", "#69F0AE", 12));
                txtPrincipal.setText("BUY  ▲  " + score + "%");
                txtPrincipal.setTextColor(Color.BLACK);
                txtSub.setTextColor(Color.BLACK);
            } else {
                visorBox.setBackground(criarGradiente("#B71C1C", "#FF5252", "#FF8A80", 12));
                txtPrincipal.setText("SELL  ▼  " + score + "%");
                txtPrincipal.setTextColor(Color.WHITE);
                txtSub.setTextColor(Color.WHITE);
            }
            txtSub.setText(subMsg);

            // Se a chave Gemini API estiver preenchida, consulta a IA Cloud em paralelo para enriquecer o diagnostico!
            if (iaOnlineAtiva && !GEMINI_API_KEY.isEmpty() && !iaOcupada) {
                consultarGeminiVisionOnline(tela, areaX, areaY, areaW, areaH, sinalBruto);
            }
        } else {
            visorBox.setBackground(criarCard("#161E28", "#2B3440", 12));
            if (spikeExtremo) {
                txtPrincipal.setText("ALTA VOLATILIDADE");
                txtSub.setText("Vela esticada • Aguardando estabilidade");
            } else if (framesConfirmados > 0) {
                txtPrincipal.setText("VALIDANDO (" + framesConfirmados + "/" + metaFrames + ")");
                txtSub.setText("Confirmando leitura IA...");
            } else {
                String viesAtual = forcaAlta > forcaBaixa ? ("VIÉS ALTA " + forcaAlta + "%") : ("VIÉS BAIXA " + forcaBaixa + "%");
                txtPrincipal.setText(leituraManual ? viesAtual : ("SCAN (" + seg + "s)"));
                txtSub.setText(modoTempo.equals("M1")
                        ? (viesAtual + " • Gatilho aos :52s")
                        : (viesAtual + " • Monitorando " + modoTempo));
            }
            txtPrincipal.setTextColor(Color.parseColor("#FFD600"));
            txtSub.setTextColor(Color.parseColor("#90A4AE"));
        }
    }

    private void consultarGeminiVisionOnline(Bitmap telaFull, int x, int y, int w, int h, String direcaoLocal) {
        iaOcupada = true;
        try {
            Bitmap crop = Bitmap.createBitmap(telaFull, x, y, w, h);
            Bitmap scaled = Bitmap.createScaledBitmap(crop, 480, 270, true);
            crop.recycle();

            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            scaled.compress(Bitmap.CompressFormat.JPEG, 65, baos);
            scaled.recycle();
            final String base64Img = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);

            iaExecutor.execute(() -> {
                try {
                    URL url = new URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=" + GEMINI_API_KEY);
                    HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                    conn.setRequestMethod("POST");
                    conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                    conn.setConnectTimeout(4000);
                    conn.setReadTimeout(5000);
                    conn.setDoOutput(true);

                    String prompt = "Analise este grafico de velas (" + modoTempo + "). Responda apenas em 3 palavras: BUY ou SELL, padrao grafico e confianca %. Ex: BUY Pullback 82%";
                    JSONObject textPart = new JSONObject().put("text", prompt);
                    JSONObject inlineData = new JSONObject()
                            .put("mime_type", "image/jpeg")
                            .put("data", base64Img);
                    JSONObject imagePart = new JSONObject().put("inline_data", inlineData);
                    JSONArray parts = new JSONArray().put(textPart).put(imagePart);
                    JSONObject content = new JSONObject().put("parts", parts);
                    JSONObject payload = new JSONObject().put("contents", new JSONArray().put(content));

                    try (OutputStream os = conn.getOutputStream()) {
                        os.write(payload.toString().getBytes(StandardCharsets.UTF_8));
                    }

                    if (conn.getResponseCode() == 200) {
                        BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                        StringBuilder sb = new StringBuilder();
                        String line;
                        while ((line = br.readLine()) != null) sb.append(line);
                        JSONObject resp = new JSONObject(sb.toString());
                        String iaTexto = resp.getJSONArray("candidates")
                                .getJSONObject(0)
                                .getJSONObject("content")
                                .getJSONArray("parts")
                                .getJSONObject(0)
                                .getString("text").trim();

                        handler.post(() -> {
                            txtPattern.setText("IA: " + iaTexto);
                            txtQuality.setText("Cloud IA ✓");
                        });
                    }
                    conn.disconnect();
                } catch (Exception ignored) {
                } finally {
                    iaOcupada = false;
                }
            });
        } catch (Exception e) {
            iaOcupada = false;
        }
    }

    @Override
    public void onDestroy() {
        escaneandoAuto = false;
        sinalTravado = false;
        iaExecutor.shutdownNow();
        if (rootView != null && windowManager != null) windowManager.removeView(rootView);
        if (virtualDisplay != null) virtualDisplay.release();
        if (mediaProjection != null) mediaProjection.stop();
        super.onDestroy();
    }
}
