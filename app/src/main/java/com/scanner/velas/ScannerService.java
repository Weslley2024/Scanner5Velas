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

    private static final String GEMINI_API_KEY = "AQ.Ab8RN6K5ITwk_JZPgN4HdzU9qyALGMRKH-6eBMONKM_irkdP0g";
    private static final String GEMINI_ENDPOINT = "https://googleapis.com";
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

    // Controle de tempo e sinais travados ate o fim da vela
    private long ultimoSinalTimestamp = 0;
    private long sinalAtivoAte = 0;
    private String sinalAtivoTexto = "";
    private String sinalAtivoDetalheBase = "";
    private int sinalAtivoCor = Color.WHITE;

    // Cache e protecao de cota da IA
    private long ultimaChamadaIA = 0;
    private long iaBloqueadaAte = 0;
    private String iaDirecaoCache = "NEUTRO";
    private String iaMotivoCache = "Aguardando gatilho";
    private int iaConfiancaCache = 0;
    private boolean iaEmExecucao = false;

    // Monitoramento de operacao para placar AUTO preciso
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
                    atualizarVisorErro("Erro MediaProjection: " + e.getMessage());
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
            atualizarVisorErro("Falha VirtualDisplay: " + e.getMessage());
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
