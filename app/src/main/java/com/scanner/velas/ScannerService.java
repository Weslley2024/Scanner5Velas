package com.scanner.velas;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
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
import java.util.regex.Pattern;

public class ScannerService extends Service {

    // Configure a chave em SharedPreferences ("kestrel_config", chave "gemini_api_key").
    // Nao mantenha credenciais diretamente no codigo-fonte.
    private static final String PREFS_CONFIG = "kestrel_config";
    private static final String PREF_GEMINI_KEY = "gemini_api_key";
    private static final String CHANNEL_ID = "kestrel_scanner_channel";

    private WindowManager windowManager;
    private LinearLayout rootView;
    private LinearLayout barraPlacar;
    private LinearLayout corpoExpansivel;
    private WindowManager.LayoutParams windowParams;

    private MediaProjection mediaProjection;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private HandlerThread captureThread;
    private Handler captureHandler;
    private Handler mainHandler;

    private int screenWidth = 1080;
    private int screenHeight = 2400;
    private int screenDensity = 420;

    // UI Elements
    private TextView txtTitulo;
    private TextView txtPlacar;
    private Button btnModoPlacar;
    private Button btnMinimizar;
    private Button btnMercado;
    private TextView txtSubModo;
    private TextView txtStatusPrincipal;
    private TextView txtSubStatus;
    private TextView txtPorcentagemForca;
    private ProgressBar barraForca;
    private TextView txtRelogio;
    private TextView txtInfoIA;
    private TextView txtTrendVal;
    private TextView txtVelaAtualVal;
    private TextView txtEstrategiaVal;
    private TextView txtQualidadeVal;
    private Button btnAuto;
    private Button btn10s;
    private Button btnM1;
    private Button btnM5;

    // Estados operacionais
    private int wins = 0;
    private int losses = 0;
    private boolean placarAutomatico = false;
    private boolean painelMinimizado = false;
    private boolean escaneandoAuto = true;
    private boolean mercadoAberto = false;
    private String timeframeAtual = "10s";

    // Controle de tempo e sinais
    private long ultimoSinalTimestamp = 0;
    private long sinalAtivoAte = 0;
    private String sinalAtivoTexto = "";
    private String sinalAtivoDetalhe = "";
    private int sinalAtivoCor = Color.WHITE;
    private boolean sinalAtivoEhPreAlerta = false;

    // Cache IA
    private long ultimaChamadaIA = 0;
    private volatile long iaProximaTentativaTimestamp = 0L;
    private String iaDirecaoCache = "NEUTRO";
    private String iaMotivoCache = "Varredura Micro-Tendencia";
    private int iaConfiancaCache = 0;
    private volatile boolean iaEmExecucao = false;
    private long iaUltimaRespostaTimestamp = 0L;
    private boolean capturaTemporariaOculta = false;

    // Monitoramento de operacao para modo AUTO opcional
    private boolean operacaoAtiva = false;
    private String direcaoOperacao = "";
    private float precoEntradaY = 0f;
    private long fimOperacaoTimestamp = 0;

    private static class VelaInfo {
        int xCentro;
        int topoPavio;
        int basePavio;
        int topoCorpo;
        int baseCorpo;
        boolean verde;
        float forcaCorpo;
        float pavioSuperiorPct;
        float pavioInferiorPct;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        mainHandler = new Handler(Looper.getMainLooper());
        captureThread = new HandlerThread("KestrelCaptureThread");
        captureThread.start();
        captureHandler = new Handler(captureThread.getLooper());

        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        atualizarDimensoesReais();
    }

    private void atualizarDimensoesReais() {
        DisplayMetrics metrics = new DisplayMetrics();
        if (windowManager != null) {
            windowManager.getDefaultDisplay().getRealMetrics(metrics);
            if (metrics.widthPixels > 0 && metrics.heightPixels > 0) {
                if (screenWidth != metrics.widthPixels || screenHeight != metrics.heightPixels) {
                    screenWidth = metrics.widthPixels;
                    screenHeight = metrics.heightPixels;
                    screenDensity = metrics.densityDpi;
                    if (mediaProjection != null && imageReader != null) {
                        recriarVirtualDisplay();
                    }
                }
            }
        }
    }

