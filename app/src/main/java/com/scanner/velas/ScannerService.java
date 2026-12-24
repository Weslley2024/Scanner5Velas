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

    private static final String GEMINI_API_KEY = "AQ.Ab8RN6KwTa0Y52wFw8cy7G-ZCEJ1GDMmN4FOaibpKkWX_y7R6Q";

    private WindowManager windowManager;
    private LinearLayout rootView, visorBox;
    private TextView txtRelogio, txtLiveBadge, txtWins, txtLosses;
    private TextView txtPrincipal, txtSub, txtForcaValor, txtWeakTag;
    private TextView txtTrend, txtLastCandle, txtPattern, txtQuality, txtStatusIA;
    private Button btnAuto, btnScan, btn10s, btnM1, btnM5;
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
                                .setContentTitle("KESTREL SCANNER IA • Ativo")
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
     return gd;
 }

 private void iniciarJanelaFlutuante() {
     
            private void iniciarJanelaFlutuante() {
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        rootView = new LinearLayout(this);
        rootView.setOrientation(LinearLayout.VERTICAL);

        // 1. CARD SUPERIOR: WINS / LOSSES LIMPO (Toque longo para zerar)
        LinearLayout cardPlacar = new LinearLayout(this);
        cardPlacar.setOrientation(LinearLayout.HORIZONTAL);
        cardPlacar.setGravity(Gravity.CENTER);
        cardPlacar.setBackground(criarCard("#F20B1317", "#1B3B3B", 24));
        cardPlacar.setPadding(18, 10, 18, 10);
        LinearLayout.LayoutParams cardPlacarLp = new LinearLayout.LayoutParams(470, LinearLayout.LayoutParams.WRAP_CONTENT);
        cardPlacarLp.setMargins(0, 0, 0, 8);
        cardPlacar.setLayoutParams(cardPlacarLp);

        LinearLayout colWins = new LinearLayout(this);
        colWins.setOrientation(LinearLayout.VERTICAL);
        colWins.setGravity(Gravity.CENTER);
        colWins.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView lblWins = new TextView(this);
        lblWins.setText("WINS");
        lblWins.setTextColor(Color.parseColor("#8FA3B0"));
        lblWins.setTextSize(8);
        lblWins.setTypeface(null, Typeface.BOLD);
        txtWins = new TextView(this);
        txtWins.setText("0");
        txtWins.setTextColor(Color.parseColor("#00E676"));
        txtWins.setTextSize(22);
        txtWins.setTypeface(null, Typeface.BOLD);
        colWins.addView(lblWins);
        colWins.addView(txtWins);

        View divisor = new View(this);
        divisor.setBackgroundColor(Color.parseColor("#1A2D36"));
        divisor.setLayoutParams(new LinearLayout.LayoutParams(2, 44));

        LinearLayout colLosses = new LinearLayout(this);
        colLosses.setOrientation(LinearLayout.VERTICAL);
        colLosses.setGravity(Gravity.CENTER);
        colLosses.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView lblLosses = new TextView(this);
        lblLosses.setText("LOSSES");
        lblLosses.setTextColor(Color.parseColor("#8FA3B0"));
        lblLosses.setTextSize(8);
        lblLosses.setTypeface(null, Typeface.BOLD);
        txtLosses = new TextView(this);
        txtLosses.setText("0");
        txtLosses.setTextColor(Color.parseColor("#FF5252"));
        txtLosses.setTextSize(22);
        txtLosses.setTypeface(null, Typeface.BOLD);
        colLosses.addView(lblLosses);
        colLosses.addView(txtLosses);

        cardPlacar.addView(colWins);
        cardPlacar.addView(divisor);
        cardPlacar.addView(colLosses);
        cardPlacar.setOnLongClickListener(v -> {
            wins = 0;
            losses = 0;
            atualizarPlacar();
            return true;
        });
        rootView.addView(cardPlacar);

        // 2. CARD PRINCIPAL: KESTREL SCANNER
        LinearLayout painel = new LinearLayout(this);
        painel.setOrientation(LinearLayout.VERTICAL);
        painel.setBackground(criarCard("#F20B1317", "#1B3B3B", 26));
        painel.setPadding(16, 14, 16, 14);
        painel.setLayoutParams(new LinearLayout.LayoutParams(470, LinearLayout.LayoutParams.WRAP_CONTENT));

        // TOPO: Ícone + KESTREL SCANNER (1 linha) + LIVE + Fechar
        LinearLayout topo = new LinearLayout(this);
        topo.setOrientation(LinearLayout.HORIZONTAL);
        topo.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams topoLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        topoLp.setMargins(0, 0, 0, 10);
        topo.setLayoutParams(topoLp);

        TextView logoIcon = new TextView(this);
        logoIcon.setText("◈");
        logoIcon.setTextColor(Color.parseColor("#00E5FF"));
        logoIcon.setTextSize(13);
        logoIcon.setPadding(0, 0, 6, 0);

        TextView marca = new TextView(this);
        marca.setText("KESTREL SCANNER");
        marca.setTextColor(Color.WHITE);
        marca.setTextSize(9);
        marca.setTypeface(null, Typeface.BOLD);
        marca.setSingleLine(true);
        marca.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        txtLiveBadge = new TextView(this);
        txtLiveBadge.setText("● LIVE");
        txtLiveBadge.setTextColor(Color.parseColor("#00E676"));
        txtLiveBadge.setTextSize(8);
        txtLiveBadge.setTypeface(null, Typeface.BOLD);
        txtLiveBadge.setBackground(criarCard("#0B2920", "#00E676", 10));
        txtLiveBadge.setPadding(8, 3, 8, 3);
        txtLiveBadge.setOnClickListener(v -> {
            escaneandoAuto = !escaneandoAuto;
            txtLiveBadge.setText(escaneandoAuto ? "● AUTO" : "● LIVE");
            txtLiveBadge.setTextColor(escaneandoAuto ? Color.parseColor("#00E5FF") : Color.parseColor("#00E676"));
            if (escaneandoAuto) loopAuto();
        });

        TextView btnFechar = new TextView(this);
        btnFechar.setText("  ✕");
        btnFechar.setTextColor(Color.parseColor("#607D8B"));
        btnFechar.setTextSize(11);
        btnFechar.setOnClickListener(v -> stopSelf());

        topo.addView(logoIcon);
        topo.addView(marca);
        topo.addView(txtLiveBadge);
        topo.addView(btnFechar);
        painel.addView(topo);

        // VISOR CENTRAL (SCANNING / BUY / WAIT)
        visorBox = new LinearLayout(this);
        visorBox.setOrientation(LinearLayout.VERTICAL);
        visorBox.setGravity(Gravity.CENTER);
        visorBox.setBackground(criarGradiente("#0E2A32", "#123D46", "#00E5FF", 18));
        visorBox.setPadding(12, 16, 12, 16);

        txtPrincipal = new TextView(this);
        txtPrincipal.setText("WAIT");
        txtPrincipal.setTextColor(Color.WHITE);
        txtPrincipal.setTextSize(21);
        txtPrincipal.setTypeface(null, Typeface.BOLD);
        txtPrincipal.setGravity(Gravity.CENTER);

        txtSub = new TextView(this);
        txtSub.setText("No clear signal - waiting...");
        txtSub.setTextColor(Color.parseColor("#B0C4CE"));
        txtSub.setTextSize(9);
        txtSub.setGravity(Gravity.CENTER);

        visorBox.addView(txtPrincipal);
        visorBox.addView(txtSub);
        painel.addView(visorBox);

        // BARRA SIGNAL STRENGTH + WEAK 30 + SELETOR DISCRETO DE TIMEFRAME
        LinearLayout rowForca = new LinearLayout(this);
        rowForca.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rfLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rfLp.setMargins(2, 9, 2, 2);
        rowForca.setLayoutParams(rfLp);

        TextView lblForca = new TextView(this);
        lblForca.setText("Signal strength");
        lblForca.setTextColor(Color.parseColor("#8FA3B0"));
        lblForca.setTextSize(8);
        lblForca.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        txtForcaValor = new TextView(this);
        txtForcaValor.setText("0%");
        txtForcaValor.setTextColor(Color.parseColor("#00E676"));
        txtForcaValor.setTextSize(8);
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
        txtRelogio = new TextView(this);
        txtRelogio.setText("00:00:00");
        txtRelogio.setTextColor(Color.parseColor("#546E7A"));
        txtRelogio.setTextSize(7);
        txtRelogio.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        txtWeakTag = new TextView(this);
        txtWeakTag.setText("weak 30");
        txtWeakTag.setTextColor(Color.parseColor("#546E7A"));
        txtWeakTag.setTextSize(7);
        rowWeak.addView(txtRelogio);
        rowWeak.addView(txtWeakTag);
        painel.addView(rowWeak);

        // GRADE 2x2 COM ÍCONES ESTILO KESTREL
        LinearLayout grid1 = new LinearLayout(this);
        grid1.setOrientation(LinearLayout.HORIZONTAL);
        txtTrend = criarCardComIcone(grid1, "↗", "#00E676", "Trend", "Neutral");
        txtLastCandle = criarCardComIcone(grid1, "▮", "#FF5252", "Last candle", "--");
        painel.addView(grid1);

        LinearLayout grid2 = new LinearLayout(this);
        grid2.setOrientation(LinearLayout.HORIZONTAL);
        txtPattern = criarCardComIcone(grid2, "❖", "#00E5FF", "Pattern", "No pattern");
        txtQuality = criarCardComIcone(grid2, "✦", "#B388FF", "Quality", "Low");
        painel.addView(grid2);

        // BOTÃO ÚNICO LARGO "SCAN" + BARRA DISCRETA DE TEMPO (10s | M1 | M5)
        btnScan = new Button(this);
        btnScan.setText("SCAN");
        btnScan.setTextColor(Color.WHITE);
        btnScan.setTextSize(11);
        btnScan.setPadding(0, 0, 0, 0);
        btnScan.setTypeface(null, Typeface.BOLD);
        btnScan.setBackground(criarGradiente("#11404A", "#195B69", "#00E5FF", 16));
        LinearLayout.LayoutParams scanLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 66);
        scanLp.setMargins(0, 10, 0, 6);
        btnScan.setLayoutParams(scanLp);
        btnScan.setOnClickListener(v -> {
            if (sinalTravado) return;
            emCooldown = false;
            framesConfirmados = 0;
            direcaoCandidata = "";
            parecerIACloud = "";
            capturarEAnalisar(true);
        });
        painel.addView(btnScan);

        // Seletor compacto de Timeframe na base (10s • M1 • M5)
        LinearLayout rowTempo = new LinearLayout(this);
        rowTempo.setOrientation(LinearLayout.HORIZONTAL);

        

        
        txtLastCandle = criarCardDiagnostico(grid1, "Last candle", "--");
        painel.addView(grid1);

        LinearLayout grid2 = new LinearLayout(this);
        grid2.setOrientation(LinearLayout.HORIZONTAL);
        txtPattern = criarCardDiagnostico(grid2, "Pattern", "No pattern");
        txtQuality = criarCardDiagnostico(grid2, "Quality", "Low");
        painel.addView(grid2);

        LinearLayout rowBotoes = new LinearLayout(this);
        rowBotoes.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rbLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rbLp.setMargins(0, 8, 0, 0);
        rowBotoes.setLayoutParams(rbLp);

        btnScan = new Button(this);
        btnScan.setText("SCAN");
        btnScan.setTextColor(Color.WHITE);
        btnScan.setTextSize(10);
        btnScan.setPadding(0, 0, 0, 0);
        btnScan.setTypeface(null, Typeface.BOLD);
        btnScan.setBackground(criarGradiente("#10323A", "#174B56", "#00E5FF", 14));
        btnScan.setLayoutParams(new LinearLayout.LayoutParams(0, 62, 1.3f));
        btnScan.setOnClickListener(v -> {
            if (sinalTravado) return;
            emCooldown = false;
            framesConfirmados = 0;
            direcaoCandidata = "";
            parecerIACloud = "";
            capturarEAnalisar(true);
        });

        btnAuto = new Button(this);
        btnAuto.setText("AUTO: OFF");
        btnAuto.setTextColor(Color.WHITE);
        btnAuto.setTextSize(9);
        btnAuto.setPadding(0, 0, 0, 0);
        btnAuto.setTypeface(null, Typeface.BOLD);
        btnAuto.setBackground(criarCard("#16232B", "#2B404E", 14));
        LinearLayout.LayoutParams autoLp = new LinearLayout.LayoutParams(0, 62, 1f);
        autoLp.setMargins(6, 0, 0, 0);
        btnAuto.setLayoutParams(autoLp);
        btnAuto.setOnClickListener(v -> {
            escaneandoAuto = !escaneandoAuto;
            btnAuto.setText(escaneandoAuto ? "AUTO: ON" : "AUTO: OFF");
            btnAuto.setBackground(criarCard(escaneandoAuto ? "#00E676" : "#16232B", "#2B404E", 14));
            btnAuto.setTextColor(escaneandoAuto ? Color.BLACK : Color.WHITE);
            if (escaneandoAuto) {
                loopAuto();
            } else if (!sinalTravado) {
                exibirEstadoWait("Auto paused - waiting...");
            }
        });

        rowBotoes.addView(btnScan);
        rowBotoes.addView(btnAuto);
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
        params.gravity = Gravity.TOP | Gravity.END;
        params.x = 18;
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
                        params.x = initialX - (int) (event.getRawX() - initialTouchX);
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

    private TextView criarCardDiagnostico(LinearLayout linha, String titulo, String valorInicial) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(criarCard("#121D24", "#1F333F", 12));
        box.setPadding(8, 5, 8, 5);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(2, 4, 2, 0);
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
        val.setSingleLine(true);

        box.addView(lbl);
        box.addView(val);
        linha.addView(box);
        return val;
    }

    private Button criarBotaoTempo(String texto, boolean ativo) {
        Button b = new Button(this);
        b.setText(texto);
        b.setTextSize(9);
        b.setPadding(0, 0, 0, 0);
        b.setTypeface(null, Typeface.BOLD);
        b.setTextColor(ativo ? Color.BLACK : Color.WHITE);
        b.setBackground(criarCard(ativo ? "#00E676" : "#132029", "#243B4A", 8));
        return b;
    }

    private void selecionarTempo(String modo, int segundosExpiracao) {
        modoTempo = modo;
        tempoExpiracaoAtual = segundosExpiracao;
        sinalTravado = false;
        emCooldown = false;
        framesConfirmados = 0;
        direcaoCandidata = "";

        btn10s.setBackground(criarCard(modo.equals("10s") ? "#00E676" : "#132029", "#243B4A", 8));
        btn10s.setTextColor(modo.equals("10s") ? Color.BLACK : Color.WHITE);

        btnM1.setBackground(criarCard(modo.equals("M1") ? "#00E676" : "#132029", "#243B4A", 8));
        btnM1.setTextColor(modo.equals("M1") ? Color.BLACK : Color.WHITE);

        btnM5.setBackground(criarCard(modo.equals("M5") ? "#00E676" : "#132029", "#243B4A", 8));
        btnM5.setTextColor(modo.equals("M5") ? Color.BLACK : Color.WHITE);

        exibirEstadoWait("Mode " + modoTempo + " ready - waiting...");
    }

    private void atualizarPlacar() {
        txtWins.setText(String.valueOf(wins));
        txtLosses.setText(String.valueOf(losses));
    }

    private void exibirEstadoScanning(String detalhe) {
        visorBox.setBackground(criarGradiente("#0D2B33", "#113C44", "#00E5FF", 16));
        String pontos = (scanStep % 3 == 0) ? "." : ((scanStep % 3 == 1) ? ".." : "...");
        scanStep++;
        txtPrincipal.setText("SCANNING" + pontos);
        txtPrincipal.setTextColor(Color.parseColor("#00E5FF"));
        txtSub.setText(detalhe);
    }

    private void exibirEstadoWait(String motivo) {
        visorBox.setBackground(criarCard("#121C24", "#243846", 16));
        txtPrincipal.setText("WAIT");
        txtPrincipal.setTextColor(Color.parseColor("#CFD8DC"));
        txtSub.setText(motivo);
        barraForca.setProgress(0);
        txtForcaValor.setText("0%");
        txtPattern.setText("No pattern");
        txtQuality.setText("Low");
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
                        txtSub.setText("Enter within 00:0" + aviso);
                    } else {
                        txtSub.setText("Active (" + modoTempo + ") • " + segundosRestantes + "s");
                    }

                    if (segundosRestantes == 0) {
                        verificarResultadoOperacaoCorrigido();
                        sinalTravado = false;
                        emCooldown = true;
                        segundosCooldown = modoTempo.equals("M5") ? 35 : (modoTempo.equals("M1") ? 18 : 6);
                        exibirEstadoWait("Cooldown " + segundosCooldown + "s • Avoiding noise");
                    }
                } else if (emCooldown && segundosCooldown > 0) {
                    segundosCooldown--;
                    txtSub.setText("Waiting next candle (" + segundosCooldown + "s)...");
                    if (segundosCooldown == 0) {
                        emCooldown = false;
                        framesConfirmados = 0;
                        direcaoCandidata = "";
                        exibirEstadoWait("No clear signal - waiting...");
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
                analisarGraficoEstiloKestrel(recorte, leituraManual);
                recorte.recycle();
            }
            fullBitmap.recycle();
        } finally {
            image.close();
        }
    }

    private int medirPrecoAtualY() {
        if (imageReader == null) return 0;
        Image image = imageReader.acquireLatestImage();
        if (image == null) return 0;
        try {
            Image.Plane plane = (Image.Plane) Arrays.asList(image.getPlanes()).get(0);
            ByteBuffer buffer = plane.getBuffer();
            int pixelStride = plane.getPixelStride();
            int rowStride = plane.getRowStride();
            int rowPadding = rowStride - pixelStride * screenWidth;

            Bitmap fullBitmap = Bitmap.createBitmap(screenWidth + rowPadding / pixelStride, screenHeight, Bitmap.Config.ARGB_8888);
            fullBitmap.copyPixelsFromBuffer(buffer);

            int xIni = (int) (screenWidth * 0.52);
            int xFim = (int) (screenWidth * 0.66);
            int yIni = (int) (screenHeight * 0.16);
            int yFim = (int) (screenHeight * 0.78);

            int somaY = 0, count = 0;
            for (int x = xIni; x < xFim; x += 2) {
                for (int y = yIni; y < yFim; y += 2) {
                    int p = fullBitmap.getPixel(x, y);
                    int r = Color.red(p), g = Color.green(p), b = Color.blue(p);
                    if ((g > r + 28 && g > b + 28) || (r > g + 28 && r > b + 28)) {
                        somaY += y;
                        count++;
                    }
                }
            }
            fullBitmap.recycle();
            return count > 0 ? (somaY / count) : 0;
        } finally {
            image.close();
        }
    }

    private void verificarResultadoOperacaoCorrigido() {
        if (jaContabilizouOperacao || precoEntradaY == 0) return;
        int precoSaidaY = medirPrecoAtualY();
        if (precoSaidaY == 0) return;

        int diferencaY = precoEntradaY - precoSaidaY;
        if (Math.abs(diferencaY) < 4) return;

        jaContabilizouOperacao = true;
        if (direcaoOperacaoAtual.equals("BUY")) {
            if (precoSaidaY < precoEntradaY) {
                wins++;
            } else {
                losses++;
            }
        } else if (direcaoOperacaoAtual.equals("SELL")) {
            if (precoSaidaY > precoEntradaY) {
                wins++;
            } else {
                losses++;
            }
        }
        atualizarPlacar();
    }

    private void analisarGraficoEstiloKestrel(Bitmap area, boolean leituraManual) {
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
            exibirEstadoWait("Chart not detected - waiting...");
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

        String trendStr = "Neutral";
        if (inclinacao > (altura * 0.055)) trendStr = "Up ▲";
        else if (inclinacao < -(altura * 0.055)) trendStr = "Down ▼";
        txtTrend.setText(trendStr);

        int idxAtual = colunas - 1;
        int idxAnt = colunas - 2;
        int dirAtual = dir.get(idxAtual);
        int dirAnt = dir.get(idxAnt);
        int atualY = centroY.get(idxAtual);
        int atualTopo = topoY.get(idxAtual);
        int atualFundo = fundoY.get(idxAtual);

        txtLastCandle.setText(dirAtual == 1 ? "Bullish" : (dirAtual == -1 ? "Bearish" : "--"));
        txtLastCandle.setTextColor(dirAtual == 1 ? Color.parseColor("#00E676") : Color.parseColor("#FF5252"));

        Calendar cal = Calendar.getInstance();
        int seg = cal.get(Calendar.SECOND);
        int min = cal.get(Calendar.MINUTE);

        boolean janelaEntrada = false;
        int expiracaoReal = tempoExpiracaoAtual;

        if (modoTempo.equals("M1")) {
            janelaEntrada = (seg >= 55 && seg <= 59);
            expiracaoReal = 60;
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
            exibirEstadoWait("High noise in M1 - waiting...");
            return;
        }

        String direcaoEncontrada = "";
        String padrao = "No pattern";
        int score = 0;

        if (modoTempo.equals("M5")) {
            int margemSR = (int) (altura * 0.08);
            boolean tocouSuporte = (atualFundo > 0 && Math.abs(atualFundo - suporteY) <= margemSR);
            boolean tocouResistencia = (atualTopo > 0 && Math.abs(atualTopo - resistenciaY) <= margemSR);
            int alturaVela = Math.max(1, atualFundo - atualTopo);

            if (tocouSuporte && (atualFundo - atualY) > (alturaVela * 0.35)) {
                direcaoEncontrada = "BUY";
                padrao = "Support Rej.";
                score = trendStr.equals("Up ▲") ? 91 : 82;
            } else if (tocouResistencia && (atualY - atualTopo) > (alturaVela * 0.35)) {
                direcaoEncontrada = "SELL";
                padrao = "Resist. Rej.";
                score = trendStr.equals("Down ▼") ? 91 : 82;
            }
        } else {
            if (trendStr.equals("Up ▲") && dirAtual == 1 && dirAnt == 1) {
                direcaoEncontrada = "BUY";
                padrao = "Momentum 1";
                score = Math.min(95, 76 + (Math.abs(inclinacao) * 40 / altura));
            } else if (trendStr.equals("Down ▼") && dirAtual == -1 && dirAnt == -1) {
                direcaoEncontrada = "SELL";
                padrao = "Momentum 1";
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
                exibirEstadoWait("AI filter rejected - waiting...");
                return;
            } else if (parecerIACloud.equals("YES")) {
                score = Math.min(97, score + 4);
            }
        }

        if (direcaoEncontrada.isEmpty() || score < 75) {
            framesConfirmados = 0;
            direcaoCandidata = "";
            exibirEstadoWait("No clear signal - waiting...");
            return;
        }

        if (direcaoEncontrada.equals(direcaoCandidata)) {
            framesConfirmados++;
        } else {
            direcaoCandidata = direcaoEncontrada;
            framesConfirmados = 1;
        }

        txtPattern.setText(padrao);
        txtQuality.setText(score >= 85 ? "High" : "Medium");
        txtQuality.setTextColor(score >= 85 ? Color.parseColor("#00E676") : Color.parseColor("#FFD600"));
        barraForca.setProgress(score);
        txtForcaValor.setText(score + "%");

        int exigido = leituraManual ? 2 : 3;
        if (framesConfirmados < exigido) {
            exibirEstadoScanning("Confirming " + direcaoEncontrada + " (" + framesConfirmados + "/" + exigido + ")");
            return;
        }

        if (!leituraManual && !janelaEntrada) {
            exibirEstadoScanning("Aligned " + direcaoEncontrada + " • Waiting candle (" + seg + "s)");
            return;
        }

        sinalTravado = true;
        direcaoOperacaoAtual = direcaoEncontrada;
        jaContabilizouOperacao = false;
        precoEntradaY = (int) (screenHeight * 0.16) + atualY;

        int avisoEntrada = modoTempo.equals("M5") ? 0 : 2;
        segundosRestantes = expiracaoReal + avisoEntrada;

        if (direcaoEncontrada.equals("BUY")) {
            visorBox.setBackground(criarGradiente("#083B24", "#0F6B3E", "#00E676", 16));
            txtPrincipal.setText("BUY");
            txtPrincipal.setTextColor(Color.parseColor("#00E676"));
        } else {
            visorBox.setBackground(criarGradiente("#3B0D14", "#6E1824", "#FF5252", 16));
            txtPrincipal.setText("SELL");
            txtPrincipal.setTextColor(Color.parseColor("#FF5252"));
        }
        txtSub.setText(avisoEntrada > 0 ? "Enter within 00:02" : "Enter now • Same candle (" + expiracaoReal + "s)");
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

                String prompt = "Analyze this candlestick chart on " + timeframe + ". Is a " + direcaoSugerida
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

                String host = "https://googleapis.com";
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
                    String delim = "\\" + "A";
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
