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
    private TextView txtRelogio, txtStatusAtivo, txtMicroTendencia, txtWins, txtLosses;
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
    private boolean validandoLeitura = false;
    private int segundosRestantes = 0;
    private int tempoTravaAtual = 60;
    private String modoTempo = "M1";

    // Controle de validacao multi-frame para evitar sinais falsos por oscilacao
    private String candidatoSinal = "";
    private int framesConfirmados = 0;
    private static final int FRAMES_NECESSARIOS_AUTO = 4; // 4 leituras consecutivas (~2.4s de estabilidade)

    // Controle automatico de Win / Loss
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
                .setContentTitle("Scanner Pro • Filtro Anti-Ruído")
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
        painel.setBackground(criarCard("#F20E131A", "#2A3542", 22));
        painel.setPadding(12, 10, 12, 10);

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
        txtRelogio.setTextSize(10);
        txtRelogio.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        txtRelogio.setBackground(criarCard("#18222F", "#2C3E50", 8));
        txtRelogio.setPadding(8, 2, 8, 2);

        TextView btnFechar = new TextView(this);
        btnFechar.setText("  ✕ ");
        btnFechar.setTextColor(Color.parseColor("#90A4AE"));
        btnFechar.setTextSize(13);
        btnFechar.setOnClickListener(v -> stopSelf());

        topo.addView(marca);
        topo.addView(txtRelogio);
        topo.addView(btnFechar);
        painel.addView(topo);

        // 2. JANELINHA DEDICADA DE MICRO TENDENCIA + SINCRONIA CORRETORA
        LinearLayout boxMicro = new LinearLayout(this);
        boxMicro.setOrientation(LinearLayout.HORIZONTAL);
        boxMicro.setGravity(Gravity.CENTER_VERTICAL);
        boxMicro.setBackground(criarCard("#131C26", "#263238", 8));
        boxMicro.setPadding(8, 4, 8, 4);
        LinearLayout.LayoutParams microLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        microLp.setMargins(0, 4, 0, 4);
        boxMicro.setLayoutParams(microLp);

        txtMicroTendencia = new TextView(this);
        txtMicroTendencia.setText("MICRO: ANALISANDO...");
        txtMicroTendencia.setTextColor(Color.parseColor("#FFD600"));
        txtMicroTendencia.setTextSize(9);
        txtMicroTendencia.setTypeface(null, Typeface.BOLD);
        txtMicroTendencia.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.3f));

        txtStatusAtivo = new TextView(this);
        txtStatusAtivo.setText("ATIV. SYNC");
        txtStatusAtivo.setTextColor(Color.parseColor("#80D8FF"));
        txtStatusAtivo.setTextSize(8);
        txtStatusAtivo.setTypeface(null, Typeface.BOLD);
        txtStatusAtivo.setGravity(Gravity.END);
        txtStatusAtivo.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.7f));

        boxMicro.addView(txtMicroTendencia);
        boxMicro.addView(txtStatusAtivo);
        painel.addView(boxMicro);

        // 3. PLACAR AUTOMATICO DE VITORIAS / DERROTAS + BOTAO APAGAR
        LinearLayout boxPlacar = new LinearLayout(this);
        boxPlacar.setOrientation(LinearLayout.HORIZONTAL);
        boxPlacar.setGravity(Gravity.CENTER_VERTICAL);
        boxPlacar.setBackground(criarCard("#151D26", "#263238", 10));
        boxPlacar.setPadding(8, 4, 6, 4);
        LinearLayout.LayoutParams placarLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        placarLp.setMargins(0, 0, 0, 4);
        boxPlacar.setLayoutParams(placarLp);

        LinearLayout colWin = new LinearLayout(this);
        colWin.setOrientation(LinearLayout.VERTICAL);
        colWin.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView lblW = new TextView(this);
        lblW.setText("VITÓRIAS");
        lblW.setTextColor(Color.parseColor("#90A4AE"));
        lblW.setTextSize(7);
        txtWins = new TextView(this);
        txtWins.setText("0");
        txtWins.setTextColor(Color.parseColor("#00E676"));
        txtWins.setTextSize(14);
        txtWins.setTypeface(null, Typeface.BOLD);
        colWin.addView(lblW);
        colWin.addView(txtWins);

        LinearLayout colLoss = new LinearLayout(this);
        colLoss.setOrientation(LinearLayout.VERTICAL);
        colLoss.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView lblL = new TextView(this);
        lblL.setText("DERROTAS");
        lblL.setTextColor(Color.parseColor("#90A4AE"));
        lblL.setTextSize(7);
        txtLosses = new TextView(this);
        txtLosses.setText("0");
        txtLosses.setTextColor(Color.parseColor("#FF5252"));
        txtLosses.setTextSize(14);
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

        colBotoesPlacar.addView(btnAddW, new LinearLayout.LayoutParams(50, 44));
        LinearLayout.LayoutParams lpB2 = new LinearLayout.LayoutParams(50, 44);
        lpB2.setMargins(4, 0, 4, 0);
        colBotoesPlacar.addView(btnAddL, lpB2);
        colBotoesPlacar.addView(btnZerar, new LinearLayout.LayoutParams(78, 44));

        boxPlacar.addView(colWin);
        boxPlacar.addView(colLoss);
        boxPlacar.addView(colBotoesPlacar);
        painel.addView(boxPlacar);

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

        LinearLayout.LayoutParams lpT1 = new LinearLayout.LayoutParams(0, 44, 1f);
        LinearLayout.LayoutParams lpT2 = new LinearLayout.LayoutParams(0, 44, 1f);
        lpT2.setMargins(4, 0, 4, 0);
        LinearLayout.LayoutParams lpT3 = new LinearLayout.LayoutParams(0, 44, 1f);

        boxTempo.addView(btn10s, lpT1);
        boxTempo.addView(btnM1, lpT2);
        boxTempo.addView(btnM5, lpT3);
        painel.addView(boxTempo);

        // 5. VISOR PRINCIPAL DE SINAL
        visorBox = new LinearLayout(this);
        visorBox.setOrientation(LinearLayout.VERTICAL);
        visorBox.setGravity(Gravity.CENTER);
        visorBox.setBackground(criarCard("#1A232E", "#2E3B4E", 12));
        visorBox.setPadding(8, 8, 8, 8);

        txtPrincipal = new TextView(this);
        txtPrincipal.setText("AGUARDANDO");
        txtPrincipal.setTextColor(Color.WHITE);
        txtPrincipal.setTextSize(16);
        txtPrincipal.setTypeface(null, Typeface.BOLD);
        txtPrincipal.setGravity(Gravity.CENTER);

        txtSub = new TextView(this);
        txtSub.setText("Validação calma • Sem sinais por oscilação");
        txtSub.setTextColor(Color.parseColor("#CFD8DC"));
        txtSub.setTextSize(9);
        txtSub.setGravity(Gravity.CENTER);

        visorBox.addView(txtPrincipal);
        visorBox.addView(txtSub);
        painel.addView(visorBox);

        // 6. BARRA DE ASSERTIVIDADE
        LinearLayout boxForcaHeader = new LinearLayout(this);
        boxForcaHeader.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams fhLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        fhLp.setMargins(2, 4, 2, 1);
        boxForcaHeader.setLayoutParams(fhLp);

        TextView lblForca = new TextView(this);
        lblForca.setText("Estabilidade / Assertividade");
        lblForca.setTextColor(Color.parseColor("#90A4AE"));
        lblForca.setTextSize(8);
        lblForca.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        txtForcaValor = new TextView(this);
        txtForcaValor.setText("0%");
        txtForcaValor.setTextColor(Color.parseColor("#00E676"));
        txtForcaValor.setTextSize(8);
        txtForcaValor.setTypeface(null, Typeface.BOLD);

        boxForcaHeader.addView(lblForca);
        boxForcaHeader.addView(txtForcaValor);
        painel.addView(boxForcaHeader);

        barraForca = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        barraForca.setMax(100);
        barraForca.setProgress(0);
        painel.addView(barraForca);

        // 7. GRADE COMPACTA DE 4 CARDS
        LinearLayout gridRow1 = new LinearLayout(this);
        gridRow1.setOrientation(LinearLayout.HORIZONTAL);
        txtTrend = criarCardDiagnostico(gridRow1, "Macro Tend.", "--");
        txtLastCandle = criarCardDiagnostico(gridRow1, "Volatilidade", "--");
        painel.addView(gridRow1);

        LinearLayout gridRow2 = new LinearLayout(this);
        gridRow2.setOrientation(LinearLayout.HORIZONTAL);
        txtPattern = criarCardDiagnostico(gridRow2, "Gatilho", "--");
        txtQuality = criarCardDiagnostico(gridRow2, "Validação", "0/4");
        painel.addView(gridRow2);

        // 8. BOTOES SCAN MANUAL E AUTO (Compactos e sempre visiveis sem cortar)
        LinearLayout botoes = new LinearLayout(this);
        botoes.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams btnRowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        btnRowLp.setMargins(0, 6, 0, 0);
        botoes.setLayoutParams(btnRowLp);

        btnScan = new Button(this);
        btnScan.setText("MANUAL");
        btnScan.setTextColor(Color.BLACK);
        btnScan.setTextSize(10);
        btnScan.setPadding(2, 0, 2, 0);
        btnScan.setTypeface(null, Typeface.BOLD);
        btnScan.setBackground(criarGradiente("#00E5FF", "#00B8D4", "#84FFFF", 10));
        btnScan.setLayoutParams(new LinearLayout.LayoutParams(0, 58, 1f));
        btnScan.setOnClickListener(v -> iniciarScanManualCalmo());

        btnAuto = new Button(this);
        btnAuto.setText("AUTO: OFF");
        btnAuto.setTextColor(Color.WHITE);
        btnAuto.setTextSize(10);
        btnAuto.setPadding(2, 0, 2, 0);
        btnAuto.setTypeface(null, Typeface.BOLD);
        btnAuto.setBackground(criarCard("#263238", "#37474F", 10));
        LinearLayout.LayoutParams autoLp = new LinearLayout.LayoutParams(0, 58, 1f);
        autoLp.setMargins(6, 0, 0, 0);
        btnAuto.setLayoutParams(autoLp);
        btnAuto.setOnClickListener(v -> {
            escaneandoAuto = !escaneandoAuto;
            candidatoSinal = "";
            framesConfirmados = 0;
            btnAuto.setText(escaneandoAuto ? "AUTO: ON" : "AUTO: OFF");
            btnAuto.setBackground(criarCard(escaneandoAuto ? "#00E676" : "#263238", "#37474F", 10));
            btnAuto.setTextColor(escaneandoAuto ? Color.BLACK : Color.WHITE);
            if (escaneandoAuto) loopAuto();
        });

        botoes.addView(btnScan);
        botoes.addView(btnAuto);
        painel.addView(botoes);

        rootView.addView(painel, new LinearLayout.LayoutParams(510, LinearLayout.LayoutParams.WRAP_CONTENT));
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
        windowParams.x = 18;
        windowParams.y = 65;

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

    // Validacao calma em 3 etapas (~1.8 segundos) no botao MANUAL para filtrar oscilacoes
    private void iniciarScanManualCalmo() {
        if (validandoLeitura) return;
        validandoLeitura = true;
        sinalTravado = false;
        aguardandoResultadoAuto = false;
        candidatoSinal = "";
        framesConfirmados = 0;

        btnScan.setText("LENDO 1/3");
        visorBox.setBackground(criarCard("#1A232E", "#00E5FF", 12));
        txtPrincipal.setText("ANALISANDO (1/3)");
        txtPrincipal.setTextColor(Color.parseColor("#00E5FF"));
        txtSub.setText("Verificando estabilidade e micro tendência...");

        handler.postDelayed(() -> {
            capturarEAnalisar(true, 1);
            btnScan.setText("LENDO 2/3");
            txtPrincipal.setText("ANALISANDO (2/3)");
        }, 550);

        handler.postDelayed(() -> {
            capturarEAnalisar(true, 2);
            btnScan.setText("LENDO 3/3");
            txtPrincipal.setText("VALIDANDO (3/3)");
        }, 1150);

        handler.postDelayed(() -> {
            capturarEAnalisar(true, 3);
            btnScan.setText("MANUAL");
            validandoLeitura = false;
        }, 1750);
    }

    private TextView criarCardDiagnostico(LinearLayout linha, String titulo, String valorInicial) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(criarCard("#161F29", "#263238", 8));
        box.setPadding(7, 4, 7, 4);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(2, 3, 2, 0);
        box.setLayoutParams(lp);

        TextView lbl = new TextView(this);
        lbl.setText(titulo);
        lbl.setTextColor(Color.parseColor("#78909C"));
        lbl.setTextSize(7);

        TextView val = new TextView(this);
        val.setText(valorInicial);
        val.setTextColor(Color.WHITE);
        val.setTextSize(9);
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
        b.setBackground(criarCard(corBg, corBg, 7));
        return b;
    }

    private Button criarBotaoTempo(String texto, boolean ativo) {
        Button b = new Button(this);
        b.setText(texto);
        b.setTextSize(9);
        b.setPadding(0, 0, 0, 0);
        b.setTypeface(null, Typeface.BOLD);
        b.setTextColor(ativo ? Color.BLACK : Color.WHITE);
        b.setBackground(criarCard(ativo ? "#00E676" : "#1A232E", "#2E3B4E", 7));
        return b;
    }

    private void selecionarTempo(String modo, int segundosTrava) {
        modoTempo = modo;
        tempoTravaAtual = segundosTrava;
        sinalTravado = false;
        aguardandoResultadoAuto = false;
        candidatoSinal = "";
        framesConfirmados = 0;

        btn10s.setBackground(criarCard(modo.equals("10s") ? "#00E676" : "#1A232E", "#2E3B4E", 7));
        btn10s.setTextColor(modo.equals("10s") ? Color.BLACK : Color.WHITE);

        btnM1.setBackground(criarCard(modo.equals("M1") ? "#00E676" : "#1A232E", "#2E3B4E", 7));
        btnM1.setTextColor(modo.equals("M1") ? Color.BLACK : Color.WHITE);

        btnM5.setBackground(criarCard(modo.equals("M5") ? "#00E676" : "#1A232E", "#2E3B4E", 7));
        btnM5.setTextColor(modo.equals("M5") ? Color.BLACK : Color.WHITE);

        visorBox.setBackground(criarCard("#1A232E", "#2E3B4E", 12));
        txtPrincipal.setText("MODO " + modoTempo);
        txtPrincipal.setTextColor(Color.WHITE);
        txtSub.setText(modo.equals("M5")
                ? "M5: Suporte/Resistência e Retração"
                : "M1/10s: Pullback + Seguidor de Tendência");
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
                        txtSub.setText("🔒 OPERAÇÃO TRAVADA • " + segundosRestantes + "s");
                    }
                    if (segundosRestantes == 0) {
                        sinalTravado = false;
                        candidatoSinal = "";
                        framesConfirmados = 0;
                        if (aguardandoResultadoAuto) {
                            verificarResultadoOperacaoAutomatico();
                        } else {
                            visorBox.setBackground(criarCard("#1A232E", "#2E3B4E", 12));
                            txtPrincipal.setText("CICLO ENCERRADO");
                            txtPrincipal.setTextColor(Color.WHITE);
                            txtSub.setText("Aguardando próxima confirmação (" + modoTempo + ")");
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
                    txtPrincipal.setText("WIN REGISTRADO ✓");
                    txtPrincipal.setTextColor(Color.parseColor("#00E676"));
                    txtSub.setText("Vitória contabilizada automaticamente");
                } else {
                    losses++;
                    atualizarPlacar();
                    visorBox.setBackground(criarCard("#2B1115", "#FF5252", 12));
                    txtPrincipal.setText("LOSS REGISTRADO ✕");
                    txtPrincipal.setTextColor(Color.parseColor("#FF5252"));
                    txtSub.setText("Derrota contabilizada automaticamente");
                }
            }
        } finally {
            image.close();
        }
    }

    private void loopAuto() {
        if (!escaneandoAuto) return;
        if (!sinalTravado && !validandoLeitura) {
            capturarEAnalisar(false, 0);
        }
        // Intervalo de 650ms (mais calmo que antes) exigindo 4 frames seguidos = ~2.6s de estabilidade
        handler.postDelayed(this::loopAuto, 650);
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

            int areaX = (int) (screenWidth * 0.08);
            int areaY = (int) (screenHeight * 0.18);
            int areaW = (int) (screenWidth * 0.86);
            int areaH = (int) (screenHeight * 0.56);

            if (areaW > 50 && areaH > 50) {
                analisarComFiltroAntiOscilacao(fullBitmap, areaX, areaY, areaW, areaH, leituraManual, passoManual);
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
        int pW = rootView.getWidth() > 0 ? rootView.getWidth() : 510;
        int pH = rootView.getHeight() > 0 ? rootView.getHeight() : 460;
        int margem = 8;
        return x >= (windowParams.x - margem) && x <= (windowParams.x + pW + margem)
            && y >= (windowParams.y - margem) && y <= (windowParams.y + pH + margem);
    }

    private void analisarComFiltroAntiOscilacao(Bitmap tela, int areaX, int areaY, int areaW, int areaH, boolean leituraManual, int passoManual) {
        int colunas = 16;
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
        int alternancias = 0;
        int dirAnteriorLoop = 0;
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

        // 1. MACRO TENDENCIA (16 colunas inteiras)
        int yMacroIni = 0, cMacroIni = 0;
        for (int i = 0; i < 6; i++) {
            if (centroY.get(i) > 0) { yMacroIni += centroY.get(i); cMacroIni++; }
        }
        int yMacroFim = 0, cMacroFim = 0;
        for (int i = 10; i < colunas; i++) {
            if (centroY.get(i) > 0) { yMacroFim += centroY.get(i); cMacroFim++; }
        }
        int inclinacaoMacro = (cMacroIni > 0 && cMacroFim > 0) ? (yMacroIni / cMacroIni) - (yMacroFim / cMacroFim) : 0;

        // 2. MICRO TENDENCIA (Ultimas 5 velas - janelinha dedicada no painel)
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
        if (inclinacaoMicro > (areaH * 0.035)) {
            microLabel = "MICRO: ALTA ▲";
            corMicro = Color.parseColor("#00E676");
        } else if (inclinacaoMicro < -(areaH * 0.035)) {
            microLabel = "MICRO: BAIXA ▼";
            corMicro = Color.parseColor("#FF5252");
        }
        txtMicroTendencia.setText(microLabel);
        txtMicroTendencia.setTextColor(corMicro);

        // 3. DETECCAO DE VOLATILIDADE EXCESSIVA E RUIDO
        int idxAtual = ultimaColunaValida >= 0 ? ultimaColunaValida : (colunas - 1);
        int idxAnt = penultimaColunaValida >= 0 ? penultimaColunaValida : (colunas - 2);

        int mediaAmplitude = countVelas > 0 ? (somaAmplitude / countVelas) : 1;
        int ampAtual = amplitudeVela.get(idxAtual);
        // Se a vela atual esticou mais que 2.1x a media (vela elefante/spike), bloqueia por alta volatilidade
        boolean altaVolatilidade = (ampAtual > mediaAmplitude * 2.1) || (ampAtual > areaH * 0.55);
        boolean mercadoComRuido = (alternancias >= 4) || (Math.abs(inclinacaoMacro) < (areaH * 0.05));

        String macroStr = "Lateral";
        if (!mercadoComRuido && inclinacaoMacro >= (areaH * 0.05)) macroStr = "Alta ▲";
        else if (!mercadoComRuido && inclinacaoMacro <= -(areaH * 0.05)) macroStr = "Baixa ▼";

        int atualY = centroY.get(idxAtual);
        int atualTopo = topoY.get(idxAtual);
        int atualFundo = fundoY.get(idxAtual);
        int dirAtual = dir.get(idxAtual);
        int dirAnt = dir.get(idxAnt);

        int margemSR = (int) (areaH * 0.085);
        boolean pertoResistencia = (atualTopo > 0 && Math.abs(atualTopo - resistenciaGlobalY) <= margemSR);
        boolean pertoSuporte = (atualFundo > 0 && Math.abs(atualFundo - suporteGlobalY) <= margemSR);

        Calendar cal = Calendar.getInstance();
        int seg = cal.get(Calendar.SECOND);
        int min = cal.get(Calendar.MINUTE);

        boolean janelaPreEntrada = false;
        boolean janelaRetracaoM5 = false;

        if (modoTempo.equals("M1")) {
            // Janela de 4 segundos antes da virada (:55 a :58) para dar tempo dos 4 frames validarem sem pressa
            janelaPreEntrada = (seg >= 55 && seg <= 58);
        } else if (modoTempo.equals("M5")) {
            int restoMin = min % 5;
            janelaPreEntrada = (restoMin == 4 && seg >= 55 && seg <= 58);
            janelaRetracaoM5 = (restoMin >= 1 && restoMin <= 3);
        } else {
            janelaPreEntrada = true;
        }

        String sinalBruto = "AGUARDAR";
        String estrategiaStr = "Filtrando...";
        String subMsg = "";
        int score = 0;
        int tempoAvisoExtra = 0;

        // ESTRATEGIA M5: Suporte/Resistencia + Retracao na mesma vela
        if (modoTempo.equals("M5") && !altaVolatilidade) {
            if (pertoSuporte && (atualY - atualTopo) < (atualFundo - atualY) && (janelaRetracaoM5 || leituraManual)) {
                sinalBruto = "BUY";
                estrategiaStr = "Suporte + Retração";
                score = macroStr.contains("Alta") ? 88 : 76;
                subMsg = "Toque no Suporte • Entre na MESMA vela M5";
            } else if (pertoResistencia && (atualFundo - atualY) < (atualY - atualTopo) && (janelaRetracaoM5 || leituraManual)) {
                sinalBruto = "SELL";
                estrategiaStr = "Resist. + Retração";
                score = macroStr.contains("Baixa") ? 88 : 76;
                subMsg = "Toque na Resistência • Entre na MESMA vela M5";
            } else if ((janelaPreEntrada || leituraManual) && macroStr.contains("Alta") && microLabel.contains("ALTA") && dirAtual == 1 && !pertoResistencia) {
                sinalBruto = "BUY";
                estrategiaStr = "Confluência M5";
                score = 78;
                tempoAvisoExtra = leituraManual ? 0 : 2;
                subMsg = "⚠ ENTRE EM 00:02 • Macro + Micro Alta";
            } else if ((janelaPreEntrada || leituraManual) && macroStr.contains("Baixa") && microLabel.contains("BAIXA") && dirAtual == -1 && !pertoSuporte) {
                sinalBruto = "SELL";
                estrategiaStr = "Confluência M5";
                score = 78;
                tempoAvisoExtra = leituraManual ? 0 : 2;
                subMsg = "⚠ ENTRE EM 00:02 • Macro + Micro Baixa";
            }
        } else if (!altaVolatilidade && !mercadoComRuido) {
            // ESTRATEGIA M1 E 10s: Pullback na Micro Tendencia + Seguidor da Macro Tendencia
            // Exige que Macro Tendencia E Micro Tendencia estejam alinhadas (sem ruído e sem spike)
            if (janelaPreEntrada || leituraManual) {
                if (macroStr.contains("Alta") && microLabel.contains("ALTA") && dirAtual == 1 && velasVerdes >= 4 && !pertoResistencia) {
                    sinalBruto = "BUY";
                    estrategiaStr = (dirAnt == -1) ? "Pullback de Alta" : "Fluxo Macro+Micro";
                    score = (dirAnt == -1) ? 84 : 74;
                    tempoAvisoExtra = (modoTempo.equals("M1") && !leituraManual) ? 2 : 0;
                    subMsg = tempoAvisoExtra > 0 ? "⚠ ENTRE EM 00:02 • Tendência Limpa" : "Tendência Confirmada (" + modoTempo + ")";
                } else if (macroStr.contains("Baixa") && microLabel.contains("BAIXA") && dirAtual == -1 && velasVermelhas >= 4 && !pertoSuporte) {
                    sinalBruto = "SELL";
                    estrategiaStr = (dirAnt == 1) ? "Pullback de Baixa" : "Fluxo Macro+Micro";
                    score = (dirAnt == 1) ? 84 : 74;
                    tempoAvisoExtra = (modoTempo.equals("M1") && !leituraManual) ? 2 : 0;
                    subMsg = tempoAvisoExtra > 0 ? "⚠ ENTRE EM 00:02 • Tendência Limpa" : "Tendência Confirmada (" + modoTempo + ")";
                }
            }
        }

        // SISTEMA DE CONFIRMACAO CALMA (ANTI-OSCILACAO)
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

        int metaFrames = leituraManual ? 3 : FRAMES_NECESSARIOS_AUTO;
        boolean confirmadoFinal = (!sinalBruto.equals("AGUARDAR") && framesConfirmados >= metaFrames && score > 50);

        // No modo MANUAL, so libera no 3o passo se houver confirmacao real sem ruido
        if (leituraManual && passoManual < 3) {
            txtTrend.setText(macroStr);
            txtLastCandle.setText(altaVolatilidade ? "Alta (Bloq.)" : "Estável");
            txtPattern.setText(estrategiaStr);
            txtQuality.setText(framesConfirmados + "/3 OK");
            return;
        }

        txtTrend.setText(macroStr);
        txtLastCandle.setText(altaVolatilidade ? "Spike (Bloq.)" : (mercadoComRuido ? "Oscilando" : "Normal ✓"));
        txtPattern.setText(estrategiaStr);
        txtQuality.setText(confirmadoFinal ? "Confirmado ✓" : (framesConfirmados + "/" + metaFrames));

        if (confirmadoFinal) {
            sinalTravado = true;
            segundosRestantes = tempoTravaAtual + tempoAvisoExtra;
            ultimaDirecaoOperada = sinalBruto;
            precoYEntrada = atualY;
            aguardandoResultadoAuto = true;

            barraForca.setProgress(score);
            txtForcaValor.setText(score + "%");

            if (sinalBruto.equals("BUY")) {
                visorBox.setBackground(criarGradiente("#00C853", "#00E676", "#69F0AE", 12));
                txtPrincipal.setText("BUY  ▲  " + score + "%");
                txtPrincipal.setTextColor(Color.BLACK);
                txtSub.setTextColor(Color.BLACK);
            } else {
                visorBox.setBackground(criarGradiente("#D50000", "#FF5252", "#FF8A80", 12));
                txtPrincipal.setText("SELL  ▼  " + score + "%");
                txtPrincipal.setTextColor(Color.WHITE);
                txtSub.setTextColor(Color.WHITE);
            }
            txtSub.setText(subMsg);
        } else {
            int parcial = (altaVolatilidade || mercadoComRuido) ? 20 : Math.min(48, framesConfirmados * 15);
            barraForca.setProgress(parcial);
            txtForcaValor.setText(parcial + "%");

            visorBox.setBackground(criarCard("#1A232E", "#2E3B4E", 12));
            if (altaVolatilidade) {
                txtPrincipal.setText("ALTA VOLATILIDADE");
                txtSub.setText("Vela esticada demais • Aguardando acalmar");
            } else if (mercadoComRuido) {
                txtPrincipal.setText("MERCADO COM RUÍDO");
                txtSub.setText("Aguardando alinhamento Macro + Micro");
            } else if (framesConfirmados > 0) {
                txtPrincipal.setText("VALIDANDO (" + framesConfirmados + "/" + metaFrames + ")");
                txtSub.setText("Confirmando estabilidade antes de liberar...");
            } else {
                txtPrincipal.setText(leituraManual ? "SEM GATILHO LIMPO" : "MONITORANDO (" + seg + "s)");
                txtSub.setText("Filtro anti-oscilação ativo (" + modoTempo + ")");
            }
            txtPrincipal.setTextColor(Color.parseColor("#FFD600"));
            txtSub.setTextColor(Color.parseColor("#90A4AE"));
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
