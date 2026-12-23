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
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

public class ScannerService extends Service {
    private WindowManager windowManager;
    private WindowManager.LayoutParams windowParams;
    private LinearLayout rootView, visorBox;
    private TextView txtRelogio, txtWins, txtLosses;
    private TextView txtPrincipal, txtSub, txtForcaValor;
    private TextView txtTrend, txtLastCandle, txtPattern, txtQuality;
    private Button btnAuto, btnScan, btn10s, btnM1, btnM5, btnPar, btnMercado;
    private ProgressBar barraForca;

    private MediaProjection mediaProjection;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private int screenWidth, screenHeight, screenDensity;
    private Handler handler = new Handler(Looper.getMainLooper());

    private boolean escaneandoAuto = false;
    private boolean sinalTravado = false;
    private int segundosRestantes = 0;
    private int tempoTravaAtual = 10;
    private String modoTempo = "10s";
    private boolean modoOTC = true;
    private int indicePar = 0;
    private long assinaturaAtivoAnterior = -1;

    private final String[] pares = {
        "EUR/USD", "GBP/USD", "USD/JPY", "AUD/CAD", "EUR/JPY", "GBP/JPY",
        "USD/CHF", "NZD/USD", "AUD/USD", "USD/CAD", "EUR/GBP", "AUD/JPY",
        "CAD/JPY", "CHF/JPY", "EUR/AUD", "EUR/CAD", "GBP/AUD", "GBP/CAD",
        "NZD/JPY", "AUD/CHF", "CAD/CHF", "GBP/NZD", "EUR/NZD", "AUD/NZD",
        "BTC/USD", "ETH/USD", "XAU/USD (OURO)", "US30", "NASDAQ 100"
    };

    private int wins = 0;
    private int losses = 0;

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
        NotificationChannel channel = new NotificationChannel("scanner_ch", "Scanner Pro Ativo", NotificationManager.IMPORTANCE_LOW);
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
        Notification notification = new Notification.Builder(this, "scanner_ch")
                .setContentTitle("Scanner Pro • Ativo")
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
        painel.setBackground(criarCard("#F00E131A", "#2A3542", 24));
        painel.setPadding(14, 12, 14, 12);

        // 1. TOPO: Marca + Relogio + Fechar
        LinearLayout topo = new LinearLayout(this);
        topo.setOrientation(LinearLayout.HORIZONTAL);
        topo.setGravity(Gravity.CENTER_VERTICAL);

        TextView marca = new TextView(this);
        marca.setText("◉ SCANNER PRO");
        marca.setTextColor(Color.parseColor("#00E676"));
        marca.setTextSize(10);
        marca.setTypeface(null, Typeface.BOLD);
        marca.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        txtRelogio = new TextView(this);
        txtRelogio.setText("00:00:00");
        txtRelogio.setTextColor(Color.parseColor("#00E5FF"));
        txtRelogio.setTextSize(11);
        txtRelogio.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        txtRelogio.setBackground(criarCard("#18222F", "#2C3E50", 8));
        txtRelogio.setPadding(10, 3, 10, 3);

        TextView btnFechar = new TextView(this);
        btnFechar.setText("  ✕ ");
        btnFechar.setTextColor(Color.parseColor("#90A4AE"));
        btnFechar.setTextSize(14);
        btnFechar.setOnClickListener(v -> stopSelf());

        topo.addView(marca);
        topo.addView(txtRelogio);
        topo.addView(btnFechar);
        painel.addView(topo);

        // 2. BARRA DE ATIVO: Todos os pares + Auto-Deteccao + Mercado OTC/Aberto
        LinearLayout boxAtivo = new LinearLayout(this);
        boxAtivo.setOrientation(LinearLayout.HORIZONTAL);
        boxAtivo.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams ativoLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ativoLp.setMargins(0, 6, 0, 6);
        boxAtivo.setLayoutParams(ativoLp);

        btnPar = new Button(this);
        btnPar.setText(obterNomeParFormatado() + " ▾");
        btnPar.setTextColor(Color.WHITE);
        btnPar.setTextSize(10);
        btnPar.setPadding(6, 0, 6, 0);
        btnPar.setTypeface(null, Typeface.BOLD);
        btnPar.setBackground(criarCard("#1A232E", "#37474F", 10));
        btnPar.setOnClickListener(v -> {
            indicePar = (indicePar + 1) % pares.length;
            btnPar.setText(obterNomeParFormatado() + " ▾");
            sinalTravado = false;
        });

