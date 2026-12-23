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
    private TextView txtRelogio, txtStatusAtivo, txtWins, txtLosses;
    private TextView txtPrincipal, txtSub, txtForcaValor;
    private TextView txtTrend, txtLastCandle, txtPattern, txtQuality;
    private Button btnAuto, btnScan, btn10s, btnM1, btnM5;
    private ProgressBar barraForca;

    private MediaProjection mediaProjection;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private int screenWidth, screenHeight, screenDensity;
    private Handler handler = new Handler(Looper.getMainLooper());

    private boolean escaneandoAuto = false;
    private boolean sinalTravado = false;
    private int segundosRestantes = 0;
    private int tempoTravaAtual = 60;
    private String modoTempo = "M1";

    // Controle automatico de Win / Loss ao final da operacao
    private String ultimaDirecaoOperada = "";
    private int precoYEntrada = 0;
    private boolean aguardandoResultadoAuto = false;
    private int wins = 0;
    private int losses = 0;

    // Deteccao automatica de mudanca de ativo na corretora
    private long assinaturaAtivoAnterior = -1;
    private int contadorTrocaAtivo = 0;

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
        painel.setBackground(criarCard("#F20E131A", "#2A3542", 24));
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

        // 2. INDICADOR DE SINCRONIA COM O ATIVO DA CORRETORA (Sem lista manual de pares)
        txtStatusAtivo = new TextView(this);
        txtStatusAtivo.setText("⚡ SINCRONIZADO COM A CORRETORA");
        txtStatusAtivo.setTextColor(Color.parseColor("#80D8FF"));
        txtStatusAtivo.setTextSize(9);
        txtStatusAtivo.setTypeface(null, Typeface.BOLD);
        txtStatusAtivo.setGravity(Gravity.CENTER);
        txtStatusAtivo.setBackground(criarCard("#141D26", "#263238", 8));
        txtStatusAtivo.setPadding(8, 5, 8, 5);
        LinearLayout.LayoutParams syncLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        syncLp.setMargins(0, 6, 0, 6);
        txtStatusAtivo.setLayoutParams(syncLp);
        painel.addView(txtStatusAtivo);

        // 3. PLACAR AUTOMATICO DE VITORIAS / DERROTAS + BOTAO APAGAR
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
        lblW.setText("VITÓRIAS");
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
        lblL.setText("DERROTAS");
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
        Button btnZerar = criarBotaoMini("APAGAR", "#37474F", Color.WHITE);
        btnZerar.setOnClickListener(v -> {
            wins = 0;
            losses = 0;
            aguardandoResultadoAuto = false;
            atualizarPlacar();
        });

        colBotoesPlacar.addView(btnAddW, new LinearLayout.LayoutParams(54, 50));
        LinearLayout.LayoutParams lpB2 = new LinearLayout.LayoutParams(54, 50);
        lpB2.setMargins(4, 0, 4, 0);
        colBotoesPlacar.addView(btnAddL, lpB2);
        colBotoesPlacar.addView(btnZerar, new LinearLayout.LayoutParams(86, 50));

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

        btn10s = criarBotaoTempo("10 SEG", false);
        btnM1 = criarBotaoTempo("M1 (Tend.)", true);
        btnM5 = criarBotaoTempo("M5 (S/R)", false);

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
        txtSub.setText("M1: Seguidor Tendência • M5: Retração S/R");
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
        lblForca.setText("Assertividade estimada");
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
        txtTrend = criarCardDiagnostico(gridRow1, "Tendência", "--");
        txtLastCandle = criarCardDiagnostico(gridRow1, "Vela Atual", "--");
        painel.addView(gridRow1);

        LinearLayout gridRow2 = new LinearLayout(this);
        gridRow2.setOrientation(LinearLayout.HORIZONTAL);
        txtPattern = criarCardDiagnostico(gridRow2, "Estratégia", "--");
        txtQuality = criarCardDiagnostico(gridRow2, "Filtro Ruído", "--");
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
        aguardandoResultadoAuto = false;
        btnScan.setText("LENDO...");
        visorBox.setBackground(criarCard("#1A232E", "#00E5FF", 14));
        txtPrincipal.setText("ANALISANDO...");
        txtPrincipal.setTextColor(Color.parseColor("#00E5FF"));
        txtSub.setText("Filtrando ruídos e lendo velas...");

        handler.postDelayed(() -> {
            capturarEAnalisar(true);
            btnScan.setText("SCAN MANUAL");
        }, 120);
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
        b.setTextSize(9);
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
        aguardandoResultadoAuto = false;

        btn10s.setBackground(criarCard(modo.equals("10s") ? "#00E676" : "#1A232E", "#2E3B4E", 8));
        btn10s.setTextColor(modo.equals("10s") ? Color.BLACK : Color.WHITE);

        btnM1.setBackground(criarCard(modo.equals("M1") ? "#00E676" : "#1A232E", "#2E3B4E", 8));
        btnM1.setTextColor(modo.equals("M1") ? Color.BLACK : Color.WHITE);

        btnM5.setBackground(criarCard(modo.equals("M5") ? "#00E676" : "#1A232E", "#2E3B4E", 8));
        btnM5.setTextColor(modo.equals("M5") ? Color.BLACK : Color.WHITE);

        visorBox.setBackground(criarCard("#1A232E", "#2E3B4E", 14));
        txtPrincipal.setText("MODO " + modoTempo);
        txtPrincipal.setTextColor(Color.WHITE);
        txtSub.setText(modo.equals("M5")
                ? "Buscando Suporte/Resistência e Retração"
                : "Seguidor de Tendência (Anti-Ruído Ativo)");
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
                        txtSub.setText("🔒 OPERAÇÃO EM ANDAMENTO • " + segundosRestantes + "s");
                    }
                    if (segundosRestantes == 0) {
                        sinalTravado = false;
                        if (aguardandoResultadoAuto) {
                            verificarResultadoOperacaoAutomatico();
                        } else {
                            visorBox.setBackground(criarCard("#1A232E", "#2E3B4E", 14));
                            txtPrincipal.setText("CICLO ENCERRADO");
                            txtPrincipal.setTextColor(Color.WHITE);
                            txtSub.setText("Buscando próxima oportunidade (" + modoTempo + ")");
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

            // Le a posicao Y atual do preco na ponta direita do grafico
            int areaX = (int) (screenWidth * 0.72);
            int areaFimX = (int) (screenWidth * 0.92);
            int areaY = (int) (screenHeight * 0.18);
            int areaFimY = (int) (screenHeight * 0.74);

            int somaY = 0, totalPx = 0;
            for (int x = areaX; x < areaFimX; x += 2) {
                for (int y = areaY; y < areaFimY; y += 2) {
                    if (estaDentroDoPainel(x, y)) continue;
                    int p = tela.getPixel(x, y);
                    int r = Color.red(p), g = Color.green(p), b = Color.blue(p);
                    if ((g > r + 28 && g > b + 28) || (r > g + 28 && r > b + 28)) {
                        somaY += y;
                        totalPx++;
                    }
                }
            }
            tela.recycle();

            if (totalPx > 4 && precoYEntrada > 0) {
                int precoYSaida = somaY / totalPx;
                // No Android, Y menor = preco subiu | Y maior = preco caiu
                boolean ganhou = false;
                if (ultimaDirecaoOperada.equals("BUY") && precoYSaida < precoYEntrada - 3) {
                    ganhou = true;
                } else if (ultimaDirecaoOperada.equals("SELL") && precoYSaida > precoYEntrada + 3) {
                    ganhou = true;
                }

                if (ganhou) {
                    wins++;
                    atualizarPlacar();
                    visorBox.setBackground(criarCard("#0D2B1D", "#00E676", 14));
                    txtPrincipal.setText("WIN REGISTRADO ✓");
                    txtPrincipal.setTextColor(Color.parseColor("#00E676"));
                    txtSub.setText("Vitória contabilizada no placar");
                } else {
                    losses++;
                    atualizarPlacar();
                    visorBox.setBackground(criarCard("#2B1115", "#FF5252", 14));
                    txtPrincipal.setText("LOSS REGISTRADO ✕");
                    txtPrincipal.setTextColor(Color.parseColor("#FF5252"));
                    txtSub.setText("Derrota contabilizada no placar");
                }
            }
        } finally {
            image.close();
        }
    }

    private void loopAuto() {
        if (!escaneandoAuto) return;
        if (!sinalTravado) {
            capturarEAnalisar(false);
        }
        handler.postDelayed(this::loopAuto, 500);
    }

    private void capturarEAnalisar(boolean leituraManual) {
        if (imageReader == null) return;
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

            // 1. Detecta automaticamente se voce trocou de par/ativo na corretora
            detectarMudancaDeAtivoNaCorretora(fullBitmap);

            // 2. Varre o grafico sem precisar mover o painel
            int areaX = (int) (screenWidth * 0.08);
            int areaY = (int) (screenHeight * 0.18);
            int areaW = (int) (screenWidth * 0.86);
            int areaH = (int) (screenHeight * 0.56);

            if (areaW > 50 && areaH > 50) {
                analisarGraficoFiltrado(fullBitmap, areaX, areaY, areaW, areaH, leituraManual);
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
        int yFim = (int) (screenHeight * 0.15);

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
                txtStatusAtivo.setText("🔄 NOVO ATIVO DETECTADO (#" + contadorTrocaAtivo + ")");
                txtStatusAtivo.setTextColor(Color.parseColor("#00E676"));
            }
            assinaturaAtivoAnterior = assinaturaAtual;
        }
    }

    private boolean estaDentroDoPainel(int x, int y) {
        if (rootView == null || windowParams == null) return false;
        int pW = rootView.getWidth() > 0 ? rootView.getWidth() : 530;
        int pH = rootView.getHeight() > 0 ? rootView.getHeight() : 500;
        int margem = 8;
        return x >= (windowParams.x - margem) && x <= (windowParams.x + pW + margem)
            && y >= (windowParams.y - margem) && y <= (windowParams.y + pH + margem);
    }

    private void analisarGraficoFiltrado(Bitmap tela, int areaX, int areaY, int areaW, int areaH, boolean leituraManual) {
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
        int alternancias = 0; // Mede ruido/lateralizacao (troca constante de cor)
        int dirAnteriorLoop = 0;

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

                    boolean isVerde = (g > r + 30 && g > b + 30);
                    boolean isVermelho = (r > g + 30 && r > b + 30);

                    if (isVerde || isVermelho) {
                        if (isVerde) pxV++; else pxR++;
                        somaY += y;
                        totalPx++;
                        if (y < minY) minY = y;
                        if (y > maxY) maxY = y;
                    }
                }
            }

            if (totalPx > 5) {
                int direcao = (pxV >= pxR) ? 1 : -1;
                dir.put(i, direcao);
                centroY.put(i, somaY / totalPx);
                topoY.put(i, minY);
                fundoY.put(i, maxY);

                penultimaColunaValida = ultimaColunaValida;
                ultimaColunaValida = i;

                if (i >= colunas - 8) {
                    if (direcao == 1) velasVerdes++; else velasVermelhas++;
                    if (dirAnteriorLoop != 0 && direcao != dirAnteriorLoop) {
                        alternancias++;
                    }
                    dirAnteriorLoop = direcao;
                }
                if (i < colunas - 2) {
                    if (minY < resistenciaGlobalY) resistenciaGlobalY = minY;
                    if (maxY > suporteGlobalY) suporteGlobalY = maxY;
                }
            }
        }

        // 1. Calculo de Tendencia e Filtro Anti-Ruido (para M1 e 10s)
        int yInicio = 0, cIni = 0;
        for (int i = 0; i < colunas / 2; i++) {
            if (centroY.get(i) > 0) { yInicio += centroY.get(i); cIni++; }
        }
        int yFim = 0, cFim = 0;
        for (int i = colunas / 2; i < colunas; i++) {
            if (centroY.get(i) > 0) { yFim += centroY.get(i); cFim++; }
        }
        int inclinacao = (cIni > 0 && cFim > 0) ? (yInicio / cIni) - (yFim / cFim) : 0;

        // Considera mercado com ruido/lateral se houver muitas alternancias de cor ou inclinacao fraca
        boolean mercadoComRuido = (alternancias >= 4) || (Math.abs(inclinacao) < (areaH * 0.06));

        String trendStr = "Lateral (Ruído)";
        if (!mercadoComRuido && inclinacao >= (areaH * 0.06)) trendStr = "Alta Forte ▲";
        else if (!mercadoComRuido && inclinacao <= -(areaH * 0.06)) trendStr = "Baixa Forte ▼";

        int idxAtual = ultimaColunaValida >= 0 ? ultimaColunaValida : (colunas - 1);
        int idxAnt = penultimaColunaValida >= 0 ? penultimaColunaValida : (colunas - 2);

        int atualY = centroY.get(idxAtual);
        int atualTopo = topoY.get(idxAtual);
        int atualFundo = fundoY.get(idxAtual);
        int dirAtual = dir.get(idxAtual);
        int dirAnt = dir.get(idxAnt);

        // 2. Zonas de Suporte e Resistencia (para M5)
        int margemSR = (int) (areaH * 0.085);
        boolean pertoResistencia = (atualTopo > 0 && Math.abs(atualTopo - resistenciaGlobalY) <= margemSR);
        boolean pertoSuporte = (atualFundo > 0 && Math.abs(atualFundo - suporteGlobalY) <= margemSR);

        Calendar cal = Calendar.getInstance();
        int seg = cal.get(Calendar.SECOND);
        int min = cal.get(Calendar.MINUTE);

        boolean janelaPreEntrada = false;
        boolean janelaRetracaoM5 = false;

        if (modoTempo.equals("M1")) {
            // Apenas nos 2 segundos antes da abertura (:57 e :58) para evitar sinais no meio da vela
            janelaPreEntrada = (seg == 57 || seg == 58);
        } else if (modoTempo.equals("M5")) {
            int restoMin = min % 5;
            janelaPreEntrada = (restoMin == 4 && (seg == 57 || seg == 58));
            janelaRetracaoM5 = (restoMin >= 1 && restoMin <= 3);
        } else {
            janelaPreEntrada = true;
        }

        String sinal = "AGUARDAR";
        String estrategiaStr = "Filtrando...";
        String subMsg = "";
        int score = 0;
        int tempoAvisoExtra = 0;

        // ESTRATEGIA M5: Foco em Suporte / Resistencia + Retracao na mesma vela
        if (modoTempo.equals("M5")) {
            if (pertoSuporte && (atualY - atualTopo) < (atualFundo - atualY) && (janelaRetracaoM5 || leituraManual)) {
                sinal = "BUY";
                estrategiaStr = "Suporte + Retração";
                score = trendStr.contains("Alta") ? 88 : 76;
                subMsg = "Toque no Suporte • Entre na MESMA vela M5";
            } else if (pertoResistencia && (atualFundo - atualY) < (atualY - atualTopo) && (janelaRetracaoM5 || leituraManual)) {
                sinal = "SELL";
                estrategiaStr = "Resist. + Retração";
                score = trendStr.contains("Baixa") ? 88 : 76;
                subMsg = "Toque na Resistência • Entre na MESMA vela M5";
            } else if ((janelaPreEntrada || leituraManual) && trendStr.contains("Alta") && dirAtual == 1 && !pertoResistencia) {
                sinal = "BUY";
                estrategiaStr = "Tendência M5";
                score = 74;
                tempoAvisoExtra = leituraManual ? 0 : 2;
                subMsg = "⚠ ENTRE EM 00:02 • Fluxo M5";
            } else if ((janelaPreEntrada || leituraManual) && trendStr.contains("Baixa") && dirAtual == -1 && !pertoSuporte) {
                sinal = "SELL";
                estrategiaStr = "Tendência M5";
                score = 74;
                tempoAvisoExtra = leituraManual ? 0 : 2;
                subMsg = "⚠ ENTRE EM 00:02 • Fluxo M5";
            }
        } else {
            // ESTRATEGIA M1 E 10s: Seguidor de Tendencia Rigoroso (bloqueia ruido e alternancia)
            if ((janelaPreEntrada || leituraManual) && !mercadoComRuido) {
                if (trendStr.contains("Alta") && dirAtual == 1 && dirAnt == 1 && velasVerdes >= 4 && !pertoResistencia) {
                    sinal = "BUY";
                    estrategiaStr = "Seguidor Tend. Alta";
                    score = 62 + (velasVerdes * 4);
                    if (score > 94) score = 94;
                    tempoAvisoExtra = (modoTempo.equals("M1") && !leituraManual) ? 2 : 0;
                    subMsg = tempoAvisoExtra > 0 ? "⚠ ENTRE EM 00:02 • Tendência M1" : "Tendência Confirmada • " + modoTempo;
                } else if (trendStr.contains("Baixa") && dirAtual == -1 && dirAnt == -1 && velasVermelhas >= 4 && !pertoSuporte) {
                    sinal = "SELL";
                    estrategiaStr = "Seguidor Tend. Baixa";
                    score = 62 + (velasVermelhas * 4);
                    if (score > 94) score = 94;
                    tempoAvisoExtra = (modoTempo.equals("M1") && !leituraManual) ? 2 : 0;
                    subMsg = tempoAvisoExtra > 0 ? "⚠ ENTRE EM 00:02 • Tendência M1" : "Tendência Confirmada • " + modoTempo;
                }
            }
        }

        // Leitura Manual forcada caso o usuario clique no botao SCAN MANUAL
        if (leituraManual && sinal.equals("AGUARDAR") && dirAtual != 0) {
            if (inclinacao >= 0 && dirAtual == 1) {
                sinal = "BUY";
                estrategiaStr = "Manual • Alta";
                score = mercadoComRuido ? 55 : 68;
                subMsg = "Análise Manual • Viés de Alta (" + modoTempo + ")";
            } else if (inclinacao < 0 && dirAtual == -1) {
                sinal = "SELL";
                estrategiaStr = "Manual • Baixa";
                score = mercadoComRuido ? 55 : 68;
                subMsg = "Análise Manual • Viés de Baixa (" + modoTempo + ")";
            }
        }

        txtTrend.setText(trendStr);
        txtLastCandle.setText(dirAtual == 1 ? "Alta (Verde)" : (dirAtual == -1 ? "Baixa (Verm.)" : "--"));
        txtPattern.setText(estrategiaStr);
        txtQuality.setText(mercadoComRuido ? "Ruído Bloq." : "Limpo ✓");

        if (!sinal.equals("AGUARDAR") && score > 50) {
            sinalTravado = true;
            segundosRestantes = tempoTravaAtual + tempoAvisoExtra;

            // Salva dados para contabilizar Win/Loss automaticamente ao fim da vela
            ultimaDirecaoOperada = sinal;
            precoYEntrada = atualY;
            aguardandoResultadoAuto = true;

            barraForca.setProgress(score);
            txtForcaValor.setText(score + "%");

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
            int parcial = mercadoComRuido ? 25 : Math.min(48, Math.max(velasVerdes, velasVermelhas) * 9);
            barraForca.setProgress(parcial);
            txtForcaValor.setText(parcial + "%");

            visorBox.setBackground(criarCard("#1A232E", "#2E3B4E", 14));
            txtPrincipal.setText(mercadoComRuido ? "AGUARDAR (RUÍDO)" : "ESCANEAR (" + seg + "s)");
            txtPrincipal.setTextColor(Color.parseColor("#FFD600"));
            txtSub.setTextColor(Color.parseColor("#90A4AE"));
            txtSub.setText(modoTempo.equals("M5")
                    ? "M5: Buscando toque em S/R > 50%"
                    : (mercadoComRuido ? "Mercado lateral/ruído • Aguardando tendência" : "Aguardando virada da vela (" + modoTempo + ")"));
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
