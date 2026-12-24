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

    // Cole sua chave gratuita do Google AI Studio dentro das aspas abaixo para ativar a IA Cloud Online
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
    private  boolean jaContabilizouOperacao = false;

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
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        rootView = new LinearLayout(this);
        rootView.setOrientation(LinearLayout.VERTICAL);

        // CARD 1 (SUPERIOR): PLACAR WINS / LOSSES ESTILO KESTREL
        LinearLayout cardPlacar = new LinearLayout(this);
        cardPlacar.setOrientation(LinearLayout.HORIZONTAL);
        cardPlacar.setGravity(Gravity.CENTER_VERTICAL);
        cardPlacar.setBackground(criarCard("#F20D1419", "#1E3A3A", 20));
        cardPlacar.setPadding(16, 10, 12, 10);
        LinearLayout.LayoutParams cardPlacarLp = new LinearLayout.LayoutParams(450, LinearLayout.LayoutParams.WRAP_CONTENT);
        cardPlacarLp.setMargins(0, 0, 0, 6);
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
        divisor.setBackgroundColor(Color.parseColor("#1F2E38"));
        divisor.setLayoutParams(new LinearLayout.LayoutParams(2, 46));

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

        Button btnZerar = new Button(this);
        btnZerar.setText("↺");
        btnZerar.setTextColor(Color.WHITE);
        btnZerar.setTextSize(12);
        btnZerar.setPadding(0, 0, 0, 0);
        btnZerar.setBackground(criarCard("#1B2832", "#2D4250", 10));
        btnZerar.setOnClickListener(v -> {
            wins = 0;
            losses = 0;
            atualizarPlacar();
        });

        cardPlacar.addView(colWins);
        cardPlacar.addView(divisor);
        cardPlacar.addView(colLosses);
        cardPlacar.addView(btnZerar, new LinearLayout.LayoutParams(54, 54));
        rootView.addView(cardPlacar);

        // CARD 2 (PRINCIPAL): KESTREL SCANNER + IA
        LinearLayout painel = new LinearLayout(this);
        painel.setOrientation(LinearLayout.VERTICAL);
        painel.setBackground(criarCard("#F20C1318", "#1E3B3B", 22));