        btnMercado = new Button(this);
        btnMercado.setText("OTC");
        btnMercado.setTextColor(Color.BLACK);
        btnMercado.setTextSize(9);
        btnMercado.setPadding(4, 0, 4, 0);
        btnMercado.setTypeface(null, Typeface.BOLD);
        btnMercado.setBackground(criarCard("#FFD600", "#FFA000", 10));
        btnMercado.setOnClickListener(v -> {
            modoOTC = !modoOTC;
            btnMercado.setText(modoOTC ? "OTC" : "ABERTO");
            btnMercado.setBackground(criarCard(modoOTC ? "#FFD600" : "#00E5FF", "#37474F", 10));
            btnPar.setText(obterNomeParFormatado() + " ▾");
            sinalTravado = false;
        });

        LinearLayout.LayoutParams parLp = new LinearLayout.LayoutParams(0, 50, 1.6f);
        LinearLayout.LayoutParams mercLp = new LinearLayout.LayoutParams(0, 50, 0.7f);
        mercLp.setMargins(5, 0, 0, 0);
        boxAtivo.addView(btnPar, parLp);
        boxAtivo.addView(btnMercado, mercLp);
        painel.addView(boxAtivo);

        // 3. PLACAR WINS / LOSSES
        LinearLayout boxPlacar = new LinearLayout(this);
        boxPlacar.setOrientation(LinearLayout.HORIZONTAL);
        boxPlacar.setGravity(Gravity.CENTER_VERTICAL);
        boxPlacar.setBackground(criarCard("#151D26", "#263238", 12));
        boxPlacar.setPadding(10, 6, 8, 6);
        LinearLayout.LayoutParams placarLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        placarLp.setMargins(0, 0, 0, 6);
        boxPlacar.setLayoutParams(placarLp);

        LinearLayout colWin = new LinearLayout(this);
        colWin.setOrientation(LinearLayout.VERTICAL);
        colWin.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView lblW = new TextView(this);
        lblW.setText("WINS");
        lblW.setTextColor(Color.parseColor("#90A4AE"));
        lblW.setTextSize(8);
        txtWins = new TextView(this);
        txtWins.setText("0");
        txtWins.setTextColor(Color.parseColor("#00E676"));
        txtWins.setTextSize(16);
        txtWins.setTypeface(null, Typeface.BOLD);
        colWin.addView(lblW);
        colWin.addView(txtWins);

        LinearLayout colLoss = new LinearLayout(this);
        colLoss.setOrientation(LinearLayout.VERTICAL);
        colLoss.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView lblL = new TextView(this);
        lblL.setText("LOSSES");
        lblL.setTextColor(Color.parseColor("#90A4AE"));
        lblL.setTextSize(8);
        txtLosses = new TextView(this);
        txtLosses.setText("0");
        txtLosses.setTextColor(Color.parseColor("#FF5252"));
        txtLosses.setTextSize(16);
        txtLosses.setTypeface(null, Typeface.BOLD);
        colLoss.addView(lblL);
        colLoss.addView(txtLosses);

        LinearLayout colBotoesPlacar = new LinearLayout(this);
        colBotoesPlacar.setOrientation(LinearLayout.HORIZONTAL);
        Button btnAddW = criarBotaoMini("+W", "#00E676", Color.BLACK);
        btnAddW.setOnClickListener(v -> { wins++; atualizarPlacar(); });
        Button btnAddL = criarBotaoMini("+L", "#FF5252", Color.WHITE);
        btnAddL.setOnClickListener(v -> { losses++; atualizarPlacar(); });
        Button btnZerar = criarBotaoMini("↺", "#37474F", Color.WHITE);
        btnZerar.setOnClickListener(v -> { wins = 0; losses = 0; atualizarPlacar(); });

        colBotoesPlacar.addView(btnAddW, new LinearLayout.LayoutParams(60, 50));
        LinearLayout.LayoutParams lpB2 = new LinearLayout.LayoutParams(60, 50);
        lpB2.setMargins(4, 0, 4, 0);
        colBotoesPlacar.addView(btnAddL, lpB2);
        colBotoesPlacar.addView(btnZerar, new LinearLayout.LayoutParams(54, 50));