    private void recriarVirtualDisplay() {
        try {
            if (virtualDisplay != null) {
                virtualDisplay.release();
                virtualDisplay = null;
            }
            if (imageReader != null) {
                imageReader.close();
                imageReader = null;
            }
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
        } catch (Exception ignored) {
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        iniciarNotificacao();

        if (rootView == null) {
            construirPainelFlutuante();
            iniciarLoopRelogioEScan();
        }

        if (intent != null && mediaProjection == null) {
            int resultCode = intent.getIntExtra("RESULT_CODE", intent.getIntExtra("resultCode", -1));
            Intent data = intent.getParcelableExtra("DATA");
            if (data == null) data = intent.getParcelableExtra("DATA_INTENT");
            if (data == null) data = intent.getParcelableExtra("data");

            if (resultCode == android.app.Activity.RESULT_OK && data != null) {
                try {
                    MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
                    if (mpm != null) {
                        mediaProjection = mpm.getMediaProjection(resultCode, data);
                        configurarCapturaTela();
                    }
                } catch (Exception e) {
                    atualizarVisorErro("Falha ao iniciar a captura de tela.");
                }
            }
        }

        return START_STICKY;
    }

    private void iniciarNotificacao() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    "Kestrel Pocket IA Scanner",
                    NotificationManager.IMPORTANCE_LOW
            );
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) {
                manager.createNotificationChannel(channel);
            }
        }

        Notification.Builder builder = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);

        Notification notif = builder
                .setContentTitle("Kestrel Pocket IA Ativo")
                .setContentText("Varredura de micro-tendencia em tempo real")
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .build();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(1, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(1, notif);
        }
    }

    private void configurarCapturaTela() {
        if (mediaProjection == null) return;
        try {
            mediaProjection.registerCallback(new MediaProjection.Callback() {
                @Override
                public void onStop() {
                    super.onStop();
                    liberarCaptura();
                }
            }, captureHandler);

            recriarVirtualDisplay();
        } catch (Exception e) {
            atualizarVisorErro("Falha ao configurar a captura de tela.");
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
            if (mediaProjection != null) {
                mediaProjection.stop();
                mediaProjection = null;
            }
        } catch (Exception ignored) {
        }
    }

    private void atualizarVisorErro(final String msg) {
        mainHandler.post(() -> {
            if (txtStatusPrincipal != null) {
                txtStatusPrincipal.setText("SEM CAPTURA");
                txtStatusPrincipal.setTextColor(Color.parseColor("#FFB300"));
                txtSubStatus.setText(msg);
            }
        });
    }

    private GradientDrawable criarFundo(String hexCor, int raio, String hexBorda, int larguraBorda) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(hexCor));
        gd.setCornerRadius(raio);
        if (hexBorda != null && larguraBorda > 0) {
            gd.setStroke(larguraBorda, Color.parseColor(hexBorda));
        }
        return gd;
    }

    private void construirPainelFlutuante() {
        int layoutFlag = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        int menorLado = Math.min(screenWidth, screenHeight);
        int larguraPainel = Math.min(680, (int) (menorLado * 0.64f));

        windowParams = new WindowManager.LayoutParams(
                larguraPainel,
                WindowManager.LayoutParams.WRAP_CONTENT,
                layoutFlag,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
        );
        windowParams.gravity = Gravity.TOP | Gravity.START;
        windowParams.x = 16;
        windowParams.y = (int) (screenHeight * 0.14f);

        rootView = new LinearLayout(this);
        rootView.setOrientation(LinearLayout.VERTICAL);
        rootView.setBackground(criarFundo("#E80B1018", 20, "#263244", 2));
        rootView.setPadding(12, 10, 12, 10);

        // --- PLACAR COMPACTO: PONTUACAO EM UMA LINHA E BOTOES ABAIXO ---
        barraPlacar = new LinearLayout(this);
        barraPlacar.setOrientation(LinearLayout.VERTICAL);
        barraPlacar.setGravity(Gravity.CENTER);
        barraPlacar.setBackground(criarFundo("#131B26", 12, "#1E293B", 2));
        barraPlacar.setPadding(6, 5, 6, 5);

        txtPlacar = new TextView(this);
        txtPlacar.setText("WIN 0   |   LOSS 0");
        txtPlacar.setTextColor(Color.parseColor("#00E676"));
        txtPlacar.setTextSize(10f);
        txtPlacar.setTypeface(null, Typeface.BOLD);
        txtPlacar.setSingleLine(true);
        txtPlacar.setMaxLines(1);
        txtPlacar.setGravity(Gravity.CENTER);
        txtPlacar.setIncludeFontPadding(false);
        barraPlacar.addView(txtPlacar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout linhaBotoesPlacar = new LinearLayout(this);
        linhaBotoesPlacar.setOrientation(LinearLayout.HORIZONTAL);
        linhaBotoesPlacar.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams linhaPlacarLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        linhaPlacarLp.topMargin = 3;
        barraPlacar.addView(linhaBotoesPlacar, linhaPlacarLp);

        btnModoPlacar = criarBotaoPequeno("MANUAL", "#1E293B", "#38BDF8");
        btnModoPlacar.setOnClickListener(v -> {
            placarAutomatico = !placarAutomatico;
            btnModoPlacar.setText(placarAutomatico ? "AUTO" : "MANUAL");
            btnModoPlacar.setTextColor(placarAutomatico
                    ? Color.parseColor("#00E676") : Color.parseColor("#38BDF8"));
        });
        linhaBotoesPlacar.addView(btnModoPlacar, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.25f));

        Button btnAddWin = criarBotaoPequeno("+W", "#0F3D24", "#00E676");
        btnAddWin.setOnClickListener(v -> {
            wins++;
            atualizarTextoPlacar();
        });
        linhaBotoesPlacar.addView(btnAddWin, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.8f));

        Button btnAddLoss = criarBotaoPequeno("+L", "#3F1219", "#FF5252");
        btnAddLoss.setOnClickListener(v -> {
            losses++;
            atualizarTextoPlacar();
        });
        linhaBotoesPlacar.addView(btnAddLoss, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.8f));

        Button btnZerar = criarBotaoPequeno("ZERAR", "#1E293B", "#CBD5E1");
        btnZerar.setOnClickListener(v -> {
            wins = 0;
            losses = 0;
            operacaoAtiva = false;
            atualizarTextoPlacar();
        });
        linhaBotoesPlacar.addView(btnZerar, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.9f));

        rootView.addView(barraPlacar);

        // --- CABECALHO SEMPRE VISIVEL ---
        LinearLayout cabecalho = new LinearLayout(this);
        cabecalho.setOrientation(LinearLayout.HORIZONTAL);
        cabecalho.setGravity(Gravity.CENTER_VERTICAL);
        cabecalho.setPadding(4, 6, 4, 4);

        txtTitulo = new TextView(this);
        txtTitulo.setText(":: KESTREL IA");
        txtTitulo.setTextColor(Color.WHITE);
        txtTitulo.setTextSize(11.5f);
        txtTitulo.setTypeface(null, Typeface.BOLD);
        cabecalho.addView(txtTitulo, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f));

        btnMercado = criarBotaoPequeno("OTC", "#0C4A6E", "#38BDF8");
        btnMercado.setOnClickListener(v -> {
            mercadoAberto = !mercadoAberto;
            btnMercado.setText(mercadoAberto ? "ABERTO" : "OTC");
            btnMercado.setBackground(criarFundo(mercadoAberto ? "#14532D" : "#0C4A6E", 10, mercadoAberto ? "#22C55E" : "#38BDF8", 1));
            btnMercado.setTextColor(mercadoAberto ? Color.parseColor("#4ADE80") : Color.parseColor("#38BDF8"));
            atualizarSubModo();
        });
        cabecalho.addView(btnMercado);

        btnMinimizar = criarBotaoPequeno(" - ", "#1E293B", "#FACC15");
        btnMinimizar.setOnClickListener(v -> alternarMinimizar());
        cabecalho.addView(btnMinimizar);

        Button btnFechar = criarBotaoPequeno(" X ", "#450A0A", "#FF5252");
        btnFechar.setOnClickListener(v -> {
            escaneandoAuto = false;
            liberarCaptura();
            if (rootView != null && windowManager != null) {
                windowManager.removeView(rootView);
                rootView = null;
            }
            stopSelf();
        });
        cabecalho.addView(btnFechar);

        rootView.addView(cabecalho);

        habilitarArrasto(barraPlacar);
        habilitarArrasto(cabecalho);

        // --- CORPO EXPANSIVEL ---
        corpoExpansivel = new LinearLayout(this);
        corpoExpansivel.setOrientation(LinearLayout.VERTICAL);

        txtSubModo = new TextView(this);
        txtSubModo.setTextColor(Color.parseColor("#38BDF8"));
        txtSubModo.setTextSize(9.5f);
        txtSubModo.setTypeface(null, Typeface.BOLD);
        txtSubModo.setPadding(4, 2, 4, 6);
        corpoExpansivel.addView(txtSubModo);
        atualizarSubModo();

        // Visor Central de Sinal
        LinearLayout visorSinal = new LinearLayout(this);
        visorSinal.setOrientation(LinearLayout.VERTICAL);
        visorSinal.setGravity(Gravity.CENTER);
        visorSinal.setBackground(criarFundo("#111927", 14, "#1E293B", 2));
        visorSinal.setPadding(12, 14, 12, 14);

        txtStatusPrincipal = new TextView(this);
        txtStatusPrincipal.setText("AGUARDANDO");
        txtStatusPrincipal.setTextColor(Color.WHITE);
        txtStatusPrincipal.setTextSize(20f);
        txtStatusPrincipal.setTypeface(null, Typeface.BOLD);
        txtStatusPrincipal.setGravity(Gravity.CENTER);
        visorSinal.addView(txtStatusPrincipal);

        txtSubStatus = new TextView(this);
        txtSubStatus.setText("Analisando velas na ponta direita...");
        txtSubStatus.setTextColor(Color.parseColor("#94A3B8"));
        txtSubStatus.setTextSize(10f);
        txtSubStatus.setMaxLines(2);
        txtSubStatus.setEllipsize(android.text.TextUtils.TruncateAt.END);
        txtSubStatus.setGravity(Gravity.CENTER);
        txtSubStatus.setPadding(0, 4, 0, 0);
        visorSinal.addView(txtSubStatus);

        corpoExpansivel.addView(visorSinal);

        // Linha Forca da Vela / Sinal
        LinearLayout linhaForca = new LinearLayout(this);
        linhaForca.setOrientation(LinearLayout.HORIZONTAL);
        linhaForca.setPadding(4, 10, 4, 2);

        TextView lblForca = new TextView(this);
        lblForca.setText("Forca do corpo da vela (medida visual)");
        lblForca.setTextColor(Color.parseColor("#94A3B8"));
        lblForca.setTextSize(10f);
        linhaForca.addView(lblForca, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f));

        txtPorcentagemForca = new TextView(this);
        txtPorcentagemForca.setText("0%");
        txtPorcentagemForca.setTextColor(Color.parseColor("#38BDF8"));
        txtPorcentagemForca.setTextSize(11f);
        txtPorcentagemForca.setTypeface(null, Typeface.BOLD);
        linhaForca.addView(txtPorcentagemForca);

        corpoExpansivel.addView(linhaForca);

        barraForca = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        barraForca.setMax(100);
        barraForca.setProgress(0);
        LinearLayout.LayoutParams lpBar = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 10);
        lpBar.setMargins(4, 2, 4, 8);
        corpoExpansivel.addView(barraForca, lpBar);

        // Barra do Relogio
        LinearLayout barraRelogio = new LinearLayout(this);
        barraRelogio.setOrientation(LinearLayout.HORIZONTAL);
        barraRelogio.setGravity(Gravity.CENTER_VERTICAL);
        barraRelogio.setBackground(criarFundo("#0C2438", 10, "#0284C7", 2));
        barraRelogio.setPadding(10, 6, 10, 6);

        txtRelogio = new TextView(this);
        txtRelogio.setText("RELOGIO: 00:00:00");
        txtRelogio.setTextColor(Color.parseColor("#38BDF8"));
        txtRelogio.setTextSize(11f);
        txtRelogio.setTypeface(null, Typeface.BOLD);
        barraRelogio.addView(txtRelogio, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f));

        txtInfoIA = new TextView(this);
        txtInfoIA.setText("IA Ponta Direita");
        txtInfoIA.setTextColor(Color.parseColor("#7DD3FC"));
        txtInfoIA.setTextSize(8.5f);
        txtInfoIA.setSingleLine(true);
        txtInfoIA.setMaxLines(1);
        txtInfoIA.setEllipsize(android.text.TextUtils.TruncateAt.END);
        txtInfoIA.setMaxWidth((int) (104 * getResources().getDisplayMetrics().density));
        barraRelogio.addView(txtInfoIA);

        corpoExpansivel.addView(barraRelogio);

        // Grade de 4 Cards Horizontais
        LinearLayout gradeCards = new LinearLayout(this);
        gradeCards.setOrientation(LinearLayout.HORIZONTAL);
        gradeCards.setPadding(0, 8, 0, 8);

        txtTrendVal = adicionarCardDiagnostico(gradeCards, "Tendencia", "Neutra");
        txtVelaAtualVal = adicionarCardDiagnostico(gradeCards, "Vela Atual", "--");
        txtEstrategiaVal = adicionarCardDiagnostico(gradeCards, "Leitura", "Varrendo");
        txtQualidadeVal = adicionarCardDiagnostico(gradeCards, "Qualidade", "Media");

        corpoExpansivel.addView(gradeCards);

        // Barra Inferior de Acoes e Timeframes
        LinearLayout barraBotoes = new LinearLayout(this);
        barraBotoes.setOrientation(LinearLayout.HORIZONTAL);
        barraBotoes.setGravity(Gravity.CENTER_VERTICAL);

        Button btnScan = criarBotaoAcao("ESCANEAR", "#0284C7", Color.WHITE);
        btnScan.setOnClickListener(v -> {
            executarVarreduraCompleta(true);
            if (txtSubStatus != null) txtSubStatus.setText("Nova leitura solicitada. Aguardando validacao da IA.");
        });
        barraBotoes.addView(btnScan, new LinearLayout.LayoutParams(0, 62, 1.25f));

        btnAuto = criarBotaoAcao("AUTO: ON", "#065F46", Color.parseColor("#34D399"));
        btnAuto.setOnClickListener(v -> {
            escaneandoAuto = !escaneandoAuto;
            btnAuto.setText(escaneandoAuto ? "AUTO: ON" : "AUTO: OFF");
            btnAuto.setBackground(criarFundo(escaneandoAuto ? "#065F46" : "#1E293B", 10, null, 0));
            btnAuto.setTextColor(escaneandoAuto ? Color.parseColor("#34D399") : Color.parseColor("#94A3B8"));
        });
        LinearLayout.LayoutParams lpAuto = new LinearLayout.LayoutParams(0, 62, 1.15f);
        lpAuto.setMargins(5, 0, 5, 0);
        barraBotoes.addView(btnAuto, lpAuto);

        btn10s = criarBotaoAcao("10s", "#00C853", Color.BLACK);
        btn10s.setOnClickListener(v -> selecionarTimeframe("10s"));
        barraBotoes.addView(btn10s, new LinearLayout.LayoutParams(0, 62, 0.72f));

        btnM1 = criarBotaoAcao("M1", "#1E293B", Color.WHITE);
        btnM1.setOnClickListener(v -> selecionarTimeframe("M1"));
        LinearLayout.LayoutParams lpM1 = new LinearLayout.LayoutParams(0, 62, 0.72f);
        lpM1.setMargins(5, 0, 5, 0);
        barraBotoes.addView(btnM1, lpM1);

        btnM5 = criarBotaoAcao("M5", "#1E293B", Color.WHITE);
        btnM5.setOnClickListener(v -> selecionarTimeframe("M5"));
        barraBotoes.addView(btnM5, new LinearLayout.LayoutParams(0, 62, 0.72f));

        corpoExpansivel.addView(barraBotoes);
        rootView.addView(corpoExpansivel);

        windowManager.addView(rootView, windowParams);
    }

    private void alternarMinimizar() {
        painelMinimizado = !painelMinimizado;
        if (painelMinimizado) {
            barraPlacar.setVisibility(View.GONE);
            corpoExpansivel.setVisibility(View.GONE);
            btnMercado.setVisibility(View.GONE);
            btnMinimizar.setText(" + ");
            txtTitulo.setText(":: " + txtStatusPrincipal.getText().toString() + "  ");
            txtTitulo.setTextColor(txtStatusPrincipal.getCurrentTextColor());
            windowParams.width = WindowManager.LayoutParams.WRAP_CONTENT;
        } else {
            barraPlacar.setVisibility(View.VISIBLE);
            corpoExpansivel.setVisibility(View.VISIBLE);
            btnMercado.setVisibility(View.VISIBLE);
            btnMinimizar.setText(" - ");
            txtTitulo.setText(":: KESTREL IA");
            txtTitulo.setTextColor(Color.WHITE);
            int menorLado = Math.min(screenWidth, screenHeight);
            windowParams.width = Math.min(680, (int) (menorLado * 0.64f));
        }
        try {
            windowManager.updateViewLayout(rootView, windowParams);
        } catch (Exception ignored) {
        }
    }

    private void habilitarArrasto(View view) {
        view.setOnTouchListener(new View.OnTouchListener() {
            private int initialX;
            private int initialY;
            private float initialTouchX;
            private float initialTouchY;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        initialX = windowParams.x;
                        initialY = windowParams.y;
                        initialTouchX = event.getRawX();
                        initialTouchY = event.getRawY();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        windowParams.x = initialX + (int) (event.getRawX() - initialTouchX);
                        windowParams.y = initialY + (int) (event.getRawY() - initialTouchY);
                        try {
                            windowManager.updateViewLayout(rootView, windowParams);
                        } catch (Exception ignored) {
                        }
                        return true;
                }
                return false;
            }
        });
    }

    private Button criarBotaoPequeno(String texto, String hexBg, String hexTxt) {
        Button b = new Button(this);
        b.setText(texto);
        b.setTextColor(Color.parseColor(hexTxt));
        b.setTextSize(8.5f);
        b.setTypeface(null, Typeface.BOLD);
        b.setBackground(criarFundo(hexBg, 10, "#334155", 1));
        b.setPadding(3, 2, 3, 2);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(30);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        lp.setMargins(4, 0, 0, 0);
        b.setLayoutParams(lp);
        return b;
    }

    private Button criarBotaoAcao(String texto, String hexBg, int corTexto) {
        Button b = new Button(this);
        b.setText(texto);
        b.setTextColor(corTexto);
        b.setTextSize(9.5f);
        b.setTypeface(null, Typeface.BOLD);
        b.setBackground(criarFundo(hexBg, 10, null, 0));
        b.setPadding(4, 4, 4, 4);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        return b;
    }

    private TextView adicionarCardDiagnostico(LinearLayout parent, String titulo, String valorInicial) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(criarFundo("#111927", 10, "#1E293B", 1));
        card.setPadding(8, 6, 8, 6);

        TextView lbl = new TextView(this);
        lbl.setText(titulo);
        lbl.setTextColor(Color.parseColor("#64748B"));
        lbl.setTextSize(9f);
        lbl.setMaxLines(1);
        card.addView(lbl);

        TextView val = new TextView(this);
        val.setText(valorInicial);
        val.setTextColor(Color.WHITE);
        val.setTextSize(10f);
        val.setTypeface(null, Typeface.BOLD);
        val.setPadding(0, 2, 0, 0);
        val.setMaxLines(1);
        card.addView(val);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f);
        lp.setMargins(2, 0, 2, 0);
        parent.addView(card, lp);
        return val;
    }

    private void selecionarTimeframe(String tf) {
        timeframeAtual = tf;
        // Nao apaga um alerta/sinal que ainda esteja dentro do prazo de exibicao.
        // O cache da IA e invalidado para que o novo timeframe solicite uma analise propria.
        iaUltimaRespostaTimestamp = 0L;
        iaDirecaoCache = "NEUTRO";
        iaConfiancaCache = 0;
        iaMotivoCache = "Aguardando analise do novo timeframe";
        operacaoAtiva = false;

        btn10s.setBackground(criarFundo(tf.equals("10s") ? "#00C853" : "#1E293B", 10, null, 0));
        btn10s.setTextColor(tf.equals("10s") ? Color.BLACK : Color.WHITE);

        btnM1.setBackground(criarFundo(tf.equals("M1") ? "#00C853" : "#1E293B", 10, null, 0));
        btnM1.setTextColor(tf.equals("M1") ? Color.BLACK : Color.WHITE);

        btnM5.setBackground(criarFundo(tf.equals("M5") ? "#00C853" : "#1E293B", 10, null, 0));
        btnM5.setTextColor(tf.equals("M5") ? Color.BLACK : Color.WHITE);

        atualizarSubModo();
        executarVarreduraCompleta(true);
    }

    private void atualizarSubModo() {
        String merc = mercadoAberto ? "ABERTO" : "OTC";
        String expTexto;
        if (timeframeAtual.equals("10s")) {
            expTexto = "10s";
        } else if (timeframeAtual.equals("M1")) {
            expTexto = mercadoAberto ? "2 min" : "1 min";
        } else {
            expTexto = "5 min";
        }
        txtSubModo.setText("MODO: " + timeframeAtual + " " + merc + " | EXP: " + expTexto + " | PONTA DIREITA");
    }

    private void atualizarTextoPlacar() {
        txtPlacar.setText("WIN " + wins + "   |   LOSS " + losses);
    }

    private void iniciarLoopRelogioEScan() {
        Runnable runnableLoop = new Runnable() {
            @Override
            public void run() {
                if (rootView == null) return;

                atualizarDimensoesReais();
                String horaAtual = new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date());
                txtRelogio.setText("RELOGIO: " + horaAtual);

                if (escaneandoAuto) {
                    executarVarreduraCompleta(false);
                }

                mainHandler.postDelayed(this, 850);
            }
        };
        mainHandler.post(runnableLoop);
    }

    private Rect obterRetanguloPainel() {
        if (rootView == null) return new Rect(0, 0, 0, 0);
        int[] loc = new int[2];
        rootView.getLocationOnScreen(loc);
        int w = rootView.getWidth() > 0 ? rootView.getWidth() : windowParams.width;
        int h = rootView.getHeight() > 0 ? rootView.getHeight() : 480;
        int margin = 6;
        return new Rect(loc[0] - margin, loc[1] - margin, loc[0] + w + margin, loc[1] + h + margin);
    }

    private Bitmap capturarTelaAtual() {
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

            Bitmap bitmap = Bitmap.createBitmap(
                    screenWidth + rowPadding / pixelStride,
                    screenHeight,
                    Bitmap.Config.ARGB_8888
            );
            bitmap.copyPixelsFromBuffer(buffer);
            Bitmap cropped = Bitmap.createBitmap(bitmap, 0, 0, screenWidth, screenHeight);
            if (cropped != bitmap && !bitmap.isRecycled()) bitmap.recycle();
            return cropped;
        } catch (Exception e) {
            return null;
        } finally {
            if (image != null) {
                image.close();
            }
        }
    }

    private void executarVarreduraCompleta(boolean forcarManual) {
        // Mantem o painel visivel durante a captura para evitar o efeito de piscar.
        // A area ocupada pelo painel e ignorada pelo extrator de velas.
        Bitmap tela = capturarTelaAtual();
        if (tela == null) {
            if (forcarManual && txtSubStatus != null) {
                txtSubStatus.setText("Aguardando frame do grafico...");
            }
            return;
        }
        processarTelaCapturada(tela, forcarManual);
    }

    private void processarTelaCapturada(Bitmap tela, boolean forcarManual) {
        if (tela == null) return;
        // O painel permanece visivel; ignoramos seus pixels para nao confundir
        // os botoes/textos com velas do grafico.
        Rect panelRect = obterRetanguloPainel();
        boolean paisagem = screenWidth > screenHeight;

        // Adapta automaticamente para modo Retrato (em pe) ou Paisagem (deitado)
        int xInicio = paisagem ? (int) (screenWidth * 0.25f) : (int) (screenWidth * 0.18f);
        int xFim = paisagem ? (int) (screenWidth * 0.65f) : (int) (screenWidth * 0.84f);
        int yInicio = paisagem ? (int) (screenHeight * 0.25f) : (int) (screenHeight * 0.34f);
        int yFim = paisagem ? (int) (screenHeight * 0.84f) : (int) (screenHeight * 0.64f);

        List<VelaInfo> velasAtuais = extrairVelasAtuais(tela, xInicio, xFim, yInicio, yFim, panelRect);

        // Mantem APENAS as 5 velas mais recentes na ponta direita para nao ser atrapalhado por historico antigo
        if (velasAtuais.size() > 5) {
            velasAtuais = new ArrayList<>(velasAtuais.subList(velasAtuais.size() - 5, velasAtuais.size()));
        }

        if (velasAtuais.size() < 2) {
            if (!tela.isRecycled()) tela.recycle();
            if (forcarManual && txtSubStatus != null) {
                txtSubStatus.setText("Poucas velas detectadas. Ajuste o grafico e tente novamente.");
            }
            return;
        }

        if (operacaoAtiva && System.currentTimeMillis() >= fimOperacaoTimestamp) {
            VelaInfo ultima = velasAtuais.get(velasAtuais.size() - 1);
            float fechamentoY = ultima.verde ? ultima.topoCorpo : ultima.baseCorpo;
            boolean ganhou = direcaoOperacao.equals("COMPRA")
                    ? (fechamentoY < precoEntradaY - 3)
                    : (fechamentoY > precoEntradaY + 3);
            if (ganhou) wins++;
            else losses++;
            operacaoAtiva = false;
            atualizarTextoPlacar();
        }

        VelaInfo vAtual = velasAtuais.get(velasAtuais.size() - 1);
        VelaInfo vAnt1 = velasAtuais.get(velasAtuais.size() - 2);
        VelaInfo vAnt2 = velasAtuais.size() >= 3 ? velasAtuais.get(velasAtuais.size() - 3) : vAnt1;

        float inclinacaoMicro = calcularInclinacaoMicroTendencia(velasAtuais);

        int resistenciaTopo = Integer.MAX_VALUE;
        int suporteFundo = Integer.MIN_VALUE;
        for (int i = 0; i < velasAtuais.size() - 1; i++) {
            VelaInfo v = velasAtuais.get(i);
            if (v.topoPavio < resistenciaTopo) resistenciaTopo = v.topoPavio;
            if (v.basePavio > suporteFundo) suporteFundo = v.basePavio;
        }

        int toquesResistencia = 0;
        int toquesSuporte = 0;
        int toleranciaSR = Math.max(10, (int) ((yFim - yInicio) * 0.03f));
        for (int i = 0; i < velasAtuais.size() - 1; i++) {
            VelaInfo v = velasAtuais.get(i);
            if (Math.abs(v.topoPavio - resistenciaTopo) <= toleranciaSR) toquesResistencia++;
            if (Math.abs(v.basePavio - suporteFundo) <= toleranciaSR) toquesSuporte++;
        }

        String microTendencia = "Neutra";
        int corMicro = Color.parseColor("#CBD5E1");
        if (inclinacaoMicro < -1.2f || (vAtual.verde && vAnt1.verde)) {
            microTendencia = "Micro Alta";
            corMicro = Color.parseColor("#00E676");
        } else if (inclinacaoMicro > 1.2f || (!vAtual.verde && !vAnt1.verde)) {
            microTendencia = "Micro Baixa";
            corMicro = Color.parseColor("#FF5252");
        }

        int forcaPct = Math.min(99, Math.max(20, (int) (vAtual.forcaCorpo * 100f)));
        barraForca.setProgress(forcaPct);
        txtPorcentagemForca.setText(forcaPct + "%");

        txtTrendVal.setText(microTendencia);
        txtTrendVal.setTextColor(corMicro);

        txtVelaAtualVal.setText(vAtual.verde ? "Alta (Verd)" : "Baixa (Verm)");
        txtVelaAtualVal.setTextColor(vAtual.verde ? Color.parseColor("#00E676") : Color.parseColor("#FF5252"));

        long agora = System.currentTimeMillis();
        if (!iaEmExecucao && agora >= iaProximaTentativaTimestamp
                && ((agora - ultimaChamadaIA >= 8000) || forcarManual)) {
            ultimaChamadaIA = agora;
            int xRecorteIA = Math.max(xInicio, vAtual.xCentro - (int) (screenWidth * 0.28f));
            int larguraIA = Math.max(80, Math.min(tela.getWidth() - xRecorteIA, xFim - xRecorteIA));
            int alturaIA = Math.max(80, Math.min(tela.getHeight() - yInicio, yFim - yInicio));
            if (larguraIA > 0 && alturaIA > 0
                    && xRecorteIA + larguraIA <= tela.getWidth()
                    && yInicio + alturaIA <= tela.getHeight()) {
                Bitmap recorteIA = Bitmap.createBitmap(tela, xRecorteIA, yInicio, larguraIA, alturaIA);
                consultarIAMicroTendencia(recorteIA, microTendencia, forcaPct, toquesSuporte, toquesResistencia);
            }
        }

        tela.recycle();

        if (agora < sinalAtivoAte && !sinalAtivoTexto.isEmpty()
                && !sinalAtivoEhPreAlerta) {
            atualizarVisorPrincipal(sinalAtivoTexto, sinalAtivoDetalhe, sinalAtivoCor);
            return;
        }

        int segundoAtual = Integer.parseInt(new SimpleDateFormat("ss", Locale.getDefault()).format(new Date()));
        int minutoAtual = Integer.parseInt(new SimpleDateFormat("mm", Locale.getDefault()).format(new Date()));

        // A IA valida se nao esta indo contra a tendencia (ou confirma com confianca >= 62%)
        boolean iaRespostaRecente = iaUltimaRespostaTimestamp > 0L
                && (agora - iaUltimaRespostaTimestamp) <= 15000L;
        boolean iaAprovaCompra = iaRespostaRecente
                && iaDirecaoCache.equals("COMPRA") && iaConfiancaCache >= 60;
        boolean iaAprovaVenda = iaRespostaRecente
                && iaDirecaoCache.equals("VENDA") && iaConfiancaCache >= 60;
        long cooldownMs = timeframeAtual.equals("10s") ? 8500L
                : (timeframeAtual.equals("M1") ? 30000L : 60000L);
        boolean cooldownLivre = (agora - ultimoSinalTimestamp >= cooldownMs);

        String acao = "AGUARDANDO";
        String detalhe = "Lendo velas atuais (" + iaMotivoCache + ")";
        String estrategiaLabel = "Varrendo";
        String qualidadeLabel = iaConfiancaCache >= 72 ? "Alta" : "Media";
        int corVisor = Color.WHITE;

        if (timeframeAtual.equals("10s")) {
            int segCiclo10 = segundoAtual % 10;
            boolean fluxoAlta = vAtual.verde && vAnt1.verde && vAtual.forcaCorpo >= 0.45f;
            boolean fluxoBaixa = !vAtual.verde && !vAnt1.verde && vAtual.forcaCorpo >= 0.45f;

            // Pre-alerta com 3 a 6 segundos restantes.
            if (cooldownLivre && segCiclo10 >= 4 && segCiclo10 <= 6) {
                int faltam = 10 - segCiclo10;
                if (fluxoAlta && microTendencia.equals("Micro Alta") && iaRespostaRecente
                        && iaDirecaoCache.equals("COMPRA") && iaConfiancaCache >= 60) {
                    acao = "PREPARE COMPRA";
                    detalhe = "Possivel entrada em 00:0" + faltam + " | Micro alta (" + iaConfiancaCache + "% de confianca IA)";
                    estrategiaLabel = "Pre-10s";
                    corVisor = Color.parseColor("#FACC15");
                    registrarPreAlerta(acao, detalhe, corVisor);
                 } else if (fluxoBaixa && microTendencia.equals("Micro Baixa") && iaRespostaRecente
                        && iaDirecaoCache.equals("VENDA") && iaConfiancaCache >= 60) {
                    acao = "PREPARE VENDA";
                    detalhe = "Possivel entrada em 00:0" + faltam + " | Micro baixa (" + iaConfiancaCache + "% de confianca IA)";
                    estrategiaLabel = "Pre-10s";
                    corVisor = Color.parseColor("#FACC15");
                    registrarPreAlerta(acao, detalhe, corVisor);
                }
            }
            // Disparo efetivo do sinal nos segundos 7, 8, 9, 0 ou 1 (nao trava no segundo 7!)
            else if (cooldownLivre && (segCiclo10 >= 7 || segCiclo10 <= 1)) {
                if (fluxoAlta && microTendencia.equals("Micro Alta") && iaAprovaCompra) {
                    acao = "COMPRA";
                    detalhe = "Entrada 10s - Micro Alta (" + iaConfiancaCache + "%)";
                    estrategiaLabel = "Fluxo 10s";
                    qualidadeLabel = "Alta";
                    corVisor = Color.parseColor("#00E676");
                    registrarDisparoSinal(acao, detalhe, corVisor, 10000, vAtual.topoCorpo);
                } else if (fluxoBaixa && microTendencia.equals("Micro Baixa") && iaAprovaVenda) {
                    acao = "VENDA";
                    detalhe = "Entrada 10s - Micro Baixa (" + iaConfiancaCache + "%)";
                    estrategiaLabel = "Fluxo 10s";
                    qualidadeLabel = "Alta";
                    corVisor = Color.parseColor("#FF5252");
                    registrarDisparoSinal(acao, detalhe, corVisor, 10000, vAtual.baseCorpo);
                }
            }
        } else if (timeframeAtual.equals("M1")) {
            long duracaoExp = mercadoAberto ? 120000L : 60000L;
            boolean fluxoLimpoAlta = vAtual.verde && vAnt1.verde && vAtual.forcaCorpo >= 0.45f && microTendencia.equals("Micro Alta");
            boolean fluxoLimpoBaixa = !vAtual.verde && !vAnt1.verde && vAtual.forcaCorpo >= 0.45f && microTendencia.equals("Micro Baixa");

            if (cooldownLivre && segundoAtual >= 8 && segundoAtual <= 28) {
                boolean tocouSuporteForte = toquesSuporte >= 2
                        && Math.abs(vAtual.basePavio - suporteFundo) <= toleranciaSR
                        && vAtual.pavioInferiorPct >= 0.35f
                        && vAtual.verde;
                boolean tocouResistenciaForte = toquesResistencia >= 2
                        && Math.abs(vAtual.topoPavio - resistenciaTopo) <= toleranciaSR
                        && vAtual.pavioSuperiorPct >= 0.35f
                        && !vAtual.verde;

                if (tocouSuporteForte && iaAprovaCompra) {
                    acao = "COMPRA";
                    detalhe = "Retracao M1 Suporte + IA (" + iaConfiancaCache + "%)";
                    estrategiaLabel = "Retracao";
                    qualidadeLabel = "Alta";
                    corVisor = Color.parseColor("#00E676");
                    registrarDisparoSinal(acao, detalhe, corVisor, duracaoExp, vAtual.topoCorpo);
                } else if (tocouResistenciaForte && iaAprovaVenda) {
                    acao = "VENDA";
                    detalhe = "Retracao M1 Resist. + IA (" + iaConfiancaCache + "%)";
                    estrategiaLabel = "Retracao";
                    qualidadeLabel = "Alta";
                    corVisor = Color.parseColor("#FF5252");
                    registrarDisparoSinal(acao, detalhe, corVisor, duracaoExp, vAtual.baseCorpo);
                }
            }

            if (acao.equals("AGUARDANDO") && cooldownLivre && segundoAtual >= 52 && segundoAtual <= 56) {
                int faltam = 60 - segundoAtual;
                if (fluxoLimpoAlta && iaRespostaRecente && iaDirecaoCache.equals("COMPRA")
                        && iaConfiancaCache >= 60) {
                    acao = "PREPARE COMPRA";
                    detalhe = "Possivel entrada em 00:0" + faltam + " | Micro alta M1";
                    estrategiaLabel = "Pre-M1";
                    corVisor = Color.parseColor("#FACC15");
                    registrarPreAlerta(acao, detalhe, corVisor);
                 } else if (fluxoLimpoBaixa && iaRespostaRecente && iaDirecaoCache.equals("VENDA")
                        && iaConfiancaCache >= 60) {
                    acao = "PREPARE VENDA";
                    detalhe = "Possivel entrada em 00:0" + faltam + " | Micro baixa M1";
                    estrategiaLabel = "Pre-M1";
                    corVisor = Color.parseColor("#FACC15");
                    registrarPreAlerta(acao, detalhe, corVisor);
                }
            }

            if (acao.equals("AGUARDANDO") && cooldownLivre && (segundoAtual >= 57 || segundoAtual <= 2)) {
                if (fluxoLimpoAlta && iaAprovaCompra) {
                    acao = "COMPRA";
                    detalhe = "Fluxo M1 + IA (" + iaConfiancaCache + "%)";
                    estrategiaLabel = "Fluxo M1";
                    qualidadeLabel = "Alta";
                    corVisor = Color.parseColor("#00E676");
                    registrarDisparoSinal(acao, detalhe, corVisor, duracaoExp, vAtual.topoCorpo);
                } else if (fluxoLimpoBaixa && iaAprovaVenda) {
                    acao = "VENDA";
                    detalhe = "Fluxo M1 + IA (" + iaConfiancaCache + "%)";
                    estrategiaLabel = "Fluxo M1";
                    qualidadeLabel = "Alta";
                    corVisor = Color.parseColor("#FF5252");
                    registrarDisparoSinal(acao, detalhe, corVisor, duracaoExp, vAtual.baseCorpo);
                }
            }
        } else if (timeframeAtual.equals("M5")) {
            int minRestantes = 4 - (minutoAtual % 5);
            int segRestantesVelaM5 = (minRestantes * 60) + (60 - segundoAtual);

            if (cooldownLivre && segRestantesVelaM5 <= 150 && segRestantesVelaM5 >= 25) {
                boolean emSuporteForteM5 = toquesSuporte >= 2 && Math.abs(vAtual.basePavio - suporteFundo) <= toleranciaSR && vAtual.pavioInferiorPct >= 0.32f;
                boolean emResistenciaForteM5 = toquesResistencia >= 2 && Math.abs(vAtual.topoPavio - resistenciaTopo) <= toleranciaSR && vAtual.pavioSuperiorPct >= 0.32f;

                if (emSuporteForteM5 && iaAprovaCompra) {
                    acao = "COMPRA";
                    detalhe = "Retracao M5 Suporte (" + segRestantesVelaM5 + "s)";
                    estrategiaLabel = "Retracao";
                    qualidadeLabel = "Alta";
                    corVisor = Color.parseColor("#00E676");
                    registrarDisparoSinal(acao, detalhe, corVisor, segRestantesVelaM5 * 1000L, vAtual.topoCorpo);
                 } else if (emResistenciaForteM5 && iaAprovaVenda) {
                    acao = "VENDA";
                    detalhe = "Retracao M5 Resist. (" + segRestantesVelaM5 + "s)";
                    estrategiaLabel = "Retracao";
                    qualidadeLabel = "Alta";
                    corVisor = Color.parseColor("#FF5252");
                    registrarDisparoSinal(acao, detalhe, corVisor, segRestantesVelaM5 * 1000L, vAtual.baseCorpo);
                }
            }

            boolean fluxoM5Alta = vAtual.verde && vAnt1.verde && microTendencia.equals("Micro Alta");
            boolean fluxoM5Baixa = !vAtual.verde && !vAnt1.verde && microTendencia.equals("Micro Baixa");

            if (acao.equals("AGUARDANDO") && cooldownLivre && segRestantesVelaM5 <= 8 && segRestantesVelaM5 >= 4) {
                if (fluxoM5Alta && iaRespostaRecente && iaDirecaoCache.equals("COMPRA")
                        && iaConfiancaCache >= 60) {
                    acao = "PREPARE COMPRA";
                    detalhe = "Possivel entrada em 00:0" + segRestantesVelaM5 + " | Fluxo M5";
                    estrategiaLabel = "Pre-M5";
                    corVisor = Color.parseColor("#FACC15");
                    registrarPreAlerta(acao, detalhe, corVisor);
                } else if (fluxoM5Baixa && iaRespostaRecente && iaDirecaoCache.equals("VENDA")
                        && iaConfiancaCache >= 60) {
                    acao = "PREPARE VENDA";
                    detalhe = "Possivel entrada em 00:0" + segRestantesVelaM5 + " | Fluxo M5";
                    estrategiaLabel = "Pre-M5";
                    corVisor = Color.parseColor("#FACC15");
                    registrarPreAlerta(acao, detalhe, corVisor);
                }
            } else if (acao.equals("AGUARDANDO") && cooldownLivre && (segRestantesVelaM5 <= 3 || segRestantesVelaM5 >= 297)) {
                if (fluxoM5Alta && iaAprovaCompra) {
                    acao = "COMPRA";
                    detalhe = "Fluxo M5 + IA (" + iaConfiancaCache + "%)";
                    estrategiaLabel = "Fluxo M5";
                    qualidadeLabel = "Alta";
                    corVisor = Color.parseColor("#00E676");
                    registrarDisparoSinal(acao, detalhe, corVisor, 10000L, vAtual.topoCorpo);
                } else if (fluxoM5Baixa && iaAprovaVenda) {
                    acao = "VENDA";
                    detalhe = "Fluxo M5 + IA (" + iaConfiancaCache + "%)";
                    estrategiaLabel = "Fluxo M5";
                    qualidadeLabel = "Alta";
                    corVisor = Color.parseColor("#FF5252");
                    registrarDisparoSinal(acao, detalhe, corVisor, 10000L, vAtual.baseCorpo);
                }
            }
        }

        if (acao.equals("AGUARDANDO") && sinalAtivoEhPreAlerta) {
            if (agora < sinalAtivoAte) {
                acao = sinalAtivoTexto;
                detalhe = sinalAtivoDetalhe;
                corVisor = sinalAtivoCor;
            } else {
                sinalAtivoEhPreAlerta = false;
                sinalAtivoTexto = "";
            }
        }

        atualizarVisorPrincipal(acao, detalhe, corVisor);
        txtEstrategiaVal.setText(estrategiaLabel);
        txtQualidadeVal.setText(qualidadeLabel);
        txtQualidadeVal.setTextColor(qualidadeLabel.equals("Alta") ? Color.parseColor("#00E676") : Color.parseColor("#CBD5E1"));
    }

    private void atualizarVisorPrincipal(String acao, String detalhe, int corVisor) {
        txtStatusPrincipal.setText(acao);
        txtStatusPrincipal.setTextColor(corVisor);
        txtSubStatus.setText(detalhe);

        if (painelMinimizado && txtTitulo != null) {
            txtTitulo.setText(":: " + acao + "  ");
            txtTitulo.setTextColor(corVisor);
        }
    }

    // Mantem o pre-alerta visivel por 5 segundos sem acionar cooldown ou placar.
    private void registrarPreAlerta(String acao, String detalhe, int cor) {
        long agora = System.currentTimeMillis();
        boolean mesmoAlerta = acao.equals(sinalAtivoTexto) && agora < sinalAtivoAte;
        if (!mesmoAlerta) {
            sinalAtivoAte = agora + 5000L;
            sinalAtivoEhPreAlerta = true;
            sinalAtivoTexto = acao;
            sinalAtivoDetalhe = detalhe;
            sinalAtivoCor = cor;
        } else {
            // Atualiza a contagem exibida, mas nao reinicia os 5 segundos.
            sinalAtivoDetalhe = detalhe;
        }
    }

    private void registrarDisparoSinal(String acao, String detalhe, int cor, long duracaoOperacaoMs, float precoY) {
        long agora = System.currentTimeMillis();
        ultimoSinalTimestamp = agora;
        // O sinal permanece na tela durante toda a expiracao configurada.
        sinalAtivoAte = agora + Math.max(4500L, duracaoOperacaoMs);
        sinalAtivoEhPreAlerta = false;
        sinalAtivoTexto = acao;
        sinalAtivoDetalhe = detalhe;
        sinalAtivoCor = cor;

        if (placarAutomatico && !operacaoAtiva) {
            operacaoAtiva = true;
            direcaoOperacao = acao;
            precoEntradaY = precoY;
            fimOperacaoTimestamp = agora + duracaoOperacaoMs;
        }
    }

    private float calcularInclinacaoMicroTendencia(List<VelaInfo> velas) {
        int n = velas.size();
        if (n < 2) return 0f;
        float somaX = 0f, somaY = 0f, somaXY = 0f, somaX2 = 0f;
        for (int i = 0; i < n; i++) {
            VelaInfo v = velas.get(i);
            float centroY = (v.topoCorpo + v.baseCorpo) / 2.0f;
            somaX += i;
            somaY += centroY;
            somaXY += i * centroY;
            somaX2 += i * i;
        }
        float divisor = (n * somaX2) - (somaX * somaX);
        if (Math.abs(divisor) < 0.001f) return 0f;
        return ((n * somaXY) - (somaX * somaY)) / divisor;
    }

    private List<VelaInfo> extrairVelasAtuais(Bitmap bmp, int xIni, int xFim, int yIni, int yFim, Rect panelRect) {
        List<VelaInfo> lista = new ArrayList<>();
        int stepX = 3;
        int stepY = 2;

        boolean emVela = false;
        int colInicio = 0;
        int topoPavio = yFim;
        int basePavio = yIni;
        int topoCorpo = yFim;
        int baseCorpo = yIni;
        int verdes = 0;
        int vermelhas = 0;

        for (int x = xIni; x < xFim; x += stepX) {
            int colVerdes = 0;
            int colVermelhas = 0;
            int colTopo = yFim;
            int colBase = yIni;

            for (int y = yIni; y < yFim; y += stepY) {
                if (panelRect.contains(x, y)) continue;

                int pixel = bmp.getPixel(x, y);
                int r = Color.red(pixel);
                int g = Color.green(pixel);
                int b = Color.blue(pixel);

                boolean ehVerde = (g > 125 && g > r + 28 && g > b + 20);
                boolean ehVermelho = (r > 135 && r > g + 32 && r > b + 25);

                if (ehVerde || ehVermelho) {
                    if (ehVerde) colVerdes++;
                    if (ehVermelho) colVermelhas++;
                    if (y < colTopo) colTopo = y;
                    if (y > colBase) colBase = y;
                }
            }

            int totalCol = colVerdes + colVermelhas;
            if (totalCol >= 3) {
                if (!emVela) {
                    emVela = true;
                    colInicio = x;
                    topoPavio = colTopo;
                    basePavio = colBase;
                    topoCorpo = colTopo;
                    baseCorpo = colBase;
                    verdes = colVerdes;
                    vermelhas = colVermelhas;
                } else {
                    if (colTopo < topoPavio) topoPavio = colTopo;
                    if (colBase > basePavio) basePavio = colBase;
                    if (totalCol >= 6) {
                        if (colTopo < topoCorpo) topoCorpo = colTopo;
                        if (colBase > baseCorpo) baseCorpo = colBase;
                    }
                    verdes += colVerdes;
                    vermelhas += colVermelhas;
                }
            } else if (emVela) {
                int largura = x - colInicio;
                int alturaTotal = Math.max(1, basePavio - topoPavio);
                if (largura >= 4 && alturaTotal >= 8) {
                    VelaInfo v = new VelaInfo();
                    v.xCentro = (colInicio + x) / 2;
                    v.topoPavio = topoPavio;
                    v.basePavio = basePavio;
                    v.topoCorpo = Math.max(topoPavio, topoCorpo);
                    v.baseCorpo = Math.min(basePavio, Math.max(v.topoCorpo + 2, baseCorpo));
                    v.verde = (verdes >= vermelhas);
                    int alturaCorpo = Math.max(1, v.baseCorpo - v.topoCorpo);
                    v.forcaCorpo = Math.min(1.0f, (float) alturaCorpo / (float) alturaTotal);
                    v.pavioSuperiorPct = (float) (v.topoCorpo - v.topoPavio) / (float) alturaTotal;
                    v.pavioInferiorPct = (float) (v.basePavio - v.baseCorpo) / (float) alturaTotal;
                    lista.add(v);
                }
                emVela = false;
            }
        }
        return lista;
    }

    private void consultarIAMicroTendencia(final Bitmap recorte, final String microLocal,
            final int forcaLocal, final int supToques, final int resToques) {
        if (recorte == null || iaEmExecucao) {
            if (recorte != null && !recorte.isRecycled()) recorte.recycle();
            return;
        }

        iaEmExecucao = true;
        final String timeframeSolicitado = timeframeAtual;
        new Thread(() -> {
            HttpURLConnection conn = null;
            Bitmap reduzido = null;
            try {
                reduzido = Bitmap.createScaledBitmap(recorte, 480, 320, true);
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                reduzido.compress(Bitmap.CompressFormat.JPEG, 72, baos);
                String base64Img = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);

                String prompt = "Analise visualmente apenas as ultimas 4 a 5 velas mais recentes na ponta direita "
                        + "do grafico. Nao invente dados e nao prometa resultado. "
                        + "Timeframe: " + timeframeSolicitado + " | Tendencia local: " + microLocal
                        + " | Forca do corpo: " + forcaLocal + "% | Toques suporte: " + supToques
                        + " | Toques resistencia: " + resToques + ". "
                        + "Responda em uma unica linha no formato DIRECAO|CONFIANCA_0_A_100|MOTIVO_CURTO. "
                        + "DIRECAO deve ser COMPRA, VENDA ou NEUTRO. Se a imagem nao permitir leitura clara, "
                        + "responda NEUTRO|0|Grafico sem leitura clara.";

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

                String apiKey = getSharedPreferences(PREFS_CONFIG, MODE_PRIVATE)
                        .getString(PREF_GEMINI_KEY, "");
                if (apiKey == null || apiKey.trim().isEmpty()) {
                    publicarErroGemini("Chave Gemini nao configurada");
                    return;
                }

                URL url = new URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.8-flash:generateContent");
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                conn.setRequestProperty("x-goog-api-key", apiKey.trim());
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(30000);
                conn.setDoOutput(true);
                conn.setUseCaches(false);

                byte[] payload = bodyObj.toString().getBytes("UTF-8");
                conn.setFixedLengthStreamingMode(payload.length);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(payload);
                    os.flush();
                }

                int responseCode = conn.getResponseCode();
                java.io.InputStream responseStream = (responseCode >= 200 && responseCode < 300)
                        ? conn.getInputStream() : conn.getErrorStream();

                StringBuilder responseBody = new StringBuilder();
                if (responseStream != null) {
                    try (BufferedReader br = new BufferedReader(
                            new InputStreamReader(responseStream, "UTF-8"))) {
                        String line;
                        while ((line = br.readLine()) != null) responseBody.append(line);
                    }
                }

                if (responseCode < 200 || responseCode >= 300) {
                    String msg;
                    if (responseCode == 503) {
                        msg = "Gemini temporariamente sobrecarregada (HTTP 503). Nova tentativa na proxima varredura.";
                    } else if (responseCode == 429) {
                        msg = "Limite de requisicoes da Gemini atingido (HTTP 429). Aguarde e tente novamente.";
                    } else if (responseCode == 401 || responseCode == 403) {
                        msg = "Chave Gemini invalida ou sem permissao (HTTP " + responseCode + "). Confira sua chave.";
                    } else if (responseCode == 404) {
                        msg = "Modelo Gemini nao encontrado (HTTP 404). Confira o modelo configurado.";
                    } else {
                        msg = "Erro de comunicacao com a Gemini (HTTP " + responseCode + ").";
                    }
                    publicarErroGemini(msg);
                    return;
                }

                JSONObject respJson = new JSONObject(responseBody.toString());
                JSONArray candidates = respJson.optJSONArray("candidates");
                if (candidates == null || candidates.length() == 0) {
                    publicarErroGemini("A Gemini nao retornou uma analise utilizavel. Tente novamente.");
                    return;
                }

                JSONObject candidate = candidates.optJSONObject(0);
                JSONObject contentObjResp = candidate == null ? null : candidate.optJSONObject("content");
                JSONArray responseParts = contentObjResp == null ? null : contentObjResp.optJSONArray("parts");
                JSONObject firstPart = responseParts == null ? null : responseParts.optJSONObject(0);
                String textoIA = firstPart == null ? "" : firstPart.optString("text", "").trim();
                String[] partes = textoIA.split(Pattern.quote("|"), 3);
                if (partes.length < 2) {
                    publicarErroGemini("A resposta da Gemini veio em formato inesperado. Tente novamente.");
                    return;
                }

                String dir = partes[0].trim().toUpperCase(Locale.ROOT);
                if (dir.contains("COMPRA") || dir.contains("CALL")) dir = "COMPRA";
                else if (dir.contains("VENDA") || dir.contains("PUT")) dir = "VENDA";
                else dir = "NEUTRO";

                int conf = 0;
                try {
                    conf = Integer.parseInt(partes[1].replaceAll("[^0-9]", ""));
                } catch (Exception ignored) { }
                conf = Math.max(0, Math.min(100, conf));
                String motivo = partes.length >= 3 ? partes[2].trim() : "Analise concluida";
                if (motivo.length() > 48) motivo = motivo.substring(0, 48);

                final String fDir = dir;
                final int fConf = conf;
                final String fMotivo = motivo;
                mainHandler.post(() -> {
                    if (!timeframeAtual.equals(timeframeSolicitado)) return;
                    iaDirecaoCache = fDir;
                    iaConfiancaCache = fConf;
                    iaMotivoCache = fMotivo;
                    iaUltimaRespostaTimestamp = System.currentTimeMillis();
                    iaProximaTentativaTimestamp = 0L;
            if (txtInfoIA != null) txtInfoIA.setText("IA: " + fDir + " (" + fConf + "%)");
                });

            } catch (java.net.SocketTimeoutException ex) {
                publicarErroGemini("A Gemini demorou mais de 30 segundos para responder. Verifique a internet; nova tentativa na proxima varredura.");
            } catch (java.io.IOException ex) {
                publicarErroGemini("Falha de conexao com a Gemini. Verifique a internet e tente novamente.");
            } catch (Exception ex) {
                publicarErroGemini("Nao foi possivel concluir a analise da Gemini. Tente novamente.");
            } finally {
                if (conn != null) conn.disconnect();
                if (reduzido != null && !reduzido.isRecycled()) reduzido.recycle();
                if (recorte != null && !recorte.isRecycled()) recorte.recycle();
                iaEmExecucao = false;
            }
        }, "KestrelGeminiRequest").start();
    }

    private void publicarErroGemini(final String mensagem) {
        mainHandler.post(() -> {
            iaDirecaoCache = "NEUTRO";
            iaConfiancaCache = 0;
            iaUltimaRespostaTimestamp = 0L;
            iaMotivoCache = mensagem;
            long esperaMs = mensagem.contains("503") ? 15000L
                    : (mensagem.contains("429") ? 30000L
                    : (mensagem.contains("30 segundos") ? 12000L : 10000L));
            iaProximaTentativaTimestamp = System.currentTimeMillis() + esperaMs;
            String resumo;
            if (mensagem.contains("503")) resumo = "IA: indisponivel (503)";
            else if (mensagem.contains("429")) resumo = "IA: limite atingido";
            else if (mensagem.contains("Chave")) resumo = "IA: confira a chave";
            else if (mensagem.contains("30 segundos")) resumo = "IA: tempo esgotado";
            else resumo = "IA: falha de conexao";
            if (txtInfoIA != null) txtInfoIA.setText(resumo);
            if (txtQualidadeVal != null) txtQualidadeVal.setText("Indisponivel");
            if (txtPorcentagemForca != null) txtPorcentagemForca.setText("â€”");
        });
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        escaneandoAuto = false;
        capturaTemporariaOculta = false;
        if (rootView != null && windowManager != null) {
            try { windowManager.removeView(rootView); } catch (Exception ignored) { }
            rootView = null;
        }
        liberarCaptura();
        if (captureThread != null) {
            captureThread.quitSafely();
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
