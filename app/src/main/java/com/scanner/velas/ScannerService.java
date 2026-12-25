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
import java.io.ByteArrayOutputStream;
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
import java.util.Scanner;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

public class ScannerService extends Service {

    private static final String GEMINI_API_KEY = "AQ.Ab8RN6K5ITwk_JZPgN4HdzU9qyALGMRKH-6eBMONKM_irkdP0g";

    private WindowManager windowManager;
    private LinearLayout rootView, visorBox;
    private TextView txtRelogio, txtLiveBadge, txtWins, txtLosses;
    private TextView txtPrincipal, txtSub, txtForcaValor, txtWeakTag;
    private TextView txtTrend, txtLastCandle, txtPattern, txtQuality;
    private Button btnScan, btn10s, btnM1, btnM2, btnM5;
    private ProgressBar barraForca;

    private MediaProjection mediaProjection;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private int screenWidth, screenHeight, screenDensity;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService iaExecutor = Executors.newSingleThreadExecutor();

    private boolean escaneandoAuto = false;
    private boolean sinalTravado = false;
    private boolean emCooldown = false;
    private int segundosRestantes = 0;
    private int segundosCooldown = 0;
    private int tempoExpiracaoAtual = 60;
    private String modoTempo = "M1";

    private int wins = 0;
    private int losses = 0;
    private int precoEntradaY = 0;
    private String direcaoOperacaoAtual = "";
    private boolean jaContabilizouOperacao = false;

    private int painelX = 18;
    private int painelY = 140;
    private int painelLargura = 540;
    private int painelAlturaEstimada = 640;

