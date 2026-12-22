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
import android.widget.TextView;
import java.nio.ByteBuffer;

public class ScannerService extends Service {
    private WindowManager windowManager;
    private LinearLayout rootView;
    private View caixaLeitura;
    private TextView txtResultado, txtDetalhes;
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
        NotificationChannel channel = new NotificationChannel("scanner_ch", "Scanner Ativo", NotificationManager.IMPORTANCE_LOW);
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
        Notification notification = new Notification.Builder(this, "scanner_ch")
                .setContentTitle("Scanner 5 Velas Ativo")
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

    private void iniciarJanelaFlutuante() {
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);

        rootView = new LinearLayout(this);
        rootView.setOrientation(LinearLayout.VERTICAL);

        caixaLeitura = new View(this);
        GradientDrawable borda = new GradientDrawable();
        borda.setColor(Color.TRANSPARENT);
        borda.setStroke(4, Color.parseColor("#00E5FF"));
        caixaLeitura.setBackground(borda);
        rootView.addView(caixaLeitura, new LinearLayout.LayoutParams(520, 260));

        LinearLayout painel = new LinearLayout(this);
        painel.setOrientation(LinearLayout.VERTICAL);
        painel.setBackgroundColor(Color.parseColor("#E6181A20"));
        painel.setPadding(20, 15, 20, 15);

        txtResultado = new TextView(this);
        txtResultado.setText("POSICIONE NAS 5 VELAS");
        txtResultado.setTextColor(Color.WHITE);
        txtResultado.setTextSize(15);
        txtResultado.setGravity(Gravity.CENTER);
        painel.addView(txtResultado);

        txtDetalhes = new TextView(this);
        txtDetalhes.setText("Arraste pela barra para mover");
        txtDetalhes.setTextColor(Color.LTGRAY);
        txtDetalhes.setTextSize(11);
        txtDetalhes.setGravity(Gravity.CENTER);
        painel.addView(txtDetalhes);
                LinearLayout botoes = new LinearLayout(this);
        botoes.setOrientation(LinearLayout.HORIZONTAL);
        botoes.setGravity(Gravity.CENTER);

        Button btnScan = new Button(this);
        btnScan.setText("LER AGORA");
        btnScan.setTextSize(11);
        btnScan.setOnClickListener(v -> capturarEAnalisar());

        Button btnAuto = new Button(this);
        btnAuto.setText("AUTO: OFF");
        btnAuto.setTextSize(11);
        btnAuto.setOnClickListener(v -> {
            escaneandoAuto = !escaneandoAuto;
            btnAuto.setText(escaneandoAuto ? "AUTO: ON" : "AUTO: OFF");
            if (escaneandoAuto) loopAuto();
        });

        Button btnFechar = new Button(this);
        btnFechar.setText("X");
        btnFechar.setTextSize(11);
        btnFechar.setOnClickListener(v -> stopSelf());

        botoes.addView(btnScan);
        botoes.addView(btnAuto);
        botoes.addView(btnFechar);
        painel.addView(botoes);

        rootView.addView(painel, new LinearLayout.LayoutParams(520, LinearLayout.LayoutParams.WRAP_CONTENT));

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
        params.x = 100;
        params.y = 300;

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
        String ultima = "NEUTRA";
        StringBuilder seq = new StringBuilder();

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
                verdes++; seq.append("V ");
                if (i == 4) ultima = "ALTA";
            } else if (pxR > pxV && pxR > 10) {
                vermelhas++; seq.append("R ");
                if (i == 4) ultima = "BAIXA";
            } else {
                seq.append("- ");
            }
        }

        txtDetalhes.setText("Velas: " + seq.toString());
        if (verdes >= 3 && ultima.equals("ALTA")) {
            txtResultado.setText("CIMA (CALL) ▲");
            txtResultado.setTextColor(Color.parseColor("#00E676"));
        } else if (vermelhas >= 3 && ultima.equals("BAIXA")) {
            txtResultado.setText("BAIXO (PUT) ▼");
            txtResultado.setTextColor(Color.parseColor("#FF5252"));
        } else {
            txtResultado.setText("AGUARDANDO...");
            txtResultado.setTextColor(Color.YELLOW);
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

