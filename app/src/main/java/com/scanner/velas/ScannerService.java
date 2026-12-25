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
import android.os.HandlerThread;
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
import java.util.regex.Pattern;

public class ScannerService extends Service {

    private static final String GEMINI_API_KEY = "AQ.Ab8RN6K5ITwk_JZPgN4HdzU9qyALGMRKH-6eBMONKM_irkdP0g";
    private static final String CHANNEL_ID = "kestrel_scanner_channel";

    private WindowManager windowManager;
    private View rootView;
    private WindowManager.LayoutParams params;

    private MediaProjection mediaProjection;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private HandlerThread captureThread;
    private Handler captureHandler;
    private Handler mainHandler;

    private int screenWidth = 1080;
    private int screenHeight = 2400;
    private int screenDensity = 420;

    // Estado Operacional
    private String timeframeAtual = "10s"; // 10s, M1, M5
    private boolean mercadoAberto = false; // false = OTC, true = ABERTO
    private boolean escaneandoAuto = true;
    private boolean placarManualApenas = true; // Somente contabiliza entrada manual do usuario
    private int wins = 0;
    private int losses = 0;

    private long ultimoSinalTimestamp = 0;
    private long sinalAtivoAteTimestamp = 0;
    private String ultimoSinalDirecao = "";
    private String ultimoSinalTexto = "";
    private String ultimoSinalSub = "";
    private int ultimaForca = 0;
    private boolean consultandoIA = false;
    private String iaUltimaDirecao = "NEUTRO";
    private String iaUltimaJustificativa = "";
    private long iaUltimoCheck = 0;

    // Componentes UI
    private TextView txtPlacar;
    private TextView txtModoPlacar;
    private TextView txtMercadoBadge;
    private TextView txtSubHeader;
    private LinearLayout boxVisor;
    private TextView txtSinalPrincipal;
    private TextView txtSinalSub;
    private TextView txtForcaPct;
    private ProgressBar barraForca;
    private TextView txtRelogio;
    private TextView txtStatusIaFooter;

    private TextView txtTendenciaVal;
    private TextView txtVelaAtualVal;
    private TextView txtEstrategiaVal;
    private TextView txtQualidadeVal;

    private Button btnScan;
    private Button btnAuto;
    private Button btn10s;
    private Button btnM1;
    private Button btnM5;

    private final Runnable relogioRunnable = new Runnable() {
        @Override
        public void run() {
            atualizarRelogio();
            mainHandler.postDelayed(this, 500);
        }
    };

    private final Runnable autoScanRunnable = new Runnable() {
        @Override
        public void run() {
            if (escaneandoAuto) {
                executarVarredura(false);
            }
            mainHandler.postDelayed(this, 1000);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        mainHandler = new Handler(Looper.getMainLooper());
        captureThread = new HandlerThread("KestrelCaptureThread");
        captureThread.start();
        captureHandler = new Handler(captureThread.getLooper());

        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        DisplayMetrics metrics = new DisplayMetrics();
        if (windowManager != null && windowManager.getDefaultDisplay() != null) {
            windowManager.getDefaultDisplay().getRealMetrics(metrics);
            screenWidth = metrics.widthPixels;
            screenHeight = metrics.heightPixels;
            screenDensity = metrics.densityDpi;
        }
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
            mainHandler.post(relogioRunnable);
            mainHandler.postDelayed(autoScanRunnable, 1200);
        }
        if (intent != null && mediaProjection == null) {
            int resultCode = intent.getIntExtra("RESULT_CODE", intent.getIntExtra("resultCode", -1));
            Intent data = intent.getParcelableExtra("DATA");
            if (data == null) data = intent.getParcelableExtra("DATA_INTENT");
            if (data == null) data = intent.getParcelableExtra("data");

            if (resultCode == Activity.RESULT_OK && data != null) {
                MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
                if (mpm != null) {
                    mediaProjection = mpm.getMediaProjection(resultCode, data);
                    configurarCaptura();
                }
            }
        }
        return START_STICKY;
    }