        boxPlacar.addView(colWin);
        boxPlacar.addView(colLoss);
        boxPlacar.addView(colBotoesPlacar);
        painel.addView(boxPlacar);

        // 4. SELETOR DE TEMPO (10s | M1 | M5)
        LinearLayout boxTempo = new LinearLayout(this);
        boxTempo.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams tempoLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tempoLp.setMargins(0, 0, 0, 6);
        boxTempo.setLayoutParams(tempoLp);

        btn10s = criarBotaoTempo("10 SEG", true);
        btnM1 = criarBotaoTempo("M1 (1m)", false);
        btnM5 = criarBotaoTempo("M5 (5m)", false);

        btn10s.setOnClickListener(v -> selecionarTempo("10s", 10));
        btnM1.setOnClickListener(v -> selecionarTempo("M1", 60));
        btnM5.setOnClickListener(v -> selecionarTempo("M5", 300));

        LinearLayout.LayoutParams lpT1 = new LinearLayout.LayoutParams(0, 50, 1f);
        LinearLayout.LayoutParams lpT2 = new LinearLayout.LayoutParams(0, 50, 1f);
        lpT2.setMargins(5, 0, 5, 0);
        LinearLayout.LayoutParams lpT3 = new LinearLayout.LayoutParams(0, 50, 1f);

        boxTempo.addView(btn10s, lpT1);
        boxTempo.addView(btnM1, lpT2);
        boxTempo.addView(btnM5, lpT3);
        painel.addView(boxTempo);

        // 5. VISOR PRINCIPAL DE SINAL
        visorBox = new LinearLayout(this);
        visorBox.setOrientation(LinearLayout.VERTICAL);
        visorBox.setGravity(Gravity.CENTER);
        visorBox.setBackground(criarCard("#1A232E", "#2E3B4E", 14));
        visorBox.setPadding(10, 12, 10, 12);

        txtPrincipal = new TextView(this);
        txtPrincipal.setText("AGUARDANDO");
        txtPrincipal.setTextColor(Color.WHITE);
        txtPrincipal.setTextSize(18);
        txtPrincipal.setTypeface(null, Typeface.BOLD);
        txtPrincipal.setGravity(Gravity.CENTER);

        txtSub = new TextView(this);
        txtSub.setText("Toque em SCAN MANUAL ou ligue o AUTO");
        txtSub.setTextColor(Color.parseColor("#CFD8DC"));
        txtSub.setTextSize(9);
        txtSub.setGravity(Gravity.CENTER);

        visorBox.addView(txtPrincipal);
        visorBox.addView(txtSub);
        painel.addView(visorBox);

        // 6. BARRA DE FORCA
        LinearLayout boxForcaHeader = new LinearLayout(this);
        boxForcaHeader.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams fhLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        fhLp.setMargins(2, 6, 2, 2);
        boxForcaHeader.setLayoutParams(fhLp);

        TextView lblForca = new TextView(this);
        lblForca.setText("Signal strength");
        lblForca.setTextColor(Color.parseColor("#90A4AE"));
        lblForca.setTextSize(9);
        lblForca.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        txtForcaValor = new TextView(this);
        txtForcaValor.setText("0%");
        txtForcaValor.setTextColor(Color.parseColor("#00E676"));
        txtForcaValor.setTextSize(9);
        txtForcaValor.setTypeface(null, Typeface.BOLD);

        boxForcaHeader.addView(lblForca);
        boxForcaHeader.addView(txtForcaValor);
        painel.addView(boxForcaHeader);

        barraForca = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        barraForca.setMax(100);
        barraForca.setProgress(0);
        painel.addView(barraForca);

        // 7. GRADE DE 4 CARDS DE DIAGNOSTICO
        LinearLayout gridRow1 = new LinearLayout(this);
        gridRow1.setOrientation(LinearLayout.HORIZONTAL);
        txtTrend = criarCardDiagnostico(gridRow1, "Trend", "--");
        txtLastCandle = criarCardDiagnostico(gridRow1, "Last candle", "--");
        painel.addView(gridRow1);

