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
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import java.nio.ByteBuffer;

public class ScannerService extends Service {
    private WindowManager windowManager;
    private LinearLayout rootView, visorBox;
    private View caixaLeitura;
    private TextView txtPrincipal, txtSub, txtTrend, txtLastCandle, txtPattern, txtQuality;
    private ProgressBar barraForca;
    private MediaProjection mediaProjection;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private int screenWidth, screenHeight, screenDensity;
    private Handler handler = new Handler(Looper.getMainLooper());
    private boolean escaneandoAuto = false;

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        criarNotificacao();
        if (rootView == null) {
            iniciarJanelaFlutuante();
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
        NotificationChannel channel = new NotificationChannel("scanner_ch", "Scanner Ativo", NotificationManager.IMPORTANCE_LOW);
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
        Notification notification = new Notification.Builder(this, "scanner_ch")
                .setContentTitle("Scanner 5 Velas Pro")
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
    private void iniciarJanelaFlutuante() {
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        rootView = new LinearLayout(this);
        rootView.setOrientation(LinearLayout.VERTICAL);

        caixaLeitura = new View(this);
        GradientDrawable bordaMira = new GradientDrawable();
        bordaMira.setColor(Color.TRANSPARENT);
        bordaMira.setStroke(4, Color.parseColor("#00E5FF"));
        bordaMira.setCornerRadius(12);
        caixaLeitura.setBackground(bordaMira);
        rootView.addView(caixaLeitura, new LinearLayout.LayoutParams(540, 240));

        LinearLayout painel = new LinearLayout(this);
        painel.setOrientation(LinearLayout.VERTICAL);
        painel.setBackground(criarCard("#F011161D", "#263238", 24));
        painel.setPadding(22, 18, 22, 18);

        LinearLayout topo = new LinearLayout(this);
        topo.setOrientation(LinearLayout.HORIZONTAL);
        TextView marca = new TextView(this);
        marca.setText("SCANNER 5 VELAS PRO");
        marca.setTextColor(Color.parseColor("#00E676"));
        marca.setTextSize(11);
        marca.setTypeface(null, Typeface.BOLD);
        marca.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView btnFechar = new TextView(this);
        btnFechar.setText(" X ");
        btnFechar.setTextColor(Color.GRAY);
        btnFechar.setTextSize(14);
        btnFechar.setOnClickListener(v -> stopSelf());
        topo.addView(marca);
        topo.addView(btnFechar);
        painel.addView(topo);

        visorBox = new LinearLayout(this);
        visorBox.setOrientation(LinearLayout.VERTICAL);
        visorBox.setGravity(Gravity.CENTER);
        visorBox.setBackground(criarCard("#1A232E", "#2E3B4E", 16));
        visorBox.setPadding(15, 16, 15, 16);
        LinearLayout.LayoutParams visorParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        visorParams.setMargins(0, 10, 0, 10);
        visorBox.setLayoutParams(visorParams);

        txtPrincipal = new TextView(this);
        txtPrincipal.setText("READY TO SCAN");
        txtPrincipal.setTextColor(Color.WHITE);
        txtPrincipal.setTextSize(20);
        txtPrincipal.setTypeface(null, Typeface.BOLD);
        txtPrincipal.setGravity(Gravity.CENTER);

        txtSub = new TextView(this);
        txtSub.setText("Encaixe as 5 velas na mira acima");
        txtSub.setTextColor(Color.parseColor("#90A4AE"));
        txtSub.setTextSize(11);
        txtSub.setGravity(Gravity.CENTER);

        visorBox.addView(txtPrincipal);
        visorBox.addView(txtSub);
        painel.addView(visorBox);

        TextView lblForca = new TextView(this);
        lblForca.setText("Signal strength");
        lblForca.setTextColor(Color.parseColor("#90A4AE"));
        lblForca.setTextSize(10);
        painel.addView(lblForca);

        barraForca = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        barraForca.setMax(100);
        barraForca.setProgress(0);
        painel.addView(barraForca);

        LinearLayout linha1 = new LinearLayout(this);
        linha1.setOrientation(LinearLayout.HORIZONTAL);
        txtTrend = criarBoxInfo(linha1, "Trend: --");
        txtLastCandle = criarBoxInfo(linha1, "Last: --");
        painel.addView(linha1);

        LinearLayout linha2 = new LinearLayout(this);
        linha2.setOrientation(LinearLayout.HORIZONTAL);
        txtPattern = criarBoxInfo(linha2, "Pattern: --");
        txtQuality = criarBoxInfo(linha2, "Quality: --");
        painel.addView(linha2);

        LinearLayout botoes = new LinearLayout(this);
        botoes.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams btnRowParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        btnRowParams.setMargins(0, 10, 0, 0);
        botoes.setLayoutParams(btnRowParams);

        Button btnScan = new Button(this);
        btnScan.setText("SCAN");
        btnScan.setTextColor(Color.BLACK);
        btnScan.setTypeface(null, Typeface.BOLD);
        btnScan.setBackground(criarCard("#00E676", "#00C853", 14));
        btnScan.setLayoutParams(new LinearLayout.LayoutParams(0, 85, 1.3f));
        btnScan.setOnClickListener(v -> iniciarAnimacaoScan());

        Button btnAuto = new Button(this);
        btnAuto.setText("AUTO: OFF");
        btnAuto.setTextColor(Color.WHITE);
        btnAuto.setTextSize(11);
        btnAuto.setBackground(criarCard("#263238", "#37474F", 14));
        LinearLayout.LayoutParams autoParams = new LinearLayout.LayoutParams(0, 85, 1f);
        autoParams.setMargins(10, 0, 0, 0);
        btnAuto.setLayoutParams(autoParams);
        btnAuto.setOnClickListener(v -> {
            escaneandoAuto = !escaneandoAuto;
            btnAuto.setText(escaneandoAuto ? "AUTO: ON" : "AUTO: OFF");
            btnAuto.setBackground(criarCard(escaneandoAuto ? "#00B0FF" : "#263238", "#37474F", 14));
            if (escaneandoAuto) loopAuto();
        });

        botoes.addView(btnScan);
        botoes.addView(btnAuto);
        painel.addView(botoes);

        rootView.addView(painel, new LinearLayout.LayoutParams(540, LinearLayout.LayoutParams.WRAP_CONTENT));
        int layoutFlag = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                layoutFlag,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = 80;
        params.y = 250;

        painel.setOnTouchListener(new View.OnTouchListener() {
            private int initialX, initialY;
            private float initialTouchX, initialTouchY;
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        initialX = params.x; initialY = params.y;
                        initialTouchX = event.getRawX(); initialTouchY = event.getRawY();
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

        windowManager.addView(rootView, params);
    }

    private TextView criarBoxInfo(LinearLayout pai, String textoInicial) {
        TextView tv = new TextView(this);
        tv.setText(textoInicial);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(10);
        tv.setBackground(criarCard("#1A232E", "#263238", 10));
        tv.setPadding(12, 8, 12, 8);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(4, 6, 4, 0);
        tv.setLayoutParams(lp);
        pai.addView(tv);
        return tv;
    }

    private void iniciarAnimacaoScan() {
        visorBox.setBackground(criarCard("#1A232E", "#00E5FF", 16));
        txtPrincipal.setText("SCANNING...");
        txtPrincipal.setTextColor(Color.parseColor("#00E5FF"));
        txtSub.setText("Analisando fluxo das 5 velas...");
        handler.postDelayed(this::capturarEAnalisar, 450);
    }

    private void loopAuto() {
        if (!escaneandoAuto) return;
        capturarEAnalisar();
        handler.postDelayed(this::loopAuto, 1500);
    }

    private void capturarEAnalisar() {
        if (imageReader == null) return;
        Image image = imageReader.acquireLatestImage();
        if (image == null) return;
        try {
            Image.Plane[] planes = image.getPlanes();
            ByteBuffer buffer = planes[0].getBuffer();
            int pixelStride = planes[0].getPixelStride();
            int rowStride = planes[0].getRowStride();
            int rowPadding = rowStride - pixelStride * screenWidth;

            Bitmap fullBitmap = Bitmap.createBitmap(screenWidth + rowPadding / pixelStride, screenHeight, Bitmap.Config.ARGB_8888);
            fullBitmap.copyPixelsFromBuffer(buffer);

            int[] loc = new int[2];
            caixaLeitura.getLocationOnScreen(loc);
            int x = Math.max(0, loc[0]);
            int y = Math.max(0, loc[1]);
            int w = Math.min(caixaLeitura.getWidth(), fullBitmap.getWidth() - x);
            int h = Math.min(caixaLeitura.getHeight(), fullBitmap.getHeight() - y);

            if (w > 10 && h > 10) {
                Bitmap recorte = Bitmap.createBitmap(fullBitmap, x, y, w, h);
                analisar5Velas(recorte);
                recorte.recycle();
            }
            fullBitmap.recycle();
        } finally {
            image.close();
        }
    }

    private void analisar5Velas(Bitmap area) {
        int largura = area.getWidth();
        int altura = area.getHeight();
        int fatia = largura / 5;
        int verdes = 0, vermelhas = 0;
        String ultima = "Neutral";

        for (int i = 0; i < 5; i++) {
            int pxV = 0, pxR = 0;
            for (int x = i * fatia + 4; x < (i + 1) * fatia - 4; x += 2) {
                for (int y = 4; y < altura - 4; y += 2) {
                    int p = area.getPixel(x, y);
                    int r = Color.red(p), g = Color.green(p), b = Color.blue(p);
                    if (g > r + 35 && g > b + 35) pxV++;
                    else if (r > g + 35 && r > b + 35) pxR++;
                }
            }
            if (pxV > pxR && pxV > 10) {
                verdes++;
                if (i == 4) ultima = "Bullish";
            } else if (pxR > pxV && pxR > 10) {
                vermelhas++;
                if (i == 4) ultima = "Bearish";
            }
        }

        int forca = Math.max(verdes, vermelhas) * 20;
        barraForca.setProgress(forca);
        txtLastCandle.setText("Last: " + ultima);

        if (verdes >= 3 && ultima.equals("Bullish")) {
            visorBox.setBackground(criarCard("#0D2B1D", "#00E676", 16));
            txtPrincipal.setText("BUY (CALL)");
            txtPrincipal.setTextColor(Color.parseColor("#00E676"));
            txtSub.setText("Enter within 00:05 - " + verdes + "/5 Bullish");
            txtTrend.setText("Trend: Up");
            txtPattern.setText(verdes >= 4 ? "Momentum Up" : "3+ Soldiers");
            txtQuality.setText(verdes >= 4 ? "Quality: High" : "Quality: Medium");
        } else if (vermelhas >= 3 && ultima.equals("Bearish")) {
            visorBox.setBackground(criarCard("#2B1115", "#FF5252", 16));
            txtPrincipal.setText("SELL (PUT)");
            txtPrincipal.setTextColor(Color.parseColor("#FF5252"));
            txtSub.setText("Enter within 00:05 - " + vermelhas + "/5 Bearish");
            txtTrend.setText("Trend: Down");
            txtPattern.setText(vermelhas >= 4 ? "Momentum Down" : "3+ Crows");
            txtQuality.setText(vermelhas >= 4 ? "Quality: High" : "Quality: Medium");
        } else {
            visorBox.setBackground(criarCard("#1A232E", "#FFD600", 16));
            txtPrincipal.setText("WAIT");
            txtPrincipal.setTextColor(Color.parseColor("#FFD600"));
            txtSub.setText("No clear signal - wait");
            txtTrend.setText("Trend: Sideways");
            txtPattern.setText("No pattern");
            txtQuality.setText("Quality: Low");
        }
    }

    @Override
    public void onDestroy() {
        escaneandoAuto = false;
        if (rootView != null && windowManager != null) windowManager.removeView(rootView);
        if (virtualDisplay != null) virtualDisplay.release();
        if (mediaProjection != null) mediaProjection.stop();
        super.onDestroy();
    }
}
