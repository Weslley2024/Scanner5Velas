package com.scanner.velas;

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
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

public class ScannerService extends Service {

    private static final String CHANNEL_ID = "KestrelScannerV16";
    private static final String GEMINI_API_KEY = "AQ.Ab8RN6K5ITwk_JZPgN4HdzU9qyALGMRKH-6eBMONKM_irkdP0g";

    private WindowManager windowManager;
    private LinearLayout rootView;
    private LinearLayout visorBox;

    private TextView txtWins, txtLosses;
    private TextView txtRelogio, txtLiveBadge, txtBarraStatus;
    private TextView txtPrincipal, txtSub, txtForcaPct;
    private TextView txtTrend, txtLastCandle, txtPattern, txtQuality;
    private Button btnAuto, btnScan, btn10s, btnM1, btnM5;
    private Button btnMercado, btnPlacarModo;
    private ProgressBar barraForca;

    private MediaProjection mediaProjection;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private int screenWidth = 1080, screenHeight = 2400, screenDensity = 420;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService iaExecutor = Executors.newSingleThreadExecutor();

    private boolean escaneandoAuto = true;
    private boolean analisandoAgora = false;
    private boolean sinalTravado = false;
    private boolean emPreAlerta = false;
    private boolean emCooldown = false;
    private boolean placarAuto = true;
    private boolean mercadoAberto = false;

    private String timeframeAtual = "M1";
    private int expiracaoSegundos = 60;
    private int wins = 0;
    private int losses = 0;
    private int ultimaEntradaSeg = -1;
    private long ultimaChamadaIA = 0;
    private String ultimoCacheIA = "";
    private int ultimoForcaIA = 0;

    private float precoEntradaY = -1f;
    private String direcaoOperacao = "";

    private static class VelaInfo {
        int topo, fundo, abertura, fechamento;
        boolean verde, vermelha;
        int corpo, pavioSup, pavioInf;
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
            int resultCode = intent.getIntExtra("RESULT_CODE", intent.getIntExtra("resultCode", intent.getIntExtra("code", -1)));
            Intent data = intent.getParcelableExtra("DATA_INTENT");
            if (data == null) data = intent.getParcelableExtra("data");
            if (data == null) data = intent.getParcelableExtra("intent");