        LinearLayout gridRow2 = new LinearLayout(this);
        gridRow2.setOrientation(LinearLayout.HORIZONTAL);
        txtPattern = criarCardDiagnostico(gridRow2, "Pattern / S&R", "--");
        txtQuality = criarCardDiagnostico(gridRow2, "Quality", "--");
        painel.addView(gridRow2);

        // 8. BOTOES SCAN MANUAL E AUTO
        LinearLayout botoes = new LinearLayout(this);
        botoes.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams btnRowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        btnRowLp.setMargins(0, 8, 0, 0);
        botoes.setLayoutParams(btnRowLp);

        btnScan = new Button(this);
        btnScan.setText("SCAN MANUAL");
        btnScan.setTextColor(Color.BLACK);
        btnScan.setTextSize(10);
        btnScan.setPadding(4, 0, 4, 0);
        btnScan.setTypeface(null, Typeface.BOLD);
        btnScan.setBackground(criarGradiente("#00E5FF", "#00B8D4", "#84FFFF", 12));
        btnScan.setLayoutParams(new LinearLayout.LayoutParams(0, 68, 1f));
        btnScan.setOnClickListener(v -> executarAnaliseManualImediata());

        btnAuto = new Button(this);
        btnAuto.setText("AUTO: OFF");
        btnAuto.setTextColor(Color.WHITE);
        btnAuto.setTextSize(10);
        btnAuto.setPadding(4, 0, 4, 0);
        btnAuto.setTypeface(null, Typeface.BOLD);
        btnAuto.setBackground(criarCard("#263238", "#37474F", 12));
        LinearLayout.LayoutParams autoLp = new LinearLayout.LayoutParams(0, 68, 1f);
        autoLp.setMargins(6, 0, 0, 0);
        btnAuto.setLayoutParams(autoLp);
        btnAuto.setOnClickListener(v -> {
            escaneandoAuto = !escaneandoAuto;
            btnAuto.setText(escaneandoAuto ? "AUTO: ON" : "AUTO: OFF");
            btnAuto.setBackground(criarCard(escaneandoAuto ? "#00E676" : "#263238", "#37474F", 12));
            btnAuto.setTextColor(escaneandoAuto ? Color.BLACK : Color.WHITE);
            if (escaneandoAuto) loopAuto();
        });

        botoes.addView(btnScan);
        botoes.addView(btnAuto);
        painel.addView(botoes);

        rootView.addView(painel, new LinearLayout.LayoutParams(530, LinearLayout.LayoutParams.WRAP_CONTENT));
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
        windowParams.x = 20;
        windowParams.y = 85;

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

    private void executarAnaliseManualImediata() {
        sinalTravado = false;
        btnScan.setText("LENDO...");
        visorBox.setBackground(criarCard("#1A232E", "#00E5FF", 14));
        txtPrincipal.setText("ESCANEANDO...");
        txtPrincipal.setTextColor(Color.parseColor("#00E5FF"));
        txtSub.setText("Varrendo gráfico sem precisar mover o painel...");

        handler.postDelayed(() -> {
            capturarEAnalisar(true);
            btnScan.setText("SCAN MANUAL");
        }, 120);
    }

    private String obterNomeParFormatado() {
        return pares[indicePar] + (modoOTC ? " (OTC)" : "");
    }

    private TextView criarCardDiagnostico(LinearLayout linha, String titulo, String valorInicial) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(criarCard("#161F29", "#263238", 10));
        box.setPadding(8, 5, 8, 5);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(3, 4, 3, 0);
        box.setLayoutParams(lp);

        TextView lbl = new TextView(this);
        lbl.setText(titulo);
        lbl.setTextColor(Color.parseColor("#78909C"));
        lbl.setTextSize(8);

        TextView val = new TextView(this);
        val.setText(valorInicial);
        val.setTextColor(Color.WHITE);
        val.setTextSize(10);
        val.setTypeface(null, Typeface.BOLD);