    private void iniciarNotificacao() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    "Kestrel Pocket IA",
                    NotificationManager.IMPORTANCE_LOW
            );
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(channel);
        }
        Notification notif;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            notif = new Notification.Builder(this, CHANNEL_ID)
                    .setContentTitle("Kestrel Pocket IA Ativo")
                    .setContentText("Analisando velas em tempo real")
                    .setSmallIcon(android.R.drawable.ic_menu_compass)
                    .build();
        } else {
            notif = new Notification.Builder(this)
                    .setContentTitle("Kestrel Pocket IA Ativo")
                    .setContentText("Analisando velas em tempo real")
                    .setSmallIcon(android.R.drawable.ic_menu_compass)
                    .build();
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(1, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(1, notif);
        }
    }

    private void configurarCaptura() {
        try {
            if (mediaProjection == null) return;
            mediaProjection.registerCallback(new MediaProjection.Callback() {
                @Override
                public void onStop() {
                    super.onStop();
                    liberarCaptura();
                }
            }, captureHandler);

            imageReader = ImageReader.newInstance(screenWidth, screenHeight, PixelFormat.RGBA_8888, 2);
            virtualDisplay = mediaProjection.createVirtualDisplay(
                    "KestrelScreenCapture",
                    screenWidth,
                    screenHeight,
                    screenDensity,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    imageReader.getSurface(),
                    null,
                    captureHandler
            );
        } catch (Exception e) {
            final String erro = e.getMessage();
            mainHandler.post(() -> {
                if (txtSinalPrincipal != null) {
                    txtSinalPrincipal.setText("ERRO CAPTURA");
                    txtSinalSub.setText(erro != null ? erro : "Permissao bloqueada");
                }
            });
        }
    }

    private void liberarCaptura() {
        try {
            if (virtualDisplay != null) {
                virtualDisplay.release();
                virtualDisplay = null;
            }
            if (imageReader != null) {
                imageReader.close();
                imageReader = null;
            }
        } catch (Exception ignored) {}
    }

    private void iniciarJanelaFlutuante() {
        int layoutFlag = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        int larguraPainel = Math.min(780, (int) (screenWidth * 0.76));

        params = new WindowManager.LayoutParams(
                larguraPainel,
                WindowManager.LayoutParams.WRAP_CONTENT,
                layoutFlag,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
        );
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = 24;
        params.y = (int) (screenHeight * 0.18);

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);

        // --- BARRA SUPERIOR DE PLACAR (MANUAL APENAS QUANDO O USUARIO ENTRA) ---
        LinearLayout barPlacar = new LinearLayout(this);
        barPlacar.setOrientation(LinearLayout.HORIZONTAL);
        barPlacar.setGravity(Gravity.CENTER_VERTICAL);
        barPlacar.setPadding(16, 10, 16, 10);
        GradientDrawable bgPlacar = new GradientDrawable();
        bgPlacar.setColor(Color.parseColor("#0D1520"));
        bgPlacar.setCornerRadius(16);
        bgPlacar.setStroke(2, Color.parseColor("#1E3A5F"));
        barPlacar.setBackground(bgPlacar);

        txtPlacar = new TextView(this);
        txtPlacar.setText("WIN: 0  LOSS: 0");
        txtPlacar.setTextColor(Color.parseColor("#00E676"));
        txtPlacar.setTextSize(12);
        txtPlacar.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams lpPlacar = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        barPlacar.addView(txtPlacar, lpPlacar);

        txtModoPlacar = new TextView(this);
        txtModoPlacar.setText("MANUAL");
        txtModoPlacar.setTextColor(Color.parseColor("#38BDF8"));
        txtModoPlacar.setTextSize(10);
        txtModoPlacar.setTypeface(null, Typeface.BOLD);
        txtModoPlacar.setPadding(10, 6, 10, 6);
        GradientDrawable bgTagMan = new GradientDrawable();
        bgTagMan.setColor(Color.parseColor("#0F2942"));
        bgTagMan.setCornerRadius(8);
        txtModoPlacar.setBackground(bgTagMan);
        barPlacar.addView(txtModoPlacar);

        Button btnAddWin = criarBotaoMini("+WIN", "#064E3B", "#34D399");
        btnAddWin.setOnClickListener(v -> {
            wins++;
            atualizarTextoPlacar();
        });
        barPlacar.addView(btnAddWin);

        Button btnAddLoss = criarBotaoMini("+LOSS", "#7F1D1D", "#F87171");
        btnAddLoss.setOnClickListener(v -> {
            losses++;
            atualizarTextoPlacar();
        });
        barPlacar.addView(btnAddLoss);

        Button btnZerar = criarBotaoMini("ZERA", "#1E293B", "#CBD5E1");
        btnZerar.setOnClickListener(v -> {
            wins = 0;
            losses = 0;
            atualizarTextoPlacar();
        });
        barPlacar.addView(btnZerar);

        container.addView(barPlacar);

        // --- PAINEL PRINCIPAL ---
        LinearLayout cardMain = new LinearLayout(this);
        cardMain.setOrientation(LinearLayout.VERTICAL);
        cardMain.setPadding(18, 14, 18, 16);
        GradientDrawable bgMain = new GradientDrawable();
        bgMain.setColor(Color.parseColor("#0B121C"));
        bgMain.setCornerRadius(20);
        bgMain.setStroke(2, Color.parseColor("#1E293B"));
        cardMain.setBackground(bgMain);
        LinearLayout.LayoutParams lpCard = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        lpCard.topMargin = 8;
        container.addView(cardMain, lpCard);

        // Header Arrastavel + OTC/ABERTO + Fechar X
        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView txtTitulo = new TextView(this);
        txtTitulo.setText("KESTREL POCKET IA");
        txtTitulo.setTextColor(Color.WHITE);
        txtTitulo.setTextSize(13);
        txtTitulo.setTypeface(null, Typeface.BOLD);
        headerRow.addView(txtTitulo, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        txtMercadoBadge = new TextView(this);
        txtMercadoBadge.setText("OTC");
        txtMercadoBadge.setTextColor(Color.parseColor("#38BDF8"));
        txtMercadoBadge.setTextSize(11);
        txtMercadoBadge.setTypeface(null, Typeface.BOLD);
        txtMercadoBadge.setPadding(14, 6, 14, 6);
        GradientDrawable bgMerc = new GradientDrawable();
        bgMerc.setColor(Color.parseColor("#0C4A6E"));
        bgMerc.setCornerRadius(10);
        txtMercadoBadge.setBackground(bgMerc);
        txtMercadoBadge.setOnClickListener(v -> {
            mercadoAberto = !mercadoAberto;
            atualizarModoMercado();
        });
        headerRow.addView(txtMercadoBadge);

        TextView btnFechar = new TextView(this);
        btnFechar.setText("X");
        btnFechar.setTextColor(Color.parseColor("#FCA5A5"));
        btnFechar.setTextSize(12);
        btnFechar.setTypeface(null, Typeface.BOLD);
        btnFechar.setPadding(16, 6, 16, 6);
        GradientDrawable bgClose = new GradientDrawable();
        bgClose.setColor(Color.parseColor("#7F1D1D"));
        bgClose.setCornerRadius(10);
        btnFechar.setBackground(bgClose);
        LinearLayout.LayoutParams lpClose = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        lpClose.leftMargin = 10;
        btnFechar.setOnClickListener(v -> stopSelf());
        headerRow.addView(btnFechar, lpClose);

        cardMain.addView(headerRow);

        // Subheader modo e expiracao
        txtSubHeader = new TextView(this);
        txtSubHeader.setText("MODO: 10s OTC | EXPIRACAO: 10s | IA ATIVA");
        txtSubHeader.setTextColor(Color.parseColor("#38BDF8"));
        txtSubHeader.setTextSize(10);
        txtSubHeader.setTypeface(null, Typeface.BOLD);
        txtSubHeader.setPadding(0, 8, 0, 10);
        cardMain.addView(txtSubHeader);

        // Visor Central de Sinal
        boxVisor = new LinearLayout(this);
        boxVisor.setOrientation(LinearLayout.VERTICAL);
        boxVisor.setGravity(Gravity.CENTER);
        boxVisor.setPadding(14, 18, 14, 18);
        GradientDrawable bgVisor = new GradientDrawable();
        bgVisor.setColor(Color.parseColor("#111927"));
        bgVisor.setCornerRadius(14);
        bgVisor.setStroke(2, Color.parseColor("#1E293B"));
        boxVisor.setBackground(bgVisor);

        txtSinalPrincipal = new TextView(this);
        txtSinalPrincipal.setText("AGUARDANDO");
        txtSinalPrincipal.setTextColor(Color.parseColor("#E2E8F0"));
        txtSinalPrincipal.setTextSize(22);
        txtSinalPrincipal.setTypeface(null, Typeface.BOLD);
        txtSinalPrincipal.setGravity(Gravity.CENTER);
        boxVisor.addView(txtSinalPrincipal);

        txtSinalSub = new TextView(this);
        txtSinalSub.setText("Filtrando melhores entradas...");
        txtSinalSub.setTextColor(Color.parseColor("#94A3B8"));
        txtSinalSub.setTextSize(11);
        txtSinalSub.setGravity(Gravity.CENTER);
        txtSinalSub.setPadding(0, 6, 0, 0);
        boxVisor.addView(txtSinalSub);

        cardMain.addView(boxVisor);

        // Barra de Forca da Vela / Sinal
        LinearLayout forcaRow = new LinearLayout(this);
        forcaRow.setOrientation(LinearLayout.HORIZONTAL);
        forcaRow.setPadding(0, 12, 0, 4);

        TextView lblForca = new TextView(this);
        lblForca.setText("Forca da vela / sinal");
        lblForca.setTextColor(Color.parseColor("#94A3B8"));
        lblForca.setTextSize(11);
        forcaRow.addView(lblForca, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        txtForcaPct = new TextView(this);
        txtForcaPct.setText("0%");
        txtForcaPct.setTextColor(Color.parseColor("#38BDF8"));
        txtForcaPct.setTextSize(12);
        txtForcaPct.setTypeface(null, Typeface.BOLD);
        forcaRow.addView(txtForcaPct);

        cardMain.addView(forcaRow);

        barraForca = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        barraForca.setMax(100);
        barraForca.setProgress(0);
        LinearLayout.LayoutParams lpBar = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 10);
        lpBar.bottomMargin = 10;
        cardMain.addView(barraForca, lpBar);

        // Barra Relogio Iluminado abaixo da Forca
        LinearLayout relogioBox = new LinearLayout(this);
        relogioBox.setOrientation(LinearLayout.HORIZONTAL);
        relogioBox.setGravity(Gravity.CENTER_VERTICAL);
        relogioBox.setPadding(12, 8, 12, 8);
        GradientDrawable bgRel = new GradientDrawable();
        bgRel.setColor(Color.parseColor("#0F2537"));
        bgRel.setCornerRadius(10);
        bgRel.setStroke(1, Color.parseColor("#0284C7"));
        relogioBox.setBackground(bgRel);

        txtRelogio = new TextView(this);
        txtRelogio.setText("RELOGIO: 00:00:00");
        txtRelogio.setTextColor(Color.parseColor("#38BDF8"));
        txtRelogio.setTextSize(12);
        txtRelogio.setTypeface(null, Typeface.BOLD);
        relogioBox.addView(txtRelogio, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        txtStatusIaFooter = new TextView(this);
        txtStatusIaFooter.setText("Pocket IA + Visao");
        txtStatusIaFooter.setTextColor(Color.parseColor("#7DD3FC"));
        txtStatusIaFooter.setTextSize(10);
        relogioBox.addView(txtStatusIaFooter);

        cardMain.addView(relogioBox);

        // Grid 4 Colunas de Diagnostico
        LinearLayout gridRow = new LinearLayout(this);
        gridRow.setOrientation(LinearLayout.HORIZONTAL);
        gridRow.setPadding(0, 12, 0, 12);

        txtTendenciaVal = adicionarColunaInfo(gridRow, "Tendencia", "Analisando");
        txtVelaAtualVal = adicionarColunaInfo(gridRow, "Vela Atual", "--");
        txtEstrategiaVal = adicionarColunaInfo(gridRow, "Estrategia", "Aguardando");
        txtQualidadeVal = adicionarColunaInfo(gridRow, "Qualidade", "--");

        cardMain.addView(gridRow);

        // Barra de Botoes Inferiores
        LinearLayout bottomRow = new LinearLayout(this);
        bottomRow.setOrientation(LinearLayout.HORIZONTAL);
        bottomRow.setGravity(Gravity.CENTER_VERTICAL);

        btnScan = criarBotaoAcao("ESCANEAR", "#0284C7", Color.WHITE);
        btnScan.setOnClickListener(v -> executarVarredura(true));
        bottomRow.addView(btnScan, new LinearLayout.LayoutParams(0, 64, 1.35f));

        btnAuto = criarBotaoAcao("AUTO: ON", "#065F46", Color.parseColor("#34D399"));
        btnAuto.setOnClickListener(v -> {
            escaneandoAuto = !escaneandoAuto;
            if (escaneandoAuto) {
                btnAuto.setText("AUTO: ON");
                estilizarBotao(btnAuto, "#065F46", Color.parseColor("#34D399"));
            } else {
                btnAuto.setText("AUTO: OFF");
                estilizarBotao(btnAuto, "#1E293B", Color.parseColor("#94A3B8"));
            }
        });
        LinearLayout.LayoutParams lpAuto = new LinearLayout.LayoutParams(0, 64, 1.25f);
        lpAuto.leftMargin = 8;
        bottomRow.addView(btnAuto, lpAuto);

        btn10s = criarBotaoAcao("10s", "#00E676", Color.BLACK);
        btnM1 = criarBotaoAcao("M1", "#1E293B", Color.WHITE);
        btnM5 = criarBotaoAcao("M5", "#1E293B", Color.WHITE);

        btn10s.setOnClickListener(v -> selecionarTimeframe("10s"));
        btnM1.setOnClickListener(v -> selecionarTimeframe("M1"));
        btnM5.setOnClickListener(v -> selecionarTimeframe("M5"));

        LinearLayout.LayoutParams lpTf = new LinearLayout.LayoutParams(0, 64, 0.8f);
        lpTf.leftMargin = 6;
        bottomRow.addView(btn10s, lpTf);
        bottomRow.addView(btnM1, lpTf);
        bottomRow.addView(btnM5, lpTf);

        cardMain.addView(bottomRow);

        // Arrastar janela pelo header
        headerRow.setOnTouchListener(new View.OnTouchListener() {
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
        });

        rootView = container;
        windowManager.addView(rootView, params);
        atualizarModoMercado();
    }

    private Button criarBotaoMini(String texto, String corBg, String corTexto) {
        Button b = new Button(this);
        b.setText(texto);
        b.setTextColor(Color.parseColor(corTexto));
        b.setTextSize(10);
        b.setTypeface(null, Typeface.BOLD);
        b.setPadding(12, 4, 12, 4);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(corBg));
        gd.setCornerRadius(8);
        b.setBackground(gd);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        lp.leftMargin = 6;
        b.setLayoutParams(lp);
        return b;
    }

    private Button criarBotaoAcao(String texto, String corBg, int corTexto) {
        Button b = new Button(this);
        b.setText(texto);
        b.setTextColor(corTexto);
        b.setTextSize(11);
        b.setTypeface(null, Typeface.BOLD);
        b.setPadding(6, 4, 6, 4);
        b.setAllCaps(false);
        estilizarBotao(b, corBg, corTexto);
        return b;
    }

    private void estilizarBotao(Button b, String corBg, int corTexto) {
        b.setTextColor(corTexto);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(corBg));
        gd.setCornerRadius(10);
        b.setBackground(gd);
    }

    private TextView adicionarColunaInfo(LinearLayout parent, String titulo, String valorInicial) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(4, 2, 4, 2);

        TextView lbl = new TextView(this);
        lbl.setText(titulo);
        lbl.setTextColor(Color.parseColor("#64748B"));
        lbl.setTextSize(10);
        col.addView(lbl);

        TextView val = new TextView(this);
        val.setText(valorInicial);
        val.setTextColor(Color.WHITE);
        val.setTextSize(11);
        val.setTypeface(null, Typeface.BOLD);
        val.setPadding(0, 3, 0, 0);
        col.addView(val);

        parent.addView(col, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        return val;
    }

    private void selecionarTimeframe(String tf) {
        timeframeAtual = tf;
        ultimoSinalTimestamp = 0;
        sinalAtivoAteTimestamp = 0;

        estilizarBotao(btn10s, tf.equals("10s") ? "#00E676" : "#1E293B", tf.equals("10s") ? Color.BLACK : Color.WHITE);
        estilizarBotao(btnM1, tf.equals("M1") ? "#00E676" : "#1E293B", tf.equals("M1") ? Color.BLACK : Color.WHITE);
        estilizarBotao(btnM5, tf.equals("M5") ? "#00E676" : "#1E293B", tf.equals("M5") ? Color.BLACK : Color.WHITE);

        atualizarModoMercado();
        executarVarredura(true);
    }

    private void atualizarModoMercado() {
        if (mercadoAberto) {
            txtMercadoBadge.setText("ABERTO");
            txtMercadoBadge.setTextColor(Color.parseColor("#FBBF24"));
            GradientDrawable gd = new GradientDrawable();
            gd.setColor(Color.parseColor("#78350F"));
            gd.setCornerRadius(10);
            txtMercadoBadge.setBackground(gd);
        } else {
            txtMercadoBadge.setText("OTC");
            txtMercadoBadge.setTextColor(Color.parseColor("#38BDF8"));
            GradientDrawable gd = new GradientDrawable();
            gd.setColor(Color.parseColor("#0C4A6E"));
            gd.setCornerRadius(10);
            txtMercadoBadge.setBackground(gd);
        }

        String expStr = obterExpiracaoTexto();
        String tipoMerc = mercadoAberto ? "ABERTO" : "OTC";
        txtSubHeader.setText("MODO: " + timeframeAtual + " " + tipoMerc + " | EXPIRACAO: " + expStr + " | IA ATIVA");
    }

    private String obterExpiracaoTexto() {
        if (timeframeAtual.equals("10s")) return "10s";
        if (timeframeAtual.equals("M1")) return mercadoAberto ? "2 min (120s)" : "1 min (60s)";
        return "5 min (300s)";
    }

    private void atualizarTextoPlacar() {
        txtPlacar.setText("WIN: " + wins + "  LOSS: " + losses);
    }

    private void atualizarRelogio() {
        if (txtRelogio == null) return;
        SimpleDateFormat sdf = new SimpleDateFormat("HH:mm:ss", Locale.getDefault());
        txtRelogio.setText("RELOGIO: " + sdf.format(new Date()));
    }

    private static class VelaInfo {
        int xCentro;
        int topoY;
        int fundoY;
        int corpoTopoY;
        int corpoFundoY;
        boolean verde;
        int forcaCorpoPct;
    }

    private boolean estaDentroDoPainel(int x, int y) {
        if (rootView == null || params == null) return false;
        int w = rootView.getWidth() > 0 ? rootView.getWidth() : 780;
        int h = rootView.getHeight() > 0 ? rootView.getHeight() : 650;
        int margem = 18;
        return x >= (params.x - margem) && x <= (params.x + w + margem)
                && y >= (params.y - margem) && y <= (params.y + h + margem);
    }

    private Bitmap capturarTelaBitmap() {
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

            Bitmap bmp = Bitmap.createBitmap(
                    screenWidth + rowPadding / pixelStride,
                    screenHeight,
                    Bitmap.Config.ARGB_8888
            );
            bmp.copyPixelsFromBuffer(buffer);
            return Bitmap.createBitmap(bmp, 0, 0, screenWidth, screenHeight);
        } catch (Exception e) {
            return null;
        } finally {
            if (image != null) image.close();
        }
    }

    private void executarVarredura(boolean manual) {
        final Bitmap tela = capturarTelaBitmap();
        if (tela == null) {
            if (manual) {
                txtSinalPrincipal.setText("SEM CAPTURA");
                txtSinalSub.setText("Feche o app e toque em Iniciar -> Iniciar agora");
            }
            return;
        }

        // Area valida do grafico na Pocket Option (evita barras superior/inferior e escala direita)
        int xInicio = (int) (screenWidth * 0.05);
        int xFim = (int) (screenWidth * 0.84);
        int yInicio = (int) (screenHeight * 0.16);
        int yFim = (int) (screenHeight * 0.72);

        List<VelaInfo> velas = extrairVelasVisiveis(tela, xInicio, xFim, yInicio, yFim);

        if (velas.size() < 4) {
            txtTendenciaVal.setText("Poucas velas");
            txtVelaAtualVal.setText("--");
            txtEstrategiaVal.setText("Reposicione");
            txtQualidadeVal.setText("Baixa");
            return;
        }

        VelaInfo velaAtual = velas.get(velas.size() - 1);
        VelaInfo velaAnterior = velas.get(velas.size() - 2);
        VelaInfo velaAntes2 = velas.get(velas.size() - 3);

        // Tendencia macro comparando bloco inicial vs bloco final das velas visiveis
        int metade = velas.size() / 2;
        double mediaInicialY = 0;
        double mediaFinalY = 0;
        for (int i = 0; i < metade; i++) {
            mediaInicialY += (velas.get(i).corpoTopoY + velas.get(i).corpoFundoY) / 2.0;
        }
        for (int i = metade; i < velas.size(); i++) {
            mediaFinalY += (velas.get(i).corpoTopoY + velas.get(i).corpoFundoY) / 2.0;
        }
        mediaInicialY /= metade;
        mediaFinalY /= (velas.size() - metade);

        double alturaGrafico = Math.max(1, yFim - yInicio);
        double inclinacao = (mediaInicialY - mediaFinalY) / alturaGrafico; // >0 = Alta, <0 = Baixa

        String tendencia = "Neutra";
        if (inclinacao > 0.035) tendencia = "Alta Forte";
        else if (inclinacao > 0.012) tendencia = "Alta";
        else if (inclinacao < -0.035) tendencia = "Baixa Forte";
        else if (inclinacao < -0.012) tendencia = "Baixa";

        // Suporte e Resistencia fortes (minimo 2 toques nas ultimas 18 velas)
        int inicioSR = Math.max(0, velas.size() - 18);
        int menorTopoY = Integer.MAX_VALUE;
        int maiorFundoY = Integer.MIN_VALUE;
        for (int i = inicioSR; i < velas.size() - 1; i++) {
            if (velas.get(i).topoY < menorTopoY) menorTopoY = velas.get(i).topoY;
            if (velas.get(i).fundoY > maiorFundoY) maiorFundoY = velas.get(i).fundoY;
        }

        int toleranciaSR = (int) (alturaGrafico * 0.025);
        int toquesResistencia = 0;
        int toquesSuporte = 0;
        for (int i = inicioSR; i < velas.size() - 1; i++) {
            if (Math.abs(velas.get(i).topoY - menorTopoY) <= toleranciaSR) toquesResistencia++;
            if (Math.abs(velas.get(i).fundoY - maiorFundoY) <= toleranciaSR) toquesSuporte++;
        }

        boolean pertoResistenciaForte = (toquesResistencia >= 2) && (Math.abs(velaAtual.topoY - menorTopoY) <= toleranciaSR);
        boolean pertoSuporteForte = (toquesSuporte >= 2) && (Math.abs(velaAtual.fundoY - maiorFundoY) <= toleranciaSR);

        // Atualiza diagnostico visual da vela atual (cor exata da ultima vela visivel)
        txtTendenciaVal.setText(tendencia);
        txtTendenciaVal.setTextColor(tendencia.startsWith("Alta") ? Color.parseColor("#34D399")
                : (tendencia.startsWith("Baixa") ? Color.parseColor("#F87171") : Color.WHITE));

        String corVelaStr = velaAtual.verde ? "Alta (Verde)" : "Baixa (Verm)";
        txtVelaAtualVal.setText(corVelaStr);
        txtVelaAtualVal.setTextColor(velaAtual.verde ? Color.parseColor("#34D399") : Color.parseColor("#F87171"));

        int forcaCalculada = Math.min(98, Math.max(25, velaAtual.forcaCorpoPct));
        txtForcaPct.setText(forcaCalculada + "%");
        barraForca.setProgress(forcaCalculada);

        // Consulta periodica da IA Gemini Vision para confirmar contexto real
        long agora = System.currentTimeMillis();
        if (!consultandoIA && (agora - iaUltimoCheck > 5500 || manual)) {
            iaUltimoCheck = agora;
            consultarGeminiAsync(tela, tendencia, corVelaStr, pertoSuporteForte, pertoResistenciaForte);
        }

        // Mantem sinal ativo visivel na tela por 4 segundos inteiros para dar tempo de clicar
        if (agora < sinalAtivoAteTimestamp && !manual) {
            return;
        }

        // Segundos atuais do relogio
        int segAtual = Integer.parseInt(new SimpleDateFormat("ss", Locale.getDefault()).format(new Date()));
        int minAtual = Integer.parseInt(new SimpleDateFormat("mm", Locale.getDefault()).format(new Date()));

        String acao = "AGUARDANDO";
        String subMsg = "Analisando confirmacao...";
        String estrategiaNome = "Filtrando";
        String qualidade = "Media";
        int corCard = Color.parseColor("#111927");
        int corBorda = Color.parseColor("#1E293B");
        int corTextoPrincipal = Color.parseColor("#E2E8F0");

        // =========================================================================
        // 1. ESTRATEGIA 10s: ALTA PRECISAO (3 VELAS CONSECUTIVAS + TENDENCIA + IA)
        // =========================================================================
        if (timeframeAtual.equals("10s")) {
            boolean tresVerdes = velaAtual.verde && velaAnterior.verde && velaAntes2.verde;
            boolean tresVermelhas = !velaAtual.verde && !velaAnterior.verde && !velaAntes2.verde;
            boolean forcaBoa = velaAtual.forcaCorpoPct >= 62 && velaAnterior.forcaCorpoPct >= 55;
            boolean tendenciaAltaOk = inclinacao > 0.015;
            boolean tendenciaBaixaOk = inclinacao < -0.015;
            boolean iaAprovaCompra = !iaUltimaDirecao.equals("VENDA");
            boolean iaAprovaVenda = !iaUltimaDirecao.equals("COMPRA");

            int resto10s = segAtual % 10; // 0..9 (abertura da proxima vela 10s ocorre no 0)
            int segsParaProximoCiclo = 10 - resto10s;
            boolean cooldownOk = (agora - ultimoSinalTimestamp) >= 24000; // Minimo 24s entre entradas para nao dar tiros seguidos

            if (tresVerdes && forcaBoa && tendenciaAltaOk && !pertoResistenciaForte && iaAprovaCompra) {
                estrategiaNome = "Fluxo 10s IA";
                qualidade = "Alta";
                if (segsParaProximoCiclo >= 3 && segsParaProximoCiclo <= 6 && cooldownOk) {
                    acao = "PREPARE COMPRA";
                    subMsg = "Entre em " + segsParaProximoCiclo + "s - Fluxo Alta 3 velas";
                    corCard = Color.parseColor("#422006");
                    corBorda = Color.parseColor("#F59E0B");
                    corTextoPrincipal = Color.parseColor("#FBBF24");
                } else if ((segsParaProximoCiclo <= 2 || manual) && cooldownOk) {
                    acao = "COMPRA";
                    subMsg = "Entrada 10s - Fluxo Alta confirmado";
                    corCard = Color.parseColor("#064E3B");
                    corBorda = Color.parseColor("#10B981");
                    corTextoPrincipal = Color.parseColor("#34D399");
                    ultimoSinalTimestamp = agora;
                    sinalAtivoAteTimestamp = agora + 4200;
                }
            } else if (tresVermelhas && forcaBoa && tendenciaBaixaOk && !pertoSuporteForte && iaAprovaVenda) {
                estrategiaNome = "Fluxo 10s IA";
                qualidade = "Alta";
                if (segsParaProximoCiclo >= 3 && segsParaProximoCiclo <= 6 && cooldownOk) {
                    acao = "PREPARE VENDA";
                    subMsg = "Entre em " + segsParaProximoCiclo + "s - Fluxo Baixa 3 velas";
                    corCard = Color.parseColor("#422006");
                    corBorda = Color.parseColor("#F59E0B");
                    corTextoPrincipal = Color.parseColor("#FBBF24");
                } else if ((segsParaProximoCiclo <= 2 || manual) && cooldownOk) {
                    acao = "VENDA";
                    subMsg = "Entrada 10s - Fluxo Baixa confirmado";
                    corCard = Color.parseColor("#450A0A");
                    corBorda = Color.parseColor("#EF4444");
                    corTextoPrincipal = Color.parseColor("#F87171");
                    ultimoSinalTimestamp = agora;
                    sinalAtivoAteTimestamp = agora + 4200;
                }
            } else {
                estrategiaNome = "Filtro 10s";
                qualidade = "Baixa";
                subMsg = "Aguardando 3 velas a favor da tendencia...";
            }
        }
        // =========================================================================
        // 2. ESTRATEGIA M1: RETRACAO SO EM S/R FORTE (PRIMEIROS 30s) OU FLUXO LIMPO
        // =========================================================================
        else if (timeframeAtual.equals("M1")) {
            int segsParaVirada = 60 - segAtual;
            boolean cooldownOk = (agora - ultimoSinalTimestamp) >= 45000;

            // Retracao nos primeiros 30s somente tocando Suporte/Resistencia forte (18 velas)
            if (segAtual >= 4 && segAtual <= 28) {
                if (pertoSuporteForte && !velaAtual.verde && velaAtual.forcaCorpoPct < 75 && !iaUltimaDirecao.equals("VENDA")) {
                    estrategiaNome = "Retracao S/R";
                    qualidade = "Alta";
                    if (cooldownOk || manual) {
                        acao = "COMPRA";
                        subMsg = "Retracao Suporte Forte (" + toquesSuporte + " toques) - Exp: " + obterExpiracaoTexto();
                        corCard = Color.parseColor("#064E3B");
                        corBorda = Color.parseColor("#10B981");
                        corTextoPrincipal = Color.parseColor("#34D399");
                        ultimoSinalTimestamp = agora;
                        sinalAtivoAteTimestamp = agora + 4500;
                    }
                } else if (pertoResistenciaForte && velaAtual.verde && velaAtual.forcaCorpoPct < 75 && !iaUltimaDirecao.equals("COMPRA")) {
                    estrategiaNome = "Retracao S/R";
                    qualidade = "Alta";
                    if (cooldownOk || manual) {
                        acao = "VENDA";
                        subMsg = "Retracao Resistencia Forte (" + toquesResistencia + " toques) - Exp: " + obterExpiracaoTexto();
                        corCard = Color.parseColor("#450A0A");
                        corBorda = Color.parseColor("#EF4444");
                        corTextoPrincipal = Color.parseColor("#F87171");
                        ultimoSinalTimestamp = agora;
                        sinalAtivoAteTimestamp = agora + 4500;
                    }
                }
            }

            // Fluxo limpo sem alta volatilidade para proxima vela (aviso com 6s de antecedencia)
            if (acao.equals("AGUARDANDO")) {
                boolean fluxoAltaLimpo = velaAtual.verde && velaAnterior.verde && inclinacao > 0.015 && !pertoResistenciaForte;
                boolean fluxoBaixaLimpo = !velaAtual.verde && !velaAnterior.verde && inclinacao < -0.015 && !pertoSuporteForte;

                if (fluxoAltaLimpo && !iaUltimaDirecao.equals("VENDA")) {
                    estrategiaNome = "Fluxo M1";
                    qualidade = "Alta";
                    if (segsParaVirada >= 4 && segsParaVirada <= 8 && cooldownOk) {
                        acao = "PREPARE COMPRA";
                        subMsg = "Entre em " + segsParaVirada + "s - Fluxo Alta (" + obterExpiracaoTexto() + ")";
                        corCard = Color.parseColor("#422006");
                        corBorda = Color.parseColor("#F59E0B");
                        corTextoPrincipal = Color.parseColor("#FBBF24");
                    } else if ((segsParaVirada <= 3 || manual) && cooldownOk) {
                        acao = "COMPRA";
                        subMsg = "Entrada M1 Fluxo Alta - Exp: " + obterExpiracaoTexto();
                        corCard = Color.parseColor("#064E3B");
                        corBorda = Color.parseColor("#10B981");
                        corTextoPrincipal = Color.parseColor("#34D399");
                        ultimoSinalTimestamp = agora;
                        sinalAtivoAteTimestamp = agora + 4500;
                    }
                } else if (fluxoBaixaLimpo && !iaUltimaDirecao.equals("COMPRA")) {
                    estrategiaNome = "Fluxo M1";
                    qualidade = "Alta";
                    if (segsParaVirada >= 4 && segsParaVirada <= 8 && cooldownOk) {
                        acao = "PREPARE VENDA";
                        subMsg = "Entre em " + segsParaVirada + "s - Fluxo Baixa (" + obterExpiracaoTexto() + ")";
                        corCard = Color.parseColor("#422006");
                        corBorda = Color.parseColor("#F59E0B");
                        corTextoPrincipal = Color.parseColor("#FBBF24");
                    } else if ((segsParaVirada <= 3 || manual) && cooldownOk) {
                        acao = "VENDA";
                        subMsg = "Entrada M1 Fluxo Baixa - Exp: " + obterExpiracaoTexto();
                        corCard = Color.parseColor("#450A0A");
                        corBorda = Color.parseColor("#EF4444");
                        corTextoPrincipal = Color.parseColor("#F87171");
                        ultimoSinalTimestamp = agora;
                        sinalAtivoAteTimestamp = agora + 4500;
                    }
                }
            }
        }
        // =========================================================================
        // 3. ESTRATEGIA M5: RETRACAO ATE 2m30s DO TERMINO vs FLUXO SEPARADO
        // =========================================================================
        else if (timeframeAtual.equals("M5")) {
            int segsNaVelaM5 = (minAtual % 5) * 60 + segAtual; // 0..299
            int segsRestantesM5 = 300 - segsNaVelaM5;
            boolean cooldownOk = (agora - ultimoSinalTimestamp) >= 120000;

            // Retracao S/R valida quando faltam ate 2 minutos e meio (150s) para terminar a vela M5
            if (segsRestantesM5 <= 150 && segsRestantesM5 >= 25) {
                if (pertoSuporteForte && !velaAtual.verde && !iaUltimaDirecao.equals("VENDA")) {
                    estrategiaNome = "Retracao M5";
                    qualidade = "Alta";
                    if (cooldownOk || manual) {
                        acao = "COMPRA";
                        subMsg = "Retracao S/R M5 (restam " + segsRestantesM5 + "s da vela)";
                        corCard = Color.parseColor("#064E3B");
                        corBorda = Color.parseColor("#10B981");
                        corTextoPrincipal = Color.parseColor("#34D399");
                        ultimoSinalTimestamp = agora;
                        sinalAtivoAteTimestamp = agora + 5000;
                    }
                } else if (pertoResistenciaForte && velaAtual.verde && !iaUltimaDirecao.equals("COMPRA")) {
                    estrategiaNome = "Retracao M5";
                    qualidade = "Alta";
                    if (cooldownOk || manual) {
                        acao = "VENDA";
                        subMsg = "Retracao S/R M5 (restam " + segsRestantesM5 + "s da vela)";
                        corCard = Color.parseColor("#450A0A");
                        corBorda = Color.parseColor("#EF4444");
                        corTextoPrincipal = Color.parseColor("#F87171");
                        ultimoSinalTimestamp = agora;
                        sinalAtivoAteTimestamp = agora + 5000;
                    }
                }
            }

            // Fluxo M5 separado (sem confundir com S/R) na abertura da proxima vela M5
            if (acao.equals("AGUARDANDO")) {
                boolean fluxoM5Alta = velaAtual.verde && velaAnterior.verde && velaAntes2.verde && inclinacao > 0.02 && !pertoResistenciaForte;
                boolean fluxoM5Baixa = !velaAtual.verde && !velaAnterior.verde && !velaAntes2.verde && inclinacao < -0.02 && !pertoSuporteForte;

                if (fluxoM5Alta && !iaUltimaDirecao.equals("VENDA")) {
                    estrategiaNome = "Fluxo Vela M5";
                    qualidade = "Alta";
                    if (segsRestantesM5 >= 4 && segsRestantesM5 <= 10 && cooldownOk) {
                        acao = "PREPARE COMPRA";
                        subMsg = "Entre em " + segsRestantesM5 + "s - Fluxo M5 Alta";
                        corCard = Color.parseColor("#422006");
                        corBorda = Color.parseColor("#F59E0B");
                        corTextoPrincipal = Color.parseColor("#FBBF24");
                    } else if ((segsRestantesM5 <= 3 || manual) && cooldownOk) {
                        acao = "COMPRA";
                        subMsg = "Fluxo Vela M5 Alta - Mesma expiracao 5m";
                        corCard = Color.parseColor("#064E3B");
                        corBorda = Color.parseColor("#10B981");
                        corTextoPrincipal = Color.parseColor("#34D399");
                        ultimoSinalTimestamp = agora;
                        sinalAtivoAteTimestamp = agora + 5000;
                    }
                } else if (fluxoM5Baixa && !iaUltimaDirecao.equals("COMPRA")) {
                    estrategiaNome = "Fluxo Vela M5";
                    qualidade = "Alta";
                    if (segsRestantesM5 >= 4 && segsRestantesM5 <= 10 && cooldownOk) {
                        acao = "PREPARE VENDA";
                        subMsg = "Entre em " + segsRestantesM5 + "s - Fluxo M5 Baixa";
                        corCard = Color.parseColor("#422006");
                        corBorda = Color.parseColor("#F59E0B");
                        corTextoPrincipal = Color.parseColor("#FBBF24");
                    } else if ((segsRestantesM5 <= 3 || manual) && cooldownOk) {
                        acao = "VENDA";
                        subMsg = "Fluxo Vela M5 Baixa - Mesma expiracao 5m";
                        corCard = Color.parseColor("#450A0A");
                        corBorda = Color.parseColor("#EF4444");
                        corTextoPrincipal = Color.parseColor("#F87171");
                        ultimoSinalTimestamp = agora;
                        sinalAtivoAteTimestamp = agora + 5000;
                    }
                }
            }
        }

        txtEstrategiaVal.setText(estrategiaNome);
        txtQualidadeVal.setText(qualidade);
        txtQualidadeVal.setTextColor(qualidade.equals("Alta") ? Color.parseColor("#34D399") : Color.parseColor("#94A3B8"));

        txtSinalPrincipal.setText(acao);
        txtSinalPrincipal.setTextColor(corTextoPrincipal);
        txtSinalSub.setText(subMsg);

        GradientDrawable gdVisor = new GradientDrawable();
        gdVisor.setColor(corCard);
        gdVisor.setCornerRadius(14);
        gdVisor.setStroke(2, corBorda);
        boxVisor.setBackground(gdVisor);
    }

    private List<VelaInfo> extrairVelasVisiveis(Bitmap bmp, int xIni, int xFim, int yIni, int yFim) {
        List<VelaInfo> resultado = new ArrayList<>();
        int passoX = 4;
        boolean emVela = false;
        int colInicio = -1;

        List<int[]> faixasVelas = new ArrayList<>();

        for (int x = xIni; x < xFim; x += passoX) {
            int pixelsColoridos = 0;
            for (int y = yIni; y < yFim; y += 3) {
                if (estaDentroDoPainel(x, y)) continue;
                int pixel = bmp.getPixel(x, y);
                if (ehCorDeVela(pixel)) {
                    pixelsColoridos++;
                }
            }
            if (pixelsColoridos >= 3) {
                if (!emVela) {
                    emVela = true;
                    colInicio = x;
                }
            } else {
                if (emVela) {
                    emVela = false;
                    faixasVelas.add(new int[]{colInicio, x - passoX});
                }
            }
        }
        if (emVela && colInicio != -1) {
            faixasVelas.add(new int[]{colInicio, xFim});
        }

        for (int[] faixa : faixasVelas) {
            int cx = (faixa[0] + faixa[1]) / 2;
            int verdes = 0;
            int vermelhos = 0;
            int topo = Integer.MAX_VALUE;
            int fundo = Integer.MIN_VALUE;

            for (int x = faixa[0]; x <= faixa[1]; x += 2) {
                for (int y = yIni; y < yFim; y += 2) {
                    if (estaDentroDoPainel(x, y)) continue;
                    int p = bmp.getPixel(x, y);
                    int tipo = classificarCorVela(p);
                    if (tipo == 1) {
                        verdes++;
                        if (y < topo) topo = y;
                        if (y > fundo) fundo = y;
                    } else if (tipo == -1) {
                        vermelhos++;
                        if (y < topo) topo = y;
                        if (y > fundo) fundo = y;
                    }
                }
            }

            if ((verdes + vermelhos) >= 4 && fundo > topo) {
                VelaInfo v = new VelaInfo();
                v.xCentro = cx;
                v.topoY = topo;
                v.fundoY = fundo;
                v.corpoTopoY = topo + (int) ((fundo - topo) * 0.12);
                v.corpoFundoY = fundo - (int) ((fundo - topo) * 0.12);
                v.verde = verdes >= vermelhos;
                int alturaTotal = Math.max(1, fundo - topo);
                int densidade = Math.min(100, (int) (((verdes + vermelhos) * 3.2 / alturaTotal) * 100));
                v.forcaCorpoPct = Math.max(35, Math.min(98, densidade));
                resultado.add(v);
            }
        }
        return resultado;
    }

    private boolean ehCorDeVela(int pixel) {
        return classificarCorVela(pixel) != 0;
    }

    private int classificarCorVela(int pixel) {
        int r = Color.red(pixel);
        int g = Color.green(pixel);
        int b = Color.blue(pixel);
        // Verde / Ciano Pocket Option
        if (g > 115 && g > r + 28 && g > b - 15) return 1;
        // Vermelho / Coral Pocket Option
        if (r > 130 && r > g + 35 && r > b + 35) return -1;
        return 0;
    }

    private void consultarGeminiAsync(Bitmap telaCompleta, String tendencia, String velaAtualStr, boolean supForte, boolean resForte) {
        if (GEMINI_API_KEY == null || GEMINI_API_KEY.isEmpty()) return;
        consultandoIA = true;

        final Bitmap recorte;
        try {
            int rx = (int) (screenWidth * 0.08);
            int ry = (int) (screenHeight * 0.18);
            int rw = (int) (screenWidth * 0.78);
            int rh = (int) (screenHeight * 0.52);
            Bitmap crop = Bitmap.createBitmap(telaCompleta, rx, ry, rw, rh);
            recorte = Bitmap.createScaledBitmap(crop, 480, 360, true);
        } catch (Exception e) {
            consultandoIA = false;
            return;
        }

        new Thread(() -> {
            try {
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                recorte.compress(Bitmap.CompressFormat.JPEG, 70, baos);
                String base64Img = android.util.Base64.encodeToString(baos.toByteArray(), android.util.Base64.NO_WRAP);

                String prompt = "Voce e um analista de opcoes binarias na Pocket Option. Timeframe: " + timeframeAtual
                        + ". Tendencia local: " + tendencia + ". Ultima vela: " + velaAtualStr
                        + ". Suporte forte: " + supForte + ". Resistencia forte: " + resForte
                        + ". Analise o grafico da imagem e responda ESTRITAMENTE neste formato: DIRECAO|MOTIVO_CURTO "
                        + "onde DIRECAO deve ser COMPRA, VENDA ou NEUTRO (se houver risco de falso rompimento ou lateralidade).";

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
                JSONObject contentObj = new JSONObject();
                contentObj.put("parts", parts);
                JSONArray contents = new JSONArray();
                contents.put(contentObj);
                JSONObject bodyObj = new JSONObject();
                bodyObj.put("contents", contents);

                URL url = new URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent?key=" + GEMINI_API_KEY);
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(6000);
                conn.setDoOutput(true);

                try (OutputStream os = conn.getOutputStream()) {
                    os.write(bodyObj.toString().getBytes("UTF-8"));
                }

                if (conn.getResponseCode() == 200) {
                    BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                    br.close();

                    JSONObject respJson = new JSONObject(sb.toString());
                    String textoIA = respJson.getJSONArray("candidates")
                            .getJSONObject(0)
                            .getJSONObject("content")
                            .getJSONArray("parts")
                            .getJSONObject(0)
                            .getString("text")
                            .trim();

                    String[] partes = textoIA.split(Pattern.quote("|"));
                    String dir = partes[0].trim().toUpperCase();
                    if (dir.contains("COMPRA")) iaUltimaDirecao = "COMPRA";
                    else if (dir.contains("VENDA")) iaUltimaDirecao = "VENDA";
                    else iaUltimaDirecao = "NEUTRO";

                    iaUltimaJustificativa = partes.length > 1 ? partes[1].trim() : "";
                    mainHandler.post(() -> {
                        if (txtStatusIaFooter != null) {
                            txtStatusIaFooter.setText("IA: " + iaUltimaDirecao);
                        }
                    });
                }
            } catch (Exception ignored) {
            } finally {
                consultandoIA = false;
            }
        }).start();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        mainHandler.removeCallbacks(relogioRunnable);
        mainHandler.removeCallbacks(autoScanRunnable);
        liberarCaptura();
        if (captureThread != null) captureThread.quitSafely();
        if (rootView != null && windowManager != null) {
            windowManager.removeView(rootView);
            rootView = null;
        }
    }
}