    private int framesConfirmados = 0;
    private String direcaoCandidata = "";
    private int scanStep = 0;
    private String parecerIACloud = "";
    private long ultimaChamadaIAMs = 0;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        criarNotificacao();
        if (rootView == null) {
            iniciarJanelaFlutuante();
            iniciarRelogioEControle();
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
                        public void onStop() {
                            stopSelf();
                        }
                    }, handler);
                    configurarCaptura();
                }
            }
        }
        return START_NOT_STICKY;
    }

    private void criarNotificacao() {
        NotificationChannel channel = new NotificationChannel("scanner_kestrel", "Kestrel AI Scanner", NotificationManager.IMPORTANCE_LOW);
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
        Notification notification = new Notification.Builder(this, "scanner_kestrel")
                .setContentTitle("KESTREL SCANNER IA 鈥� Ativo")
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

    private boolean estaDentroDoPainel(int px, int py) {
        int left = screenWidth - painelX - painelLargura - 12;
        int right = screenWidth - painelX + 12;
        int top = painelY - 12;
        int bottom = painelY + painelAlturaEstimada + 12;
        return (px >= left && px <= right && py >= top && py <= bottom);
    }

    private void iniciarJanelaFlutuante() {
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        rootView = new LinearLayout(this);
        rootView.setOrientation(LinearLayout.VERTICAL);

        // CARD SUPERIOR: VIT脫RIAS / DERROTAS + BOT脙O ZERAR
        LinearLayout cardPlacar = new LinearLayout(this);
        cardPlacar.setOrientation(LinearLayout.HORIZONTAL);
        cardPlacar.setGravity(Gravity.CENTER_VERTICAL);
        cardPlacar.setBackground(criarCard("#F20B1317", "#1B3B3B", 24));
        cardPlacar.setPadding(16, 12, 14, 12);
        LinearLayout.LayoutParams cardPlacarLp = new LinearLayout.LayoutParams(painelLargura, LinearLayout.LayoutParams.WRAP_CONTENT);
        cardPlacarLp.setMargins(0, 0, 0, 8);
        cardPlacar.setLayoutParams(cardPlacarLp);

        LinearLayout colWins = new LinearLayout(this);
        colWins.setOrientation(LinearLayout.VERTICAL);
        colWins.setGravity(Gravity.CENTER);
        colWins.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView lblWins = new TextView(this);
        lblWins.setText("VIT脫RIAS");
        lblWins.setTextColor(Color.parseColor("#8FA3B0"));
        lblWins.setTextSize(9);
        lblWins.setTypeface(null, Typeface.BOLD);
        txtWins = new TextView(this);
        txtWins.setText("0");
        txtWins.setTextColor(Color.parseColor("#00E676"));
        txtWins.setTextSize(25);
        txtWins.setTypeface(null, Typeface.BOLD);
        colWins.addView(lblWins);
        colWins.addView(txtWins);

        View divisor = new View(this);
        divisor.setBackgroundColor(Color.parseColor("#1A2D36"));
        divisor.setLayoutParams(new LinearLayout.LayoutParams(2, 48));

        LinearLayout colLosses = new LinearLayout(this);
        colLosses.setOrientation(LinearLayout.VERTICAL);
        colLosses.setGravity(Gravity.CENTER);
        colLosses.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView lblLosses = new TextView(this);
        lblLosses.setText("DERROTAS");
        lblLosses.setTextColor(Color.parseColor("#8FA3B0"));
        lblLosses.setTextSize(9);
        lblLosses.setTypeface(null, Typeface.BOLD);
        txtLosses = new TextView(this);
        txtLosses.setText("0");
        txtLosses.setTextColor(Color.parseColor("#FF5252"));
        txtLosses.setTextSize(25);
        txtLosses.setTypeface(null, Typeface.BOLD);
        colLosses.addView(lblLosses);
        colLosses.addView(txtLosses);

        Button btnZerar = new Button(this);
        btnZerar.setText("ZERAR");
        btnZerar.setTextColor(Color.WHITE);
        btnZerar.setTextSize(9);
        btnZerar.setTypeface(null, Typeface.BOLD);
        btnZerar.setPadding(0, 0, 0, 0);
        btnZerar.setBackground(criarCard("#182730", "#2E4756", 12));
        btnZerar.setOnClickListener(v -> {
            wins = 0;
            losses = 0;
            atualizarPlacar();
        });

        cardPlacar.addView(colWins);
        cardPlacar.addView(divisor);
        cardPlacar.addView(colLosses);
        cardPlacar.addView(btnZerar, new LinearLayout.LayoutParams(94, 54));
        rootView.addView(cardPlacar);

        // CARD PRINCIPAL: KESTREL + REL脫GIO DESTACADO + AO VIVO
        LinearLayout painel = new LinearLayout(this);
        painel.setOrientation(LinearLayout.VERTICAL);
        painel.setBackground(criarCard("#F20B1317", "#1B3B3B", 26));
        painel.setPadding(18, 15, 18, 15);
        painel.setLayoutParams(new LinearLayout.LayoutParams(painelLargura, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout topo = new LinearLayout(this);
        topo.setOrientation(LinearLayout.HORIZONTAL);
        topo.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams topoLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        topoLp.setMargins(0, 0, 0, 10);
        topo.setLayoutParams(topoLp);

        TextView logoIcon = new TextView(this);
        logoIcon.setText("鈼� ");
        logoIcon.setTextColor(Color.parseColor("#00E5FF"));
        logoIcon.setTextSize(13);

        TextView marca = new TextView(this);
        marca.setText("KESTREL");
        marca.setTextColor(Color.WHITE);
        marca.setTextSize(10);
        marca.setTypeface(null, Typeface.BOLD);
        marca.setSingleLine(true);
        marca.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        txtRelogio = new TextView(this);
        txtRelogio.setText("00:00:00");
        txtRelogio.setTextColor(Color.parseColor("#00E5FF"));
        txtRelogio.setTextSize(12);
        txtRelogio.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        txtRelogio.setBackground(criarCard("#11232C", "#1F4252", 10));
        txtRelogio.setPadding(10, 4, 10, 4);
        LinearLayout.LayoutParams relLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        relLp.setMargins(0, 0, 8, 0);
        txtRelogio.setLayoutParams(relLp);

        txtLiveBadge = new TextView(this);
        txtLiveBadge.setText("鈼� VIVO");
        txtLiveBadge.setTextColor(Color.parseColor("#00E676"));
        txtLiveBadge.setTextSize(9);
        txtLiveBadge.setTypeface(null, Typeface.BOLD);
        txtLiveBadge.setBackground(criarCard("#0B2920", "#00E676", 10));
        txtLiveBadge.setPadding(9, 4, 9, 4);
        txtLiveBadge.setOnClickListener(v -> {
            escaneandoAuto = !escaneandoAuto;
            txtLiveBadge.setText(escaneandoAuto ? "鈼� AUTO" : "鈼� VIVO");
            txtLiveBadge.setTextColor(escaneandoAuto ? Color.parseColor("#00E5FF") : Color.parseColor("#00E676"));
            if (escaneandoAuto) loopAuto();
        });

        TextView btnFechar = new TextView(this);
        btnFechar.setText("  鉁�");
        btnFechar.setTextColor(Color.parseColor("#607D8B"));
        btnFechar.setTextSize(13);
        btnFechar.setOnClickListener(v -> stopSelf());

        topo.addView(logoIcon);
        topo.addView(marca);
        topo.addView(txtRelogio);
        topo.addView(txtLiveBadge);
        topo.addView(btnFechar);
        painel.addView(topo);

        // VISOR CENTRAL
        visorBox = new LinearLayout(this);
        visorBox.setOrientation(LinearLayout.VERTICAL);
        visorBox.setGravity(Gravity.CENTER);
        visorBox.setBackground(criarGradiente("#0E2A32", "#123D46", "#00E5FF", 18));
        visorBox.setPadding(12, 16, 12, 16);

        txtPrincipal = new TextView(this);
        txtPrincipal.setText("AGUARDANDO");
        txtPrincipal.setTextColor(Color.WHITE);
        txtPrincipal.setTextSize(20);
        txtPrincipal.setTypeface(null, Typeface.BOLD);
        txtPrincipal.setSingleLine(true);
        txtPrincipal.setGravity(Gravity.CENTER);

        txtSub = new TextView(this);
        txtSub.setText("Sem sinal claro - aguardando...");
        txtSub.setTextColor(Color.parseColor("#B0C4CE"));
        txtSub.setTextSize(10);
        txtSub.setGravity(Gravity.CENTER);

        visorBox.addView(txtPrincipal);
        visorBox.addView(txtSub);
        painel.addView(visorBox);

        // BARRA DE FOR脟A DO SINAL
        LinearLayout rowForca = new LinearLayout(this);
        rowForca.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rfLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rfLp.setMargins(2, 10, 2, 3);
        rowForca.setLayoutParams(rfLp);

        TextView lblForca = new TextView(this);
        lblForca.setText("For莽a do sinal");
        lblForca.setTextColor(Color.parseColor("#8FA3B0"));
        lblForca.setTextSize(9);
        lblForca.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        txtForcaValor = new TextView(this);
        txtForcaValor.setText("0%");
        txtForcaValor.setTextColor(Color.parseColor("#00E676"));
        txtForcaValor.setTextSize(9);
        txtForcaValor.setTypeface(null, Typeface.BOLD);

        rowForca.addView(lblForca);
        rowForca.addView(txtForcaValor);
        painel.addView(rowForca);

        barraForca = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        barraForca.setMax(100);
        barraForca.setProgress(0);
        painel.addView(barraForca);

        LinearLayout rowWeak = new LinearLayout(this);
        rowWeak.setOrientation(LinearLayout.HORIZONTAL);
        rowWeak.setGravity(Gravity.END);
        txtWeakTag = new TextView(this);
        txtWeakTag.setText("m铆n. 75%");
        txtWeakTag.setTextColor(Color.parseColor("#546E7A"));
        txtWeakTag.setTextSize(8);
        rowWeak.addView(txtWeakTag);
        painel.addView(rowWeak);

        // GRADE 2x2 COM 脥CONES
        LinearLayout grid1 = new LinearLayout(this);
        grid1.setOrientation(LinearLayout.HORIZONTAL);
        txtTrend = criarCardComIcone(grid1, "鈫�", "#00E676", "Tend锚ncia", "Neutra");
        txtLastCandle = criarCardComIcone(grid1, "鈻�", "#FF5252", "脷ltima vela", "--");
        painel.addView(grid1);

        LinearLayout grid2 = new LinearLayout(this);
        grid2.setOrientation(LinearLayout.HORIZONTAL);
        txtPattern = criarCardComIcone(grid2, "鉂�", "#00E5FF", "Padr茫o", "Nenhum");
        txtQuality = criarCardComIcone(grid2, "鉁�", "#B388FF", "Qualidade", "Baixa");
        painel.addView(grid2);

        // BOT脙O LARGO ESCANEAR
        btnScan = new Button(this);
        btnScan.setText("ESCANEAR");
        btnScan.setTextColor(Color.WHITE);
        btnScan.setTextSize(12);
        btnScan.setPadding(0, 0, 0, 0);
        btnScan.setTypeface(null, Typeface.BOLD);
        btnScan.setBackground(criarGradiente("#11404A", "#195B69", "#00E5FF", 16));
        LinearLayout.LayoutParams scanLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 72);
        scanLp.setMargins(0, 12, 0, 8);
        btnScan.setLayoutParams(scanLp);
        btnScan.setOnClickListener(v -> {
            sinalTravado = false;
            emCooldown = false;
            framesConfirmados = 0;
            direcaoCandidata = "";
            parecerIACloud = "";
            btnScan.setText("ANALISANDO...");
            exibirEstadoScanning("Leitura manual instant芒nea...");
            handler.postDelayed(() -> {
                capturarEAnalisar(true);
                btnScan.setText("ESCANEAR");
            }, 180);
        });
        painel.addView(btnScan);

        // SELETOR DE TIMEFRAME: 10s | M1 | M2 (2m no M1) | M5
        LinearLayout rowTempo = new LinearLayout(this);
        rowTempo.setOrientation(LinearLayout.HORIZONTAL);
        btn10s = criarBotaoTempo("10s", false);
        btnM1 = criarBotaoTempo("M1", true);
        btnM2 = criarBotaoTempo("M2", false);
        btnM5 = criarBotaoTempo("M5", false);

        btn10s.setOnClickListener(v -> selecionarTempo("10s", 10));
        btnM1.setOnClickListener(v -> selecionarTempo("M1", 60));
        btnM2.setOnClickListener(v -> selecionarTempo("M2", 120));
        btnM5.setOnClickListener(v -> selecionarTempo("M5", 300));

        LinearLayout.LayoutParams tp1 = new LinearLayout.LayoutParams(0, 44, 1f);
        LinearLayout.LayoutParams tp2 = new LinearLayout.LayoutParams(0, 44, 1f);
        tp2.setMargins(4, 0, 2, 0);
        LinearLayout.LayoutParams tp3 = new LinearLayout.LayoutParams(0, 44, 1f);
        tp3.setMargins(2, 0, 4, 0);
        LinearLayout.LayoutParams tp4 = new LinearLayout.LayoutParams(0, 44, 1f);

        rowTempo.addView(btn10s, tp1);
        rowTempo.addView(btnM1, tp2);
        rowTempo.addView(btnM2, tp3);
        rowTempo.addView(btnM5, tp4);
        painel.addView(rowTempo);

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
        params.gravity = Gravity.TOP | Gravity.END;
        params.x = painelX;
        params.y = painelY;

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
                        params.x = initialX - (int) (event.getRawX() - initialTouchX);
                        params.y = initialY + (int) (event.getRawY() - initialTouchY);
                        painelX = params.x;
                        painelY = params.y;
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

    private TextView criarCardComIcone(LinearLayout linha, String icone, String corIcone, String titulo, String valorInicial) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setBackground(criarCard("#111D24", "#1C313D", 14));
        box.setPadding(10, 8, 10, 8);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(3, 6, 3, 0);
        box.setLayoutParams(lp);

        TextView tvIcon = new TextView(this);
        tvIcon.setText(icone);
        tvIcon.setTextColor(Color.parseColor(corIcone));
        tvIcon.setTextSize(12);
        tvIcon.setGravity(Gravity.CENTER);
        tvIcon.setBackground(criarCard("#172731", "#253E4D", 16));
        LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(38, 38);
        icLp.setMargins(0, 0, 8, 0);
        box.addView(tvIcon, icLp);

        LinearLayout textos = new LinearLayout(this);
        textos.setOrientation(LinearLayout.VERTICAL);
        TextView lbl = new TextView(this);
        lbl.setText(titulo);
        lbl.setTextColor(Color.parseColor("#78909C"));
        lbl.setTextSize(8);

        TextView val = new TextView(this);
        val.setText(valorInicial);
        val.setTextColor(Color.WHITE);
        val.setTextSize(10);
        val.setTypeface(null, Typeface.BOLD);
        val.setSingleLine(true);

        textos.addView(lbl);
        textos.addView(val);
        box.addView(textos);
        linha.addView(box);
        return val;
    }

    private Button criarBotaoTempo(String texto, boolean ativo) {
        Button b = new Button(this);
        b.setText(texto);
        b.setTextSize(10);
        b.setPadding(0, 0, 0, 0);
        b.setTypeface(null, Typeface.BOLD);
        b.setTextColor(ativo ? Color.BLACK : Color.WHITE);
        b.setBackground(criarCard(ativo ? "#00E676" : "#132029", "#243B4A", 10));
        return b;
    }

    private void selecionarTempo(String modo, int segundosExpiracao) {
        modoTempo = modo;
        tempoExpiracaoAtual = segundosExpiracao;
        sinalTravado = false;
        emCooldown = false;
        framesConfirmados = 0;
        direcaoCandidata = "";

        btn10s.setBackground(criarCard(modo.equals("10s") ? "#00E676" : "#132029", "#243B4A", 10));
        btn10s.setTextColor(modo.equals("10s") ? Color.BLACK : Color.WHITE);

        btnM1.setBackground(criarCard(modo.equals("M1") ? "#00E676" : "#132029", "#243B4A", 10));
        btnM1.setTextColor(modo.equals("M1") ? Color.BLACK : Color.WHITE);

        btnM2.setBackground(criarCard(modo.equals("M2") ? "#00E676" : "#132029", "#243B4A", 10));
        btnM2.setTextColor(modo.equals("M2") ? Color.BLACK : Color.WHITE);

        btnM5.setBackground(criarCard(modo.equals("M5") ? "#00E676" : "#132029", "#243B4A", 10));
        btnM5.setTextColor(modo.equals("M5") ? Color.BLACK : Color.WHITE);

        String desc = modo.equals("M2") ? "M2 (2m no M1) pronto" : "Modo " + modoTempo + " pronto";
        exibirEstadoWait(desc + " - aguardando...");
    }

    private void atualizarPlacar() {
        txtWins.setText(String.valueOf(wins));
        txtLosses.setText(String.valueOf(losses));
    }

    private void exibirEstadoScanning(String detalhe) {
        visorBox.setBackground(criarGradiente("#0D2B33", "#113C44", "#00E5FF", 18));
        String pontos = (scanStep % 3 == 0) ? "." : ((scanStep % 3 == 1) ? ".." : "...");
        scanStep++;
        txtPrincipal.setText("ESCANEANDO" + pontos);
        txtPrincipal.setTextColor(Color.parseColor("#00E5FF"));
        txtSub.setText(detalhe);
    }

    private void exibirEstadoWait(String motivo) {
        visorBox.setBackground(criarCard("#121C24", "#243846", 18));
        txtPrincipal.setText("AGUARDANDO");
        txtPrincipal.setTextColor(Color.parseColor("#CFD8DC"));
        txtSub.setText(motivo);
        barraForca.setProgress(0);
        txtForcaValor.setText("0%");
        txtPattern.setText("Nenhum");
        txtQuality.setText("Baixa");
        txtQuality.setTextColor(Color.parseColor("#90A4AE"));
    }

    private void iniciarRelogioEControle() {
        final SimpleDateFormat sdf = new SimpleDateFormat("HH:mm:ss", Locale.getDefault());
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (txtRelogio != null) {
                    txtRelogio.setText(sdf.format(new Date()));
                }

                if (sinalTravado && segundosRestantes > 0) {
                    segundosRestantes--;
                    if (segundosRestantes > tempoExpiracaoAtual) {
                        int aviso = segundosRestantes - tempoExpiracaoAtual;
                        txtSub.setText("Entre em 00:0" + aviso);
                    } else {
                        txtSub.setText("Ativo (" + modoTempo + ") 鈥� " + segundosRestantes + "s");
                    }

                    if (segundosRestantes == 0) {
                        verificarResultadoOperacaoCorrigido();
                        sinalTravado = false;
                        emCooldown = true;
                        segundosCooldown = modoTempo.equals("M5") ? 35 : (modoTempo.equals("M2") ? 22 : (modoTempo.equals("M1") ? 18 : 6));
                        exibirEstadoWait("Pausa " + segundosCooldown + "s 鈥� Evitando ru铆do");
                    }
                } else if (emCooldown && segundosCooldown > 0) {
                    segundosCooldown--;
                    txtSub.setText("Aguardando pr贸xima vela (" + segundosCooldown + "s)...");
                    if (segundosCooldown == 0) {
                        emCooldown = false;
                        framesConfirmados = 0;
                        direcaoCandidata = "";
                        exibirEstadoWait("Sem sinal claro - aguardando...");
                    }
                }

                handler.postDelayed(this, 1000);
            }
        }, 250);
    }

    private void loopAuto() {
        if (!escaneandoAuto) return;
        if (!sinalTravado && !emCooldown) {
            capturarEAnalisar(false);
        }
        handler.postDelayed(this::loopAuto, 750);
    }

    private void capturarEAnalisar(boolean leituraManual) {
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

            int x = (int) (screenWidth * 0.05);
            int y = (int) (screenHeight * 0.16);
            int w = (int) (screenWidth * 0.62);
            int h = (int) (screenHeight * 0.62);

            if (w > 40 && h > 40) {
                Bitmap recorte = Bitmap.createBitmap(fullBitmap, x, y, w, h);
                analisarGraficoEstiloKestrel(recorte, x, y, leituraManual);
                recorte.recycle();
            }
            fullBitmap.recycle();
        } finally {
            image.close();
        }
    }

    private int[] medirUltimaVelaFechada(Bitmap fullBitmap) {
        int xIni = (int) (screenWidth * 0.48);
        int xFim = (int) (screenWidth * 0.67);
        int yIni = (int) (screenHeight * 0.16);
        int yFim = (int) (screenHeight * 0.78);

        int colunas = 10;
        int fatia = Math.max(1, (xFim - xIni) / colunas);

        int ultimaColunaValida = -1;
        int colV = 0, colR = 0, colY = 0;

        for (int c = colunas - 1; c >= 0; c--) {
            int pxV = 0, pxR = 0, somaY = 0, total = 0;
            for (int x = xIni + c * fatia; x < xIni + (c + 1) * fatia; x += 2) {
                for (int y = yIni; y < yFim; y += 2) {
                    if (estaDentroDoPainel(x, y)) continue;
                    int p = fullBitmap.getPixel(x, y);
                    int r = Color.red(p), g = Color.green(p), b = Color.blue(p);
                    if (g > r + 28 && g > b + 28) {
                        pxV++;
                        somaY += y;
                        total++;
                    } else if (r > g + 28 && r > b + 28) {
                        pxR++;
                        somaY += y;
                        total++;
                    }
                }
            }
            if (total >= 8) {
                int segAtual = Calendar.getInstance().get(Calendar.SECOND);
                if (segAtual <= 3 && ultimaColunaValida == -1 && c > 0) {
                    ultimaColunaValida = -2;
                    continue;
                }
                colV = pxV;
                colR = pxR;
                colY = somaY / total;
                ultimaColunaValida = c;
                break;
            }
        }

        if (ultimaColunaValida < 0) return new int[]{0, 0};
        int corDir = (colV >= colR) ? 1 : -1;
        return new int[]{corDir, colY};
    }

    private void verificarResultadoOperacaoCorrigido() {
        if (jaContabilizouOperacao || imageReader == null) return;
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

            int[] leitura = medirUltimaVelaFechada(fullBitmap);
            fullBitmap.recycle();

            int corVelaFechada = leitura[0];
            int precoSaidaY = leitura[1];
            if (corVelaFechada == 0 || precoSaidaY == 0) return;

            jaContabilizouOperacao = true;
            if (direcaoOperacaoAtual.equals("COMPRA")) {
                if (corVelaFechada == 1 || (precoEntradaY > 0 && precoSaidaY < precoEntradaY - 3)) {
                    wins++;
                } else {
                    losses++;
                }
            } else if (direcaoOperacaoAtual.equals("VENDA")) {
                if (corVelaFechada == -1 || (precoEntradaY > 0 && precoSaidaY > precoEntradaY + 3)) {
                    wins++;
                } else {
                    losses++;
                }
            }
            atualizarPlacar();
        } finally {
            image.close();
        }
    }

    private void analisarGraficoEstiloKestrel(Bitmap area, int offsetX, int offsetY, boolean leituraManual) {
        int largura = area.getWidth();
        int altura = area.getHeight();
        int colunas = 16;
        int fatia = largura / colunas;

        SparseIntArray dir = new SparseIntArray();
        SparseIntArray centroY = new SparseIntArray();
        SparseIntArray topoY = new SparseIntArray();
        SparseIntArray fundoY = new SparseIntArray();

        int resistenciaY = altura;
        int suporteY = 0;
        int colunasAtivas = 0;

        for (int i = 0; i < colunas; i++) {
            int pxV = 0, pxR = 0, somaY = 0, totalPx = 0;
            int minY = altura, maxY = 0;

            for (int x = i * fatia + 2; x < (i + 1) * fatia - 2; x += 2) {
                for (int y = 4; y < altura - 4; y += 2) {
                    if (estaDentroDoPainel(offsetX + x, offsetY + y)) continue;
                    int p = area.getPixel(x, y);
                    int r = Color.red(p), g = Color.green(p), b = Color.blue(p);

                    boolean isVerde = (g > r + 26 && g > b + 26);
                    boolean isVermelho = (r > g + 26 && r > b + 26);

                    if (isVerde || isVermelho) {
                        if (isVerde) pxV++;
                        else pxR++;
                        somaY += y;
                        totalPx++;
                        if (y < minY) minY = y;
                        if (y > maxY) maxY = y;
                    }
                }
            }

            if (totalPx > 6) {
                colunasAtivas++;
                dir.put(i, (pxV >= pxR) ? 1 : -1);
                centroY.put(i, somaY / totalPx);
                topoY.put(i, minY);
                fundoY.put(i, maxY);

                if (i < colunas - 2) {
                    if (minY < resistenciaY) resistenciaY = minY;
                    if (maxY > suporteY) suporteY = maxY;
                }
            }
        }

        if (colunasAtivas < 5) {
            exibirEstadoWait("Gr谩fico n茫o detectado - aguardando...");
            return;
        }

        int alternancias = 0;
        int dirAnteriorLoop = 0;
        for (int i = colunas - 8; i < colunas; i++) {
            int d = dir.get(i);
            if (d != 0) {
                if (dirAnteriorLoop != 0 && d != dirAnteriorLoop) {
                    alternancias++;
                }
                dirAnteriorLoop = d;
            }
        }

        int yIni = 0, cIni = 0;
        for (int i = 2; i <= 6; i++) {
            if (centroY.get(i) > 0) { yIni += centroY.get(i); cIni++; }
        }
        int yFim = 0, cFim = 0;
        for (int i = 10; i <= 14; i++) {
            if (centroY.get(i) > 0) { yFim += centroY.get(i); cFim++; }
        }
        int inclinacao = (cIni > 0 && cFim > 0) ? (yIni / cIni) - (yFim / cFim) : 0;

        double fatorInclinacao = modoTempo.equals("M2") ? 0.065 : 0.055;
        String trendStr = "Neutra";
        if (inclinacao > (altura * fatorInclinacao)) trendStr = "Alta 鈻�";
        else if (inclinacao < -(altura * fatorInclinacao)) trendStr = "Baixa 鈻�";
        txtTrend.setText(trendStr);

        int idxAtual = colunas - 1;
        int idxAnt = colunas - 2;
        int dirAtual = dir.get(idxAtual);
        int dirAnt = dir.get(idxAnt);
        int atualY = centroY.get(idxAtual);
        int atualTopo = topoY.get(idxAtual);
        int atualFundo = fundoY.get(idxAtual);

        txtLastCandle.setText(dirAtual == 1 ? "Alta" : (dirAtual == -1 ? "Baixa" : "--"));
        txtLastCandle.setTextColor(dirAtual == 1 ? Color.parseColor("#00E676") : Color.parseColor("#FF5252"));

        Calendar cal = Calendar.getInstance();
        int seg = cal.get(Calendar.SECOND);
        int min = cal.get(Calendar.MINUTE);

        boolean janelaEntrada = false;
        int expiracaoReal = tempoExpiracaoAtual;

        if (modoTempo.equals("M1") || modoTempo.equals("M2")) {
            janelaEntrada = (seg >= 55 && seg <= 59);
            expiracaoReal = modoTempo.equals("M2") ? 120 : 60;
        } else if (modoTempo.equals("M5")) {
            int restoMin = min % 5;
            janelaEntrada = (restoMin >= 1 && restoMin <= 3 && seg >= 15 && seg <= 45);
            expiracaoReal = ((4 - restoMin) * 60) + (60 - seg);
        } else {
            janelaEntrada = true;
            expiracaoReal = 10;
        }

        if (alternancias >= 5 && !modoTempo.equals("M5")) {
            framesConfirmados = 0;
            direcaoCandidata = "";
            exibirEstadoWait("Muito ru铆do em " + modoTempo + " - aguardando...");
            return;
        }

        String direcaoEncontrada = "";
        String padrao = "Nenhum";
        int score = 0;

        if (modoTempo.equals("M5")) {
            int margemSR = (int) (altura * 0.08);
            boolean tocouSuporte = (atualFundo > 0 && Math.abs(atualFundo - suporteY) <= margemSR);
            boolean tocouResistencia = (atualTopo > 0 && Math.abs(atualTopo - resistenciaY) <= margemSR);
            int alturaVela = Math.max(1, atualFundo - atualTopo);

            if (tocouSuporte && (atualFundo - atualY) > (alturaVela * 0.35)) {
                direcaoEncontrada = "COMPRA";
                padrao = "Rejei莽茫o Sup.";
                score = trendStr.equals("Alta 鈻�") ? 91 : 82;
            } else if (tocouResistencia && (atualY - atualTopo) > (alturaVela * 0.35)) {
                direcaoEncontrada = "VENDA";
                padrao = "Rejei莽茫o Res.";
                score = trendStr.equals("Baixa 鈻�") ? 91 : 82;
            }
        } else {
            String nomePadrao = modoTempo.equals("M2") ? "Fluxo 2m" : "Fluxo 1";
            if (trendStr.equals("Alta 鈻�") && dirAtual == 1 && dirAnt == 1) {
                direcaoEncontrada = "COMPRA";
                padrao = nomePadrao;
                score = Math.min(95, 76 + (Math.abs(inclinacao) * 40 / altura));
            } else if (trendStr.equals("Baixa 鈻�") && dirAtual == -1 && dirAnt == -1) {
                direcaoEncontrada = "VENDA";
                padrao = nomePadrao;
                score = Math.min(95, 76 + (Math.abs(inclinacao) * 40 / altura));
            }
        }

        if (!direcaoEncontrada.isEmpty() && GEMINI_API_KEY != null && !GEMINI_API_KEY.trim().isEmpty()) {
            long agora = System.currentTimeMillis();
            if (agora - ultimaChamadaIAMs > 12000) {
                ultimaChamadaIAMs = agora;
                consultarGeminiCloud(area, direcaoEncontrada, modoTempo);
            }
            if (parecerIACloud.equals("NO")) {
                framesConfirmados = 0;
                direcaoCandidata = "";
                exibirEstadoWait("IA bloqueou ru铆do - aguardando...");
                return;
            } else if (parecerIACloud.equals("YES")) {
                score = Math.min(97, score + 4);
            }
        }

        if (direcaoEncontrada.isEmpty() || score < 75) {
            framesConfirmados = 0;
            direcaoCandidata = "";
            exibirEstadoWait("Sem sinal claro - aguardando...");
            return;
        }

        if (direcaoEncontrada.equals(direcaoCandidata)) {
            framesConfirmados++;
        } else {
            direcaoCandidata = direcaoEncontrada;
            framesConfirmados = 1;
        }

        txtPattern.setText(padrao);
        txtQuality.setText(score >= 85 ? "Alta" : "M茅dia");
        txtQuality.setTextColor(score >= 85 ? Color.parseColor("#00E676") : Color.parseColor("#FFD600"));
        barraForca.setProgress(score);
        txtForcaValor.setText(score + "%");

        int exigido = leituraManual ? 1 : 3;
        if (framesConfirmados < exigido) {
            exibirEstadoScanning("Confirmando " + direcaoEncontrada + " (" + framesConfirmados + "/" + exigido + ")");
            return;
        }

        if (!leituraManual && !janelaEntrada) {
            exibirEstadoScanning("Alinhado " + direcaoEncontrada + " 鈥� Vela (" + seg + "s)");
            return;
        }

        sinalTravado = true;
        direcaoOperacaoAtual = direcaoEncontrada;
        jaContabilizouOperacao = false;
        precoEntradaY = offsetY + atualY;

        int avisoEntrada = modoTempo.equals("M5") ? 0 : 2;
        segundosRestantes = expiracaoReal + avisoEntrada;

        if (direcaoEncontrada.equals("COMPRA")) {
            visorBox.setBackground(criarGradiente("#083B24", "#0F6B3E", "#00E676", 18));
            txtPrincipal.setText("COMPRA");
            txtPrincipal.setTextColor(Color.parseColor("#00E676"));
        } else {
            visorBox.setBackground(criarGradiente("#3B0D14", "#6E1824", "#FF5252", 18));
            txtPrincipal.setText("VENDA");
            txtPrincipal.setTextColor(Color.parseColor("#FF5252"));
        }
        txtSub.setText(avisoEntrada > 0 ? "Entre em 00:02 (" + modoTempo + ")" : "Entre agora 鈥� Mesma vela (" + expiracaoReal + "s)");
    }

    private void consultarGeminiCloud(Bitmap area, String direcaoSugerida, String timeframe) {
        Bitmap copy = area.copy(Bitmap.Config.ARGB_8888, false);
        iaExecutor.execute(() -> {
            try {
                Bitmap reduzida = Bitmap.createScaledBitmap(copy, 360, 240, true);
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                reduzida.compress(Bitmap.CompressFormat.JPEG, 70, baos);
                String base64Img = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);
                reduzida.recycle();
                copy.recycle();

                String dirIngles = direcaoSugerida.equals("COMPRA") ? "BUY" : "SELL";
                String descTempo = timeframe.equals("M2") ? "2-minute expiration on M1 chart" : timeframe;
                String prompt = "Analyze this candlestick chart for " + descTempo + ". Is a " + dirIngles
                        + " entry clean without high noise or immediate reversal? Reply ONLY with YES or NO.";

                JSONObject textPart = new JSONObject();
                textPart.put("text", prompt);

                JSONObject inlineData = new JSONObject();
                inlineData.put("mime_type", "image/jpeg");
                inlineData.put("data", base64Img);

                JSONObject imgPart = new JSONObject();
                imgPart.put("inline_data", inlineData);

                JSONArray parts = new JSONArray();
                parts.put(textPart);
                parts.put(imgPart);

                JSONObject content = new JSONObject();
                content.put("parts", parts);

                JSONArray contents = new JSONArray();
                contents.put(content);

                JSONObject body = new JSONObject();
                body.put("contents", contents);

                String host = "generativelanguage" + ".googleapis.com";
                String path = "/v1beta/models/gemini-2.5-flash:generateContent?key=";
                URL url = new URL("https://" + host + path + GEMINI_API_KEY.trim());
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setConnectTimeout(4000);
                conn.setReadTimeout(4000);
                conn.setDoOutput(true);

                try (OutputStream os = conn.getOutputStream()) {
                    os.write(body.toString().getBytes(StandardCharsets.UTF_8));
                }

                if (conn.getResponseCode() == 200) {
                    Scanner sc = new Scanner(conn.getInputStream(), StandardCharsets.UTF_8.name());
                    String delim = String.valueOf((char) 92) + "A";
                    String resp = sc.useDelimiter(delim).hasNext() ? sc.next() : "";
                    sc.close();
                    String upper = resp.toUpperCase(Locale.ROOT);
                    if (upper.contains("NO")) {
                        parecerIACloud = "NO";
                    } else if (upper.contains("YES")) {
                        parecerIACloud = "YES";
                    }
                }
            } catch (Exception ignored) {
            }
        });
    }

    @Override
    public void onDestroy() {
        escaneandoAuto = false;
        sinalTravado = false;
        iaExecutor.shutdownNow();
        if (rootView != null && windowManager != null) {
            windowManager.removeView(rootView);
        }
        if (virtualDisplay != null) {
            virtualDisplay.release();
        }
        if (mediaProjection != null) {
            mediaProjection.stop();
        }
        super.onDestroy();
    }
}