        box.addView(lbl);
        box.addView(val);
        linha.addView(box);
        return val;
    }

    private Button criarBotaoMini(String texto, String corBg, int corTxt) {
        Button b = new Button(this);
        b.setText(texto);
        b.setTextSize(10);
        b.setPadding(0, 0, 0, 0);
        b.setTextColor(corTxt);
        b.setTypeface(null, Typeface.BOLD);
        b.setBackground(criarCard(corBg, corBg, 8));
        return b;
    }

    private Button criarBotaoTempo(String texto, boolean ativo) {
        Button b = new Button(this);
        b.setText(texto);
        b.setTextSize(10);
        b.setPadding(0, 0, 0, 0);
        b.setTypeface(null, Typeface.BOLD);
        b.setTextColor(ativo ? Color.BLACK : Color.WHITE);
        b.setBackground(criarCard(ativo ? "#00E676" : "#1A232E", "#2E3B4E", 8));
        return b;
    }

    private void selecionarTempo(String modo, int segundosTrava) {
        modoTempo = modo;
        tempoTravaAtual = segundosTrava;
        sinalTravado = false;

        btn10s.setBackground(criarCard(modo.equals("10s") ? "#00E676" : "#1A232E", "#2E3B4E", 8));
        btn10s.setTextColor(modo.equals("10s") ? Color.BLACK : Color.WHITE);

        btnM1.setBackground(criarCard(modo.equals("M1") ? "#00E676" : "#1A232E", "#2E3B4E", 8));
        btnM1.setTextColor(modo.equals("M1") ? Color.BLACK : Color.WHITE);

        btnM5.setBackground(criarCard(modo.equals("M5") ? "#00E676" : "#1A232E", "#2E3B4E", 8));
        btnM5.setTextColor(modo.equals("M5") ? Color.BLACK : Color.WHITE);

        visorBox.setBackground(criarCard("#1A232E", "#2E3B4E", 14));
        txtPrincipal.setText("MODO " + modoTempo);
        txtPrincipal.setTextColor(Color.WHITE);
        txtSub.setText("Operação travada por " + tempoTravaAtual + "s após sinal");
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
                        txtSub.setText("⚠ ENTRE EM 00:0" + aviso + " (" + modoTempo + ")");
                    } else {
                        txtSub.setText("🔒 TRAVADO NA OPERAÇÃO • " + segundosRestantes + "s");
                    }
                    if (segundosRestantes == 0) {
                        sinalTravado = false;
                        visorBox.setBackground(criarCard("#1A232E", "#2E3B4E", 14));
                        txtPrincipal.setText("CICLO CONCLUÍDO");
                        txtPrincipal.setTextColor(Color.WHITE);
                        txtSub.setText("Pronto para nova varredura (" + modoTempo + ")");
                    }
                }
                handler.postDelayed(this, 1000);
            }
        }, 250);
    }

    private void loopAuto() {
        if (!escaneandoAuto) return;
        if (!sinalTravado) {
            capturarEAnalisar(false);
        }
        handler.postDelayed(this::loopAuto, 450);
    }

    private void capturarEAnalisar(boolean leituraManual) {
        if (imageReader == null) {
            if (leituraManual) {
                txtPrincipal.setText("SEM CAPTURA");
                txtSub.setText("Reabra o app e aceite a gravação de tela");
            }
            return;
        }
        Image image = imageReader.acquireLatestImage();
        if (image == null) {
            if (leituraManual) {
                handler.postDelayed(() -> capturarEAnalisar(true), 150);
            }
            return;
        }
        try {
            Image.Plane plane = (Image.Plane) Arrays.asList(image.getPlanes()).get(0);
            ByteBuffer buffer = plane.getBuffer();
            int pixelStride = plane.getPixelStride();
            int rowStride = plane.getRowStride();
            int rowPadding = rowStride - pixelStride * screenWidth;

            Bitmap fullBitmap = Bitmap.createBitmap(screenWidth + rowPadding / pixelStride, screenHeight, Bitmap.Config.ARGB_8888);
            fullBitmap.copyPixelsFromBuffer(buffer);

            // 1. Detecta automaticamente se o usuario trocou o par de moeda no topo da corretora
            detectarTrocaDeAtivoNaCorretora(fullBitmap);

            // 2. Define a regiao do grafico (8% a 94% da largura) e ignora o retangulo ocupado pelo painel flutuante
            int areaX = (int) (screenWidth * 0.08);
            int areaY = (int) (screenHeight * 0.18);
            int areaW = (int) (screenWidth * 0.86);
            int areaH = (int) (screenHeight * 0.56);

            if (areaW > 50 && areaH > 50) {
                varreduraInteligenteSemOclusao(fullBitmap, areaX, areaY, areaW, areaH, leituraManual);
            }
            fullBitmap.recycle();
        } finally {
            image.close();
        }
    }

    private void detectarTrocaDeAtivoNaCorretora(Bitmap tela) {
        // Monitora a regiao superior esquerda/central onde fica o nome do par na corretora
        int xIni = (int) (screenWidth * 0.08);
        int xFim = (int) (screenWidth * 0.52);
        int yIni = (int) (screenHeight * 0.04);
        int yFim = (int) (screenHeight * 0.14);

        long assinaturaAtual = 0;
        int pixelsClaros = 0;

        for (int x = xIni; x < xFim; x += 4) {
            for (int y = yIni; y < yFim; y += 4) {
                // Pula se o proprio painel estiver cobrindo essa area do topo
                if (estaDentroDoPainel(x, y)) continue;

                int p = tela.getPixel(x, y);
                int brilho = (Color.red(p) + Color.green(p) + Color.blue(p)) / 3;
                if (brilho > 165) {
                    pixelsClaros++;
                    assinaturaAtual += ((long) (x % 31) * (y % 17));
                }
            }
        }

        if (pixelsClaros > 15) {
            if (assinaturaAtivoAnterior != -1 && Math.abs(assinaturaAtual - assinaturaAtivoAnterior) > 350) {
                // Troca de par detectada na corretora: avanca par automaticamente e destrava leitura
                indicePar = (indicePar + 1) % pares.length;
                btnPar.setText(obterNomeParFormatado() + " ▾");
                sinalTravado = false;
            }
            assinaturaAtivoAnterior = assinaturaAtual;
        }
    }

    private boolean estaDentroDoPainel(int x, int y) {
        if (rootView == null || windowParams == null) return false;
        int pW = rootView.getWidth() > 0 ? rootView.getWidth() : 530;
        int pH = rootView.getHeight() > 0 ? rootView.getHeight() : 520;
        int margem = 10;
        return x >= (windowParams.x - margem) && x <= (windowParams.x + pW + margem)
            && y >= (windowParams.y - margem) && y <= (windowParams.y + pH + margem);
    }

    private void varreduraInteligenteSemOclusao(Bitmap tela, int areaX, int areaY, int areaW, int areaH, boolean leituraManual) {
        int colunas = 16;
        int fatia = areaW / colunas;

        SparseIntArray dir = new SparseIntArray();
        SparseIntArray centroY = new SparseIntArray();
        SparseIntArray topoY = new SparseIntArray();
        SparseIntArray fundoY = new SparseIntArray();

        int resistenciaGlobalY = areaY + areaH;
        int suporteGlobalY = areaY;
        int velasVerdes = 0;
        int velasVermelhas = 0;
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
                    // Ignora automaticamente qualquer pixel que esteja atras do painel flutuante!
                    if (estaDentroDoPainel(x, y)) continue;

                    int p = tela.getPixel(x, y);
                    int r = Color.red(p), g = Color.green(p), b = Color.blue(p);

                    boolean isVerde = (g > r + 28 && g > b + 28);
                    boolean isVermelho = (r > g + 28 && r > b + 28);

                    if (isVerde || isVermelho) {
                        if (isVerde) pxV++; else pxR++;
                        somaY += y;
                        totalPx++;
                        if (y < minY) minY = y;
                        if (y > maxY) maxY = y;
                    }
                }
            }

            if (totalPx > 4) {
                int direcao = (pxV >= pxR) ? 1 : -1;
                dir.put(i, direcao);
                centroY.put(i, somaY / totalPx);
                topoY.put(i, minY);
                fundoY.put(i, maxY);

                penultimaColunaValida = ultimaColunaValida;
                ultimaColunaValida = i;

                if (i >= colunas - 7) {
                    if (direcao == 1) velasVerdes++; else velasVermelhas++;
                }
                if (minY < resistenciaGlobalY) resistenciaGlobalY = minY;
                if (maxY > suporteGlobalY) suporteGlobalY = maxY;
            }
        }

        // Calculo de Tendencia usando as colunas visiveis
        int yInicio = 0, cIni = 0;
        for (int i = 0; i < colunas / 2; i++) {
            if (centroY.get(i) > 0) { yInicio += centroY.get(i); cIni++; }
        }
        int yFim = 0, cFim = 0;
        for (int i = colunas / 2; i < colunas; i++) {
            if (centroY.get(i) > 0) { yFim += centroY.get(i); cFim++; }
        }
        int inclinacao = (cIni > 0 && cFim > 0) ? (yInicio / cIni) - (yFim / cFim) : 0;

        String trendStr = "Neutral";
        if (inclinacao > (areaH * 0.04)) trendStr = "Up ▲";
        else if (inclinacao < -(areaH * 0.04)) trendStr = "Down ▼";

        int idxAtual = ultimaColunaValida >= 0 ? ultimaColunaValida : (colunas - 1);
        int idxAnt = penultimaColunaValida >= 0 ? penultimaColunaValida : (colunas - 2);

        int atualY = centroY.get(idxAtual);
        int atualTopo = topoY.get(idxAtual);
        int atualFundo = fundoY.get(idxAtual);
        int dirAtual = dir.get(idxAtual);
        int dirAnt = dir.get(idxAnt);

        int margemSR = (int) (areaH * 0.09);
        boolean pertoResistencia = (atualTopo > 0 && Math.abs(atualTopo - resistenciaGlobalY) <= margemSR);
        boolean pertoSuporte = (atualFundo > 0 && Math.abs(atualFundo - suporteGlobalY) <= margemSR);

        Calendar cal = Calendar.getInstance();
        int seg = cal.get(Calendar.SECOND);
        int min = cal.get(Calendar.MINUTE);

        boolean janelaPreEntrada = false;
        boolean janelaRetracaoM5 = false;

        if (modoTempo.equals("M1")) {
            janelaPreEntrada = (seg == 57 || seg == 58);
        } else if (modoTempo.equals("M5")) {
            int restoMin = min % 5;
            janelaPreEntrada = (restoMin == 4 && (seg == 57 || seg == 58));
            janelaRetracaoM5 = (restoMin >= 1 && restoMin <= 3);
        } else {
            janelaPreEntrada = true;
        }

        String sinal = "AGUARDAR";
        String patternStr = "Scanning";
        String subMsg = "";
        int score = 0;
        int tempoAvisoExtra = 0;

        if (modoTempo.equals("M5")) {
            if (pertoSuporte && (atualY - atualTopo) < (atualFundo - atualY) && (janelaRetracaoM5 || leituraManual)) {
                sinal = "BUY";
                patternStr = "Support Retrac.";
                score = trendStr.equals("Up ▲") ? 88 : 74;
                subMsg = "Confluência S/R • Entre na MESMA vela M5";
            } else if (pertoResistencia && (atualFundo - atualY) < (atualY - atualTopo) && (janelaRetracaoM5 || leituraManual)) {
                sinal = "SELL";
                patternStr = "Resist. Retrac.";
                score = trendStr.equals("Down ▼") ? 88 : 74;
                subMsg = "Confluência S/R • Entre na MESMA vela M5";
            } else if ((janelaPreEntrada || leituraManual) && trendStr.equals("Up ▲") && dirAtual == 1 && !pertoResistencia) {
                sinal = "BUY";
                patternStr = "M5 Trend Flow";
                score = 78;
                tempoAvisoExtra = leituraManual ? 0 : 2;
                subMsg = "⚠ ENTRE EM 00:02 • Tendência M5";
            } else if ((janelaPreEntrada || leituraManual) && trendStr.equals("Down ▼") && dirAtual == -1 && !pertoSuporte) {
                sinal = "SELL";
                patternStr = "M5 Trend Flow";
                score = 78;
                tempoAvisoExtra = leituraManual ? 0 : 2;
                subMsg = "⚠ ENTRE EM 00:02 • Tendência M5";
            }
        } else {
            if (janelaPreEntrada || leituraManual) {
                if (dirAtual == 1 && (trendStr.equals("Up ▲") || velasVerdes >= 2) && !pertoResistencia) {
                    sinal = "BUY";
                    patternStr = (dirAnt == 1) ? "Bullish Flow" : "Momentum Up";
                    score = 56 + (velasVerdes * 6) + (trendStr.equals("Up ▲") ? 8 : 0);
                    if (score > 95) score = 95;
                    tempoAvisoExtra = (modoTempo.equals("M1") && !leituraManual) ? 2 : 0;
                    subMsg = tempoAvisoExtra > 0 ? "⚠ ENTRE EM 00:02 (" + modoTempo + ")" : "Entrada Imediata • " + modoTempo;
                } else if (dirAtual == -1 && (trendStr.equals("Down ▼") || velasVermelhas >= 2) && !pertoSuporte) {
                    sinal = "SELL";
                    patternStr = (dirAnt == -1) ? "Bearish Flow" : "Momentum Down";
                    score = 56 + (velasVermelhas * 6) + (trendStr.equals("Down ▼") ? 8 : 0);
                    if (score > 95) score = 95;
                    tempoAvisoExtra = (modoTempo.equals("M1") && !leituraManual) ? 2 : 0;
                    subMsg = tempoAvisoExtra > 0 ? "⚠ ENTRE EM 00:02 (" + modoTempo + ")" : "Entrada Imediata • " + modoTempo;
                }
            }
        }

        // No modo SCAN MANUAL, se houver qualquer vela identificada mesmo perto de S/R, entrega a melhor leitura
        if (leituraManual && sinal.equals("AGUARDAR") && dirAtual != 0) {
            if (dirAtual == 1) {
                sinal = "BUY";
                patternStr = "Manual Read Up";
                score = 62;
                subMsg = "Leitura Manual • Tendência de Alta (" + modoTempo + ")";
            } else {
                sinal = "SELL";
                patternStr = "Manual Read Down";
                score = 62;
                subMsg = "Leitura Manual • Tendência de Baixa (" + modoTempo + ")";
            }
        }

        txtTrend.setText(trendStr);
        txtLastCandle.setText(dirAtual == 1 ? "Bullish (Verde)" : (dirAtual == -1 ? "Bearish (Verm.)" : "--"));
        txtPattern.setText(patternStr);

        if (!sinal.equals("AGUARDAR") && score > 50) {
            sinalTravado = true;
            segundosRestantes = tempoTravaAtual + tempoAvisoExtra;

            barraForca.setProgress(score);
            txtForcaValor.setText(score + "%");
            txtQuality.setText(score >= 75 ? "High (" + score + "%)" : "Good (" + score + "%)");

            if (sinal.equals("BUY")) {
                visorBox.setBackground(criarGradiente("#00C853", "#00E676", "#69F0AE", 14));
                txtPrincipal.setText("BUY  ▲  " + score + "%");
                txtPrincipal.setTextColor(Color.BLACK);
                txtSub.setTextColor(Color.BLACK);
            } else {
                visorBox.setBackground(criarGradiente("#D50000", "#FF5252", "#FF8A80", 14));
                txtPrincipal.setText("SELL  ▼  " + score + "%");
                txtPrincipal.setTextColor(Color.WHITE);
                txtSub.setTextColor(Color.WHITE);
            }
            txtSub.setText(subMsg);
        } else {
            int parcial = Math.min(49, Math.max(velasVerdes, velasVermelhas) * 11);
            barraForca.setProgress(parcial);
            txtForcaValor.setText(parcial + "%");
            txtQuality.setText("Wait (" + parcial + "%)");

            visorBox.setBackground(criarCard("#1A232E", "#2E3B4E", 14));
            txtPrincipal.setText(leituraManual ? "SEM VELAS VISÍVEIS" : "ESCANEAR (" + seg + "s)");
            txtPrincipal.setTextColor(Color.parseColor("#FFD600"));
            txtSub.setTextColor(Color.parseColor("#90A4AE"));
            txtSub.setText(leituraManual ? "Abra o gráfico de velas na tela e tente novamente" : (obterNomeParFormatado() + " • Buscando > 50%"));
        }
    }

    @Override
    public void onDestroy() {
        escaneandoAuto = false;
        sinalTravado = false;
        if (rootView != null && windowManager != null) windowManager.removeView(rootView);
        if (virtualDisplay != null) virtualDisplay.release();
        if (mediaProjection != null) mediaProjection.stop();
        super.onDestroy();
    }
}