            if (resultCode == android.app.Activity.RESULT_OK && data != null) {
                MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
                if (mpm != null) {
                    mediaProjection = mpm.getMediaProjection(resultCode, data);
                    configurarCaptura();
                }
            }
        }
        handler.removeCallbacks(tarefaAutoScan);
        if (escaneandoAuto) {
            handler.postDelayed(tarefaAutoScan, 500);
        }
        return START_STICKY;
    }

    private void iniciarNotificacao() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID, "Kestrel Scanner IA", NotificationManager.IMPORTANCE_LOW);
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) manager.createNotificationChannel(channel);
        }
        Notification notification = new Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("Kestrel Scanner IA Ativo")
                .setContentText("Analisando graficos em tempo real")
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .build();
        startForeground(101, notification);
    }

    private void configurarCaptura() {
        if (mediaProjection == null) return;
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        screenWidth = metrics.widthPixels;
        screenHeight = metrics.heightPixels;
        screenDensity = metrics.densityDpi;

        if (imageReader != null) {
            imageReader.close();
        }
        imageReader = ImageReader.newInstance(screenWidth, screenHeight, PixelFormat.RGBA_8888, 2);
        virtualDisplay = mediaProjection.createVirtualDisplay(
                "KestrelCapture",
                screenWidth,
                screenHeight,
                screenDensity,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                imageReader.getSurface(),
                null,
                handler
        );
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

            Bitmap bitmap = Bitmap.createBitmap(screenWidth + rowPadding / pixelStride, screenHeight, Bitmap.Config.ARGB_8888);
            bitmap.copyPixelsFromBuffer(buffer);
            Bitmap cropped = Bitmap.createBitmap(bitmap, 0, 0, screenWidth, screenHeight);
            bitmap.recycle();
            return cropped;
        } catch (Exception e) {
            return null;
        } finally {
            if (image != null) image.close();
        }
    }

    private void iniciarJanelaFlutuante() {
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        int larguraPainel = 740;

        rootView = new LinearLayout(this);
        rootView.setOrientation(LinearLayout.VERTICAL);

        // 1. PLACAR SUPERIOR
        LinearLayout cardPlacar = new LinearLayout(this);
        cardPlacar.setOrientation(LinearLayout.HORIZONTAL);
        cardPlacar.setGravity(Gravity.CENTER_VERTICAL);
        cardPlacar.setBackground(criarCaixa("#0A1318", "#1F3947", 16));
        cardPlacar.setPadding(16, 12, 16, 12);
        LinearLayout.LayoutParams lpPlacar = new LinearLayout.LayoutParams(larguraPainel, LinearLayout.LayoutParams.WRAP_CONTENT);
        lpPlacar.setMargins(0, 0, 0, 8);
        cardPlacar.setLayoutParams(lpPlacar);

        txtWins = new TextView(this);
        txtWins.setText("WIN: 0");
        txtWins.setTextColor(Color.parseColor("#00E676"));
        txtWins.setTextSize(15);
        txtWins.setTypeface(null, Typeface.BOLD);

        txtLosses = new TextView(this);
        txtLosses.setText("LOSS: 0");
        txtLosses.setTextColor(Color.parseColor("#FF5252"));
        txtLosses.setTextSize(15);
        txtLosses.setTypeface(null, Typeface.BOLD);
        txtLosses.setPadding(16, 0, 0, 0);

        View espacoTopo = new View(this);
        LinearLayout.LayoutParams lpEsp = new LinearLayout.LayoutParams(0, 1, 1f);

        btnPlacarModo = criarBotaoPequeno("AUTO", "#00695C", "#00E676");
        btnPlacarModo.setOnClickListener(v -> {
            placarAuto = !placarAuto;
            btnPlacarModo.setText(placarAuto ? "AUTO" : "MANU");
            btnPlacarModo.setTextColor(Color.parseColor(placarAuto ? "#00E676" : "#FFD54F"));
        });

        Button btnAddW = criarBotaoPequeno("+W", "#1B5E20", "#00E676");
        btnAddW.setOnClickListener(v -> { wins++; atualizarPlacar(); });

        Button btnAddL = criarBotaoPequeno("+L", "#7F0000", "#FF5252");
        btnAddL.setOnClickListener(v -> { losses++; atualizarPlacar(); });

        Button btnZerar = criarBotaoPequeno("ZERA", "#263238", "#CFD8DC");
        btnZerar.setOnClickListener(v -> { wins = 0; losses = 0; atualizarPlacar(); });

        cardPlacar.addView(txtWins);
        cardPlacar.addView(txtLosses);
        cardPlacar.addView(espacoTopo, lpEsp);
        cardPlacar.addView(btnPlacarModo);
        cardPlacar.addView(btnAddW);
        cardPlacar.addView(btnAddL);
        cardPlacar.addView(btnZerar);
        rootView.addView(cardPlacar);

        // 2. PAINEL PRINCIPAL
        LinearLayout painel = new LinearLayout(this);
        painel.setOrientation(LinearLayout.VERTICAL);
        painel.setBackground(criarCaixa("#0B141A", "#1E3A48", 18));
        painel.setPadding(16, 14, 16, 16);
        painel.setLayoutParams(new LinearLayout.LayoutParams(larguraPainel, LinearLayout.LayoutParams.WRAP_CONTENT));

        // Linha Cabecalho
        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvTitulo = new TextView(this);
        tvTitulo.setText("KESTREL SCANNER IA");
        tvTitulo.setTextColor(Color.WHITE);
        tvTitulo.setTextSize(12);
        tvTitulo.setTypeface(null, Typeface.BOLD);

        View espacoCab = new View(this);

        btnMercado = criarBotaoPequeno("OTC", "#0D47A1", "#40C4FF");
        btnMercado.setOnClickListener(v -> {
            mercadoAberto = !mercadoAberto;
            btnMercado.setText(mercadoAberto ? "ABERTO" : "OTC");
            btnMercado.setTextColor(Color.parseColor(mercadoAberto ? "#FFD54F" : "#40C4FF"));
            atualizarExpiracaoAutomatica();
        });

        txtLiveBadge = new TextView(this);
        txtLiveBadge.setText(" AO VIVO ");
        txtLiveBadge.setTextColor(Color.parseColor("#00E676"));
        txtLiveBadge.setTextSize(10);
        txtLiveBadge.setTypeface(null, Typeface.BOLD);
        txtLiveBadge.setBackground(criarCaixa("#0D2B22", "#00E676", 10));
        txtLiveBadge.setPadding(8, 6, 8, 6);
        LinearLayout.LayoutParams lpBadge = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lpBadge.setMargins(6, 0, 6, 0);
        txtLiveBadge.setLayoutParams(lpBadge);

        Button btnFechar = criarBotaoPequeno("X", "#B71C1C", "#FFFFFF");
        btnFechar.setOnClickListener(v -> stopSelf());

        topRow.addView(tvTitulo);
        topRow.addView(espacoCab, new LinearLayout.LayoutParams(0, 1, 1f));
        topRow.addView(btnMercado);
        topRow.addView(txtLiveBadge);
        topRow.addView(btnFechar);
        painel.addView(topRow);

        // Barra Status Instantanea
        txtBarraStatus = new TextView(this);
        txtBarraStatus.setText("MODO: M1 OTC | EXPIRACAO: 60s | TEMPO REAL");
        txtBarraStatus.setTextColor(Color.parseColor("#40C4FF"));
        txtBarraStatus.setTextSize(10);
        txtBarraStatus.setTypeface(null, Typeface.BOLD);
        txtBarraStatus.setBackground(criarCaixa("#0E1D26", "#1C3B4B", 10));
        txtBarraStatus.setPadding(12, 8, 12, 8);
        LinearLayout.LayoutParams lpStatus = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lpStatus.setMargins(0, 10, 0, 10);
        painel.addView(txtBarraStatus, lpStatus);

        // Visor Central de Sinal
        visorBox = new LinearLayout(this);
        visorBox.setOrientation(LinearLayout.VERTICAL);
        visorBox.setGravity(Gravity.CENTER);
        visorBox.setBackground(criarCaixa("#102029", "#244759", 14));
        visorBox.setPadding(14, 16, 14, 16);

        txtPrincipal = new TextView(this);
        txtPrincipal.setText("ESCANEANDO...");
        txtPrincipal.setTextColor(Color.parseColor("#40C4FF"));
        txtPrincipal.setTextSize(22);
        txtPrincipal.setTypeface(null, Typeface.BOLD);
        txtPrincipal.setGravity(Gravity.CENTER);

        txtSub = new TextView(this);
        txtSub.setText("Lendo velas do grafico...");
        txtSub.setTextColor(Color.parseColor("#B0BEC5"));
        txtSub.setTextSize(12);
        txtSub.setGravity(Gravity.CENTER);
        txtSub.setPadding(0, 6, 0, 0);

        visorBox.addView(txtPrincipal);
        visorBox.addView(txtSub);
        painel.addView(visorBox);

        // Barra de Forca da Vela / Sinal
        LinearLayout forcaHeader = new LinearLayout(this);
        forcaHeader.setOrientation(LinearLayout.HORIZONTAL);
        forcaHeader.setPadding(2, 12, 2, 4);

        TextView lblForca = new TextView(this);
        lblForca.setText("Forca da vela / sinal");
        lblForca.setTextColor(Color.parseColor("#90A4AE"));
        lblForca.setTextSize(11);

        txtForcaPct = new TextView(this);
        txtForcaPct.setText("0%");
        txtForcaPct.setTextColor(Color.parseColor("#00E676"));
        txtForcaPct.setTextSize(12);
        txtForcaPct.setTypeface(null, Typeface.BOLD);

        forcaHeader.addView(lblForca);
        forcaHeader.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        forcaHeader.addView(txtForcaPct);
        painel.addView(forcaHeader);

        barraForca = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        barraForca.setMax(100);
        barraForca.setProgress(0);
        LinearLayout.LayoutParams lpBarra = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 14);
        lpBarra.setMargins(0, 2, 0, 12);
        painel.addView(barraForca, lpBarra);

        // Relogio Destacado Abaixo da Forca
        LinearLayout relogioBox = new LinearLayout(this);
        relogioBox.setOrientation(LinearLayout.HORIZONTAL);
        relogioBox.setGravity(Gravity.CENTER_VERTICAL);
        relogioBox.setBackground(criarCaixa("#0D1C24", "#1F3F52", 10));
        relogioBox.setPadding(12, 8, 12, 8);

        txtRelogio = new TextView(this);
        txtRelogio.setText("RELOGIO: 00:00:00");
        txtRelogio.setTextColor(Color.parseColor("#00E5FF"));
        txtRelogio.setTextSize(13);
        txtRelogio.setTypeface(null, Typeface.BOLD);

        TextView txtMinConf = new TextView(this);
        txtMinConf.setText("Filtro Alta Precisao");
        txtMinConf.setTextColor(Color.parseColor("#90A4AE"));
        txtMinConf.setTextSize(11);

        relogioBox.addView(txtRelogio);
        relogioBox.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        relogioBox.addView(txtMinConf);
        LinearLayout.LayoutParams lpRel = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lpRel.setMargins(0, 0, 0, 12);
        painel.addView(relogioBox, lpRel);

        // 4 Cards de Diagnostico lado a lado
        LinearLayout gridInfo = new LinearLayout(this);
        gridInfo.setOrientation(LinearLayout.HORIZONTAL);
        txtTrend = criarCardInfo(gridInfo, "Tendencia", "Analisando");
        txtLastCandle = criarCardInfo(gridInfo, "Vela Atual", "--");
        txtPattern = criarCardInfo(gridInfo, "Estrategia", "Aguardando");
        txtQuality = criarCardInfo(gridInfo, "Qualidade", "--");
        LinearLayout.LayoutParams lpGrid = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lpGrid.setMargins(0, 0, 0, 12);
        painel.addView(gridInfo, lpGrid);

        // Botoes Inferiores (Escanear, Auto, 10s, M1, M5)
        LinearLayout botRow = new LinearLayout(this);
        botRow.setOrientation(LinearLayout.HORIZONTAL);
        botRow.setGravity(Gravity.CENTER_VERTICAL);

        btnScan = criarBotaoAcao("ESCANEAR", "#0D47A1", "#FFFFFF", 1.3f);
        btnScan.setOnClickListener(v -> {
            sinalTravado = false;
            emCooldown = false;
            emPreAlerta = false;
            executarVarreduraCompleta(true);
        });

        btnAuto = criarBotaoAcao("AUTO: ON", "#00695C", "#00E676", 1.2f);
        btnAuto.setOnClickListener(v -> {
            escaneandoAuto = !escaneandoAuto;
            btnAuto.setText(escaneandoAuto ? "AUTO: ON" : "AUTO: OFF");
            btnAuto.setTextColor(Color.parseColor(escaneandoAuto ? "#00E676" : "#FF8A80"));
            txtLiveBadge.setText(escaneandoAuto ? " AO VIVO " : " PAUSADO ");
            txtLiveBadge.setTextColor(Color.parseColor(escaneandoAuto ? "#00E676" : "#FFD54F"));
            handler.removeCallbacks(tarefaAutoScan);
            if (escaneandoAuto) {
                handler.post(tarefaAutoScan);
            }
        });

        btn10s = criarBotaoAcao("10s", "#14242E", "#90A4AE", 0.75f);
        btnM1 = criarBotaoAcao("M1", "#00897B", "#FFFFFF", 0.75f);
        btnM5 = criarBotaoAcao("M5", "#14242E", "#90A4AE", 0.75f);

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

        int flagTipo = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                flagTipo,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
        );
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = 20;
        params.y = 220;

        View.OnTouchListener arrastar = new View.OnTouchListener() {
            int iniX, iniY;
            float toqueX, toqueY;
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        iniX = params.x;
                        iniY = params.y;
                        toqueX = event.getRawX();
                        toqueY = event.getRawY();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        params.x = iniX + (int) (event.getRawX() - toqueX);
                        params.y = iniY + (int) (event.getRawY() - toqueY);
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
        btn10s.setBackground(criarCaixa(tf.equals("10s") ? "#00897B" : "#14242E", "#264B5E", 10));
        btn10s.setTextColor(Color.parseColor(tf.equals("10s") ? "#FFFFFF" : "#90A4AE"));
        btnM1.setBackground(criarCaixa(tf.equals("M1") ? "#00897B" : "#14242E", "#264B5E", 10));
        btnM1.setTextColor(Color.parseColor(tf.equals("M1") ? "#FFFFFF" : "#90A4AE"));
        btnM5.setBackground(criarCaixa(tf.equals("M5") ? "#00897B" : "#14242E", "#264B5E", 10));
        btnM5.setTextColor(Color.parseColor(tf.equals("M5") ? "#FFFFFF" : "#90A4AE"));
        atualizarExpiracaoAutomatica();
        executarVarreduraCompleta(true);
    }

    private void atualizarExpiracaoAutomatica() {
        if (timeframeAtual.equals("10s")) {
            expiracaoSegundos = 10;
        } else if (timeframeAtual.equals("M1")) {
            expiracaoSegundos = mercadoAberto ? 120 : 60;
        } else {
            expiracaoSegundos = 300;
        }
        String mkt = mercadoAberto ? "ABERTO" : "OTC";
        txtBarraStatus.setText("MODO: " + timeframeAtual + " " + mkt + " | EXPIRACAO: " + expiracaoSegundos + "s | TEMPO REAL");
    }

    private final Runnable tarefaAutoScan = new Runnable() {
        @Override
        public void run() {
            if (!escaneandoAuto) return;
            if (!sinalTravado && !analisandoAgora) {
                executarVarreduraCompleta(false);
            }
            handler.postDelayed(this, 1000);
        }
    };

    private void iniciarRelogioEControle() {
        handler.post(new Runnable() {
            @Override
            public void run() {
                SimpleDateFormat sdf = new SimpleDateFormat("HH:mm:ss", Locale.getDefault());
                txtRelogio.setText("RELOGIO: " + sdf.format(new Date()));
                handler.postDelayed(this, 500);
            }
        });
    }

    private void executarVarreduraCompleta(boolean forcarManual) {
        if (analisandoAgora) return;
        analisandoAgora = true;

        if (forcarManual) {
            txtPrincipal.setText("ESCANEANDO...");
            txtPrincipal.setTextColor(Color.parseColor("#40C4FF"));
            txtSub.setText("Analisando velas e IA...");
        }

        Bitmap bmp = capturarTela();
        if (bmp == null) {
            analisandoAgora = false;
            txtSub.setText("Aguardando permissao de captura de tela...");
            return;
        }

        List<VelaInfo> velas = extrairVelasDoGrafico(bmp);
        if (velas.size() < 6) {
            bmp.recycle();
            analisandoAgora = false;
            txtTrend.setText("Sem Grafico");
            txtLastCandle.setText("--");
            txtPattern.setText("Abra Corretora");
            txtQuality.setText("Baixa");
            barraForca.setProgress(15);
            txtForcaPct.setText("15%");
            return;
        }

        VelaInfo atual = velas.get(velas.size() - 1);
        VelaInfo ant1 = velas.get(velas.size() - 2);
        VelaInfo ant2 = velas.get(velas.size() - 3);
        VelaInfo ant3 = velas.get(velas.size() - 4);

        // Calcula forca real da vela atual em %
        int alturaTotal = Math.max(1, atual.fundo - atual.topo);
        int forcaVela = Math.min(99, Math.max(18, (atual.corpo * 100) / alturaTotal));
        barraForca.setProgress(forcaVela);
        txtForcaPct.setText(forcaVela + "%");

        txtLastCandle.setText(atual.verde ? "Alta (Verde)" : (atual.vermelha ? "Baixa (Verm)" : "Doji"));
        txtLastCandle.setTextColor(Color.parseColor(atual.verde ? "#00E676" : (atual.vermelha ? "#FF5252" : "#FFD54F")));

        // Tendencia macro com leitura ampla (ate 18 velas)
        int inicioMacro = Math.max(0, velas.size() - 18);
        VelaInfo vIni = velas.get(inicioMacro);
        int deltaMacro = vIni.fechamento - atual.fechamento; // positivo = subindo (Y menor)
        String tendencia;
        if (deltaMacro > 35) {
            tendencia = "Alta Forte";
            txtTrend.setTextColor(Color.parseColor("#00E676"));
        } else if (deltaMacro < -35) {
            tendencia = "Baixa Forte";
            txtTrend.setTextColor(Color.parseColor("#FF5252"));
        } else {
            tendencia = "Lateral / Ruido";
            txtTrend.setTextColor(Color.parseColor("#FFD54F"));
        }
        txtTrend.setText(tendencia);

        // Zonas de Suporte e Resistencia forte nas ultimas 18 velas
        int minTopoRes = Integer.MAX_VALUE;
        int maxFundoSup = Integer.MIN_VALUE;
        for (int i = inicioMacro; i < velas.size() - 1; i++) {
            if (velas.get(i).topo < minTopoRes) minTopoRes = velas.get(i).topo;
            if (velas.get(i).fundo > maxFundoSup) maxFundoSup = velas.get(i).fundo;
        }
        int toquesRes = 0, toquesSup = 0;
        for (int i = inicioMacro; i < velas.size() - 1; i++) {
            if (Math.abs(velas.get(i).topo - minTopoRes) <= 14) toquesRes++;
            if (Math.abs(velas.get(i).fundo - maxFundoSup) <= 14) toquesSup++;
        }
        boolean emResistenciaForte = (toquesRes >= 2) && (Math.abs(atual.topo - minTopoRes) <= 16);
        boolean emSuporteForte = (toquesSup >= 2) && (Math.abs(atual.fundo - maxFundoSup) <= 16);

        long agoraMs = System.currentTimeMillis();
        int segAtual = (int) ((agoraMs / 1000) % 60);
        int minAtual = (int) ((agoraMs / 60000) % 5);
        int segRestanteM5 = (4 - minAtual) * 60 + (60 - segAtual);

        String sinal = "AGUARDAR";
        String motivo = "Analisando melhor gatilho...";
        String estrategia = "Filtro Ruido";
        int confianca = forcaVela;

        if (timeframeAtual.equals("10s")) {
            // 10s: Fluxo continuo de 3 velas + tendencia
            if (atual.verde && ant1.verde && ant2.verde && deltaMacro > 25 && forcaVela >= 55) {
                sinal = "COMPRA";
                estrategia = "Fluxo 10s Alta";
                motivo = "3 velas verdes + tendencia alta";
                confianca = Math.min(96, forcaVela + 15);
            } else if (atual.vermelha && ant1.vermelha && ant2.vermelha && deltaMacro < -25 && forcaVela >= 55) {
                sinal = "VENDA";
                estrategia = "Fluxo 10s Baixa";
                motivo = "3 velas vermelhas + tendencia baixa";
                confianca = Math.min(96, forcaVela + 15);
            } else {
                motivo = "Aguardando fluxo forte de 3 velas";
            }
        } else if (timeframeAtual.equals("M1")) {
            // M1: Retracao APENAS em S/R forte dentro dos primeiros 30s OU Fluxo limpo sem alta volatilidade
            boolean altaVolatilidade = (atual.pavioSup + atual.pavioInf) > (atual.corpo * 1.6);
            if (segAtual >= 53 && segAtual <= 58) {
                // Pre-alerta antecipado com segundos de antecedencia
                if (!altaVolatilidade && ant1.verde && ant2.verde && deltaMacro > 30) {
                    sinal = "PREPARE COMPRA";
                    estrategia = "Pre-Alerta Fluxo";
                    motivo = "Entre em " + (60 - segAtual) + "s na virada da vela";
                    confianca = 84;
                } else if (!altaVolatilidade && ant1.vermelha && ant2.vermelha && deltaMacro < -30) {
                    sinal = "PREPARE VENDA";
                    estrategia = "Pre-Alerta Fluxo";
                    motivo = "Entre em " + (60 - segAtual) + "s na virada da vela";
                    confianca = 84;
                }
            } else if (segAtual <= 30 && emSuporteForte && atual.pavioInf > atual.corpo * 0.7) {
                sinal = "COMPRA";
                estrategia = "Retracao Sup. M1";
                motivo = "Toque em Suporte Forte (" + toquesSup + "x)";
                confianca = 88;
            } else if (segAtual <= 30 && emResistenciaForte && atual.pavioSup > atual.corpo * 0.7) {
                sinal = "VENDA";
                estrategia = "Retracao Res. M1";
                motivo = "Toque em Resistencia Forte (" + toquesRes + "x)";
                confianca = 88;
            } else if (!altaVolatilidade && atual.verde && ant1.verde && ant2.verde && deltaMacro > 30 && forcaVela >= 60) {
                sinal = "COMPRA";
                estrategia = "Fluxo Limpo M1";
                motivo = "Continuidade sem volatilidade";
                confianca = 86;
            } else if (!altaVolatilidade && atual.vermelha && ant1.vermelha && ant2.vermelha && deltaMacro < -30 && forcaVela >= 60) {
                sinal = "VENDA";
                estrategia = "Fluxo Limpo M1";
                motivo = "Continuidade sem volatilidade";
                confianca = 86;
            } else {
                motivo = altaVolatilidade ? "Volatilidade alta - filtrando ruido" : "Sem S/R forte ou fluxo limpo";
            }
        } else {
            // M5: Retracao ate 2m30s (150s) do termino em S/R forte OU Fluxo de Vela separado
            if (segRestanteM5 >= 150 && emSuporteForte && atual.pavioInf >= atual.corpo * 0.6) {
                sinal = "COMPRA";
                estrategia = "Retracao S/R M5";
                motivo = "Suporte forte (" + segRestanteM5 + "s p/ fechar)";
                confianca = 90;
            } else if (segRestanteM5 >= 150 && emResistenciaForte && atual.pavioSup >= atual.corpo * 0.6) {
                sinal = "VENDA";
                estrategia = "Retracao S/R M5";
                motivo = "Resistencia forte (" + segRestanteM5 + "s p/ fechar)";
                confianca = 90;
            } else if (!emSuporteForte && !emResistenciaForte && atual.verde && ant1.verde && ant2.verde && forcaVela >= 65) {
                sinal = "COMPRA";
                estrategia = "Fluxo Vela M5";
                motivo = "3 velas de forca sem obstaculo S/R";
                confianca = 87;
            } else if (!emSuporteForte && !emResistenciaForte && atual.vermelha && ant1.vermelha && ant2.vermelha && forcaVela >= 65) {
                sinal = "VENDA";
                estrategia = "Fluxo Vela M5";
                motivo = "3 velas de forca sem obstaculo S/R";
                confianca = 87;
            } else {
                motivo = "M5: Aguardando S/R (<2m30) ou Fluxo limpo";
            }
        }

        // Consulta Gemini Cloud em paralelo a cada 5s para refinar confianca sem travar
        if (agoraMs - ultimaChamadaIA > 5000 && GEMINI_API_KEY.length() > 10) {
            ultimaChamadaIA = agoraMs;
            final Bitmap bmpIa = Bitmap.createScaledBitmap(bmp, 480, (int) (480f * screenHeight / screenWidth), true);
            final String tfSnap = timeframeAtual;
            iaExecutor.execute(() -> {
                consultarGeminiAsync(bmpIa, tfSnap);
                bmpIa.recycle();
            });
        }

        if (!ultimoCacheIA.isEmpty() && sinal.equals("AGUARDAR") && forcarManual && ultimoForcaIA >= 82) {
            sinal = ultimoCacheIA;
            estrategia = "IA Cloud Vision";
            motivo = "Confirmacao visual IA (" + ultimoForcaIA + "%)";
            confianca = ultimoForcaIA;
        }

        txtPattern.setText(estrategia);
        txtQuality.setText(confianca >= 82 ? "Alta (" + confianca + "%)" : (confianca >= 60 ? "Media (" + confianca + "%)" : "Baixa"));
        txtQuality.setTextColor(Color.parseColor(confianca >= 82 ? "#00E676" : (confianca >= 60 ? "#FFD54F" : "#FF8A80")));

        if (sinal.startsWith("PREPARE")) {
            txtPrincipal.setText(sinal);
            txtPrincipal.setTextColor(Color.parseColor("#FFD54F"));
            visorBox.setBackground(criarCaixa("#2B240E", "#FFD54F", 14));
            txtSub.setText(motivo);
        } else if (sinal.equals("COMPRA") || sinal.equals("VENDA")) {
            boolean isCompra = sinal.equals("COMPRA");
            txtPrincipal.setText(sinal + " (" + confianca + "%)");
            txtPrincipal.setTextColor(Color.parseColor(isCompra ? "#00E676" : "#FF5252"));
            visorBox.setBackground(criarCaixa(isCompra ? "#0B291E" : "#2D1114", isCompra ? "#00E676" : "#FF5252", 14));
            txtSub.setText(motivo + " | Exp: " + expiracaoSegundos + "s");

            if (!sinalTravado) {
                sinalTravado = true;
                direcaoOperacao = sinal;
                precoEntradaY = atual.fechamento;
                agendarVerificacaoResultado(expiracaoSegundos);
            }
        } else {
            txtPrincipal.setText("AGUARDANDO");
            txtPrincipal.setTextColor(Color.parseColor("#ECEFF1"));
            visorBox.setBackground(criarCaixa("#102029", "#244759", 14));
            txtSub.setText(motivo);
        }

        bmp.recycle();
        analisandoAgora = false;
    }

    private void agendarVerificacaoResultado(int segundos) {
        handler.postDelayed(() -> {
            if (placarAuto && precoEntradaY > 0) {
                Bitmap bmpFim = capturarTela();
                if (bmpFim != null) {
                    List<VelaInfo> velasFim = extrairVelasDoGrafico(bmpFim);
                    if (!velasFim.isEmpty()) {
                        VelaInfo ultima = velasFim.get(velasFim.size() - 1);
                        float precoSaidaY = ultima.fechamento;
                        boolean ganhou;
                        if (direcaoOperacao.equals("COMPRA")) {
                            ganhou = (precoSaidaY < precoEntradaY - 2) || (Math.abs(precoSaidaY - precoEntradaY) <= 2 && ultima.verde);
                        } else {
                            ganhou = (precoSaidaY > precoEntradaY + 2) || (Math.abs(precoSaidaY - precoEntradaY) <= 2 && ultima.vermelha);
                        }
                        if (ganhou) wins++;
                        else losses++;
                        atualizarPlacar();
                    }
                    bmpFim.recycle();
                }
            }
            sinalTravado = false;
            precoEntradaY = -1f;
        }, segundos * 1000L);
    }

    private List<VelaInfo> extrairVelasDoGrafico(Bitmap bmp) {
        List<VelaInfo> lista = new ArrayList<>();
        int w = bmp.getWidth();
        int h = bmp.getHeight();
        int xIni = (int) (w * 0.08f);
        int xFim = (int) (w * 0.86f);
        int yIni = (int) (h * 0.22f);
        int yFim = (int) (h * 0.74f);
        int passoX = Math.max(4, (xFim - xIni) / 48);

        for (int x = xIni; x < xFim; x += passoX) {
            int minY = Integer.MAX_VALUE;
            int maxY = Integer.MIN_VALUE;
            int verdes = 0, vermelhas = 0;

            for (int y = yIni; y < yFim; y += 3) {
                int c = bmp.getPixel(x, y);
                int r = Color.red(c);
                int g = Color.green(c);
                int b = Color.blue(c);

                boolean isVerde = (g > r + 28 && g > 105 && g > b + 15) || (g > 140 && b > 120 && r < 95);
                boolean isVerm = (r > g + 28 && r > 115 && r > b + 15) || (r > 150 && b > 90 && g < 95);

                if (isVerde || isVerm) {
                    if (y < minY) minY = y;
                    if (y > maxY) maxY = y;
                    if (isVerde) verdes++;
                    if (isVerm) vermelhas++;
                }
            }

            if (minY < maxY && (verdes + vermelhas) >= 3) {
                VelaInfo v = new VelaInfo();
                v.topo = minY;
                v.fundo = maxY;
                v.verde = verdes >= vermelhas;
                v.vermelha = vermelhas > verdes;
                int margem = Math.max(2, (maxY - minY) / 5);
                v.abertura = v.verde ? (maxY - margem) : (minY + margem);
                v.fechamento = v.verde ? (minY + margem) : (maxY - margem);
                v.corpo = Math.abs(v.fechamento - v.abertura);
                v.pavioSup = Math.min(v.abertura, v.fechamento) - v.topo;
                v.pavioInf = v.fundo - Math.max(v.abertura, v.fechamento);
                lista.add(v);
            }
        }
        return lista;
    }

    private void consultarGeminiAsync(Bitmap bmp, String tf) {
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.JPEG, 60, baos);
            String b64 = android.util.Base64.encodeToString(baos.toByteArray(), android.util.Base64.NO_WRAP);

            JSONObject partImg = new JSONObject();
            JSONObject inlineData = new JSONObject();
            inlineData.put("mime_type", "image/jpeg");
            inlineData.put("data", b64);
            partImg.put("inline_data", inlineData);

            JSONObject partTxt = new JSONObject();
            partTxt.put("text", "Analise o grafico de velas (" + tf + "). Responda EXATAMENTE no formato: DIRECAO|FORCA onde DIRECAO e COMPRA, VENDA ou AGUARDAR e FORCA e numero 0 a 100.");

            JSONArray parts = new JSONArray();
            parts.put(partImg);
            parts.put(partTxt);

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
            conn.setConnectTimeout(4000);
            conn.setReadTimeout(4000);
            conn.setDoOutput(true);

            OutputStream os = conn.getOutputStream();
            os.write(body.toString().getBytes("UTF-8"));
            os.close();

            if (conn.getResponseCode() == 200) {
                BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
                br.close();

                JSONObject respJson = new JSONObject(sb.toString());
                String txt = respJson.getJSONArray("candidates").getJSONObject(0)
                        .getJSONObject("content").getJSONArray("parts").getJSONObject(0)
                        .getString("text").trim().toUpperCase();

                String[] partes = txt.split(Pattern.quote("|"));
                if (partes.length >= 2) {
                    String dir = partes[0].trim();
                    int f = Integer.parseInt(partes[1].replaceAll("[^0-9]", ""));
                    if (dir.contains("COMPRA")) ultimoCacheIA = "COMPRA";
                    else if (dir.contains("VENDA")) ultimoCacheIA = "VENDA";
                    else ultimoCacheIA = "";
                    ultimoForcaIA = f;
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void atualizarPlacar() {
        txtWins.setText("WIN: " + wins);
        txtLosses.setText("LOSS: " + losses);
    }

    private TextView criarCardInfo(LinearLayout pai, String titulo, String valor) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(criarCaixa("#101F28", "#1E3A4A", 10));
        card.setPadding(10, 8, 10, 8);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(3, 0, 3, 0);
        card.setLayoutParams(lp);

        TextView tvTit = new TextView(this);
        tvTit.setText(titulo);
        tvTit.setTextColor(Color.parseColor("#78909C"));
        tvTit.setTextSize(10);

        TextView tvVal = new TextView(this);
        tvVal.setText(valor);
        tvVal.setTextColor(Color.WHITE);
        tvVal.setTextSize(11);
        tvVal.setTypeface(null, Typeface.BOLD);

        card.addView(tvTit);
        card.addView(tvVal);
        pai.addView(card);
        return tvVal;
    }

    private Button criarBotaoPequeno(String texto, String corFundo, String corTexto) {
        Button b = new Button(this);
        b.setText(texto);
        b.setTextColor(Color.parseColor(corTexto));
        b.setTextSize(10);
        b.setTypeface(null, Typeface.BOLD);
        b.setBackground(criarCaixa(corFundo, "#2B4C5E", 8));
        b.setPadding(12, 4, 12, 4);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 52);
        lp.setMargins(4, 0, 0, 0);
        b.setLayoutParams(lp);
        return b;
    }

    private Button criarBotaoAcao(String texto, String corFundo, String corTexto, float peso) {
        Button b = new Button(this);
        b.setText(texto);
        b.setTextColor(Color.parseColor(corTexto));
        b.setTextSize(11);
        b.setTypeface(null, Typeface.BOLD);
        b.setBackground(criarCaixa(corFundo, "#264B5E", 10));
        b.setPadding(6, 6, 6, 6);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, 64, peso);
        lp.setMargins(3, 0, 3, 0);
        b.setLayoutParams(lp);
        return b;
    }

    private GradientDrawable criarCaixa(String corFundo, String corBorda, int raio) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(corFundo));
        gd.setStroke(2, Color.parseColor(corBorda));
        gd.setCornerRadius(raio);
        return gd;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        escaneandoAuto = false;
        handler.removeCallbacksAndMessages(null);
        if (virtualDisplay != null) virtualDisplay.release();
        if (imageReader != null) imageReader.close();
        if (mediaProjection != null) mediaProjection.stop();
        if (rootView != null && windowManager != null) windowManager.removeView(rootView);
    }
}
