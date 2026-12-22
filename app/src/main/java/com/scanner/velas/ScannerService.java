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
    private TextView txtPrincipal, txtSub, txtTrend, txtLastCandle, txtPattern, txtQuality;
    private ProgressBar barraForca;
    private MediaProjection mediaProjection;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private int screenWidth, screenHeight, screenDensity;
    private Handler handler = new Handler(Looper.getMainLooper());
    private boolean escaneandoAuto = true;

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
                    loopAuto();
                }
            }
        }
        return START_NOT_STICKY;
    }

    private void criarNotificacao() {
        NotificationChannel channel = new NotificationChannel("scanner_ch", "Scanner Ativo", NotificationManager.IMPORTANCE_LOW);
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
        Notification notification = new Notification.Builder(this, "scanner_ch")
                .setContentTitle("Scanner Turbo M1 Ativo")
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

        LinearLayout painel = new LinearLayout(this);
        painel.setOrientation(LinearLayout.VERTICAL);
        painel.setBackground(criarCard("#F211161D", "#263238", 24));
        painel.setPadding(22, 18, 22, 18);

        LinearLayout topo = new LinearLayout(this);
        topo.setOrientation(LinearLayout.HORIZONTAL);
        TextView marca = new TextView(this);
        marca.setText("TURBO SCANNER + EMA9 (M1)");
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
        txtPrincipal.setText("LENDO GRÁFICO...");
        txtPrincipal.setTextColor(Color.parseColor("#00E5FF"));
        txtPrincipal.setTextSize(22);
        txtPrincipal.setTypeface(null, Typeface.BOLD);
        txtPrincipal.setGravity(Gravity.CENTER);

        txtSub = new TextView(this);
        txtSub.setText("Buscando gatilho rápido M1...");
        txtSub.setTextColor(Color.parseColor("#90A4AE"));
        txtSub.setTextSize(11);
        txtSub.setGravity(Gravity.CENTER);

        visorBox.addView(txtPrincipal);
        visorBox.addView(txtSub);
        painel.addView(visorBox);

        TextView lblForca = new TextView(this);
        lblForca.setText("Probabilidade do Gatilho");
        lblForca.setTextColor(Color.parseColor("#90A4AE"));
        lblForca.setTextSize(10);
        painel.addView(lblForca);

        barraForca = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        barraForca.setMax(100);
        barraForca.setProgress(0);
        painel.addView(barraForca);

        LinearLayout linha1 = new LinearLayout(this);
        linha1.setOrientation(LinearLayout.HORIZONTAL);
        txtTrend = criarBoxInfo(linha1, "Fluxo: --");
        txtLastCandle = criarBoxInfo(linha1, "EMA 9: --");
        painel.addView(linha1);

        LinearLayout linha2 = new LinearLayout(this);
        linha2.setOrientation(LinearLayout.HORIZONTAL);
        txtPattern = criarBoxInfo(linha2, "Gatilho: --");
        txtQuality = criarBoxInfo(linha2, "Força: 0%");
        painel.addView(linha2);

        Button btnPausar = new Button(this);
        btnPausar.setText("SCAN RÁPIDO: ATIVO");
        btnPausar.setTextColor(Color.BLACK);
        btnPausar.setTextSize(11);
        btnPausar.setTypeface(null, Typeface.BOLD);
        btnPausar.setBackground(criarCard("#00E676", "#00C853", 14));
        LinearLayout.LayoutParams btnParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 80);
        btnParams.setMargins(0, 12, 0, 0);
        btnPausar.setLayoutParams(btnParams);
        btnPausar.setOnClickListener(v -> {
            escaneandoAuto = !escaneandoAuto;
            btnPausar.setText(escaneandoAuto ? "SCAN RÁPIDO: ATIVO" : "SCAN RÁPIDO: PAUSADO");
            btnPausar.setBackground(criarCard(escaneandoAuto ? "#00E676" : "#37474F", "#263238", 14));
            btnPausar.setTextColor(escaneandoAuto ? Color.BLACK : Color.WHITE);
            if (escaneandoAuto) loopAuto();
        });
        painel.addView(btnPausar);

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
        params.x = 60;
        params.y = 140;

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

    private void loopAuto() {
        if (!escaneandoAuto) return;
        capturarEAnalisar();
        handler.postDelayed(this::loopAuto, 900);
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

            // Foca na área direita/central onde estão as velas atuais
            int x = (int) (screenWidth * 0.20);
            int y = (int) (screenHeight * 0.25);
            int w = (int) (screenWidth * 0.65);
            int h = (int) (screenHeight * 0.45);

            if (w > 40 && h > 40) {
                Bitmap recorte = Bitmap.createBitmap(fullBitmap, x, y, w, h);
                analisarGatilhoRapido(recorte);
                recorte.recycle();
            }
            fullBitmap.recycle();
        } finally {
            image.close();
        }
    }

    private void analisarGatilhoRapido(Bitmap area) {
        int largura = area.getWidth();
        int altura = area.getHeight();
        int colunas = 8; // Leitura rápida das últimas 6 a 8 velas
        int fatia = largura / colunas;

        int verdes = 0, vermelhas = 0;
        int yInicio = 0, cInicio = 0, yFim = 0, cFim = 0;
        int yVelaAtual = 0, cVelaAtual = 0;
        int yEmaAtual = 0, cEmaAtual = 0;
        int[] dir = new int[colunas];

        for (int i = 0; i < colunas; i++) {
            int pxV = 0, pxR = 0;
            for (int x = i * fatia + 2; x < (i + 1) * fatia - 2; x += 2) {
                for (int y = 4; y < altura - 4; y += 2) {
                    int p = area.getPixel(x, y);
                    int r = Color.red(p), g = Color.green(p), b = Color.blue(p);

                    // Vela Verde (Alta)
                    if (g > r + 35 && g > b + 35) {
                        pxV++;
                        if (i < 4) { yInicio += y; cInicio++; }
                        if (i >= 4) { yFim += y; cFim++; }
                        if (i >= 6) { yVelaAtual += y; cVelaAtual++; }
                    }
                    // Vela Vermelha (Baixa)
                    else if (r > g + 35 && r > b + 35) {
                        pxR++;
                        if (i < 4) { yInicio += y; cInicio++; }
                        if (i >= 4) { yFim += y; cFim++; }
                        if (i >= 6) { yVelaAtual += y; cVelaAtual++; }
                    }
                    // Indicador EMA 9 (Linha Amarela ou Azul/Ciano)
                    else if (i >= 5 && ((r > 180 && g > 170 && b < 110) || (b > 180 && g > 130 && r < 110))) {
                        yEmaAtual += y;
                        cEmaAtual++;
                    }
                }
            }

            if (pxV > pxR && pxV > 8) {
                dir[i] = 1;
                if (i >= 2) verdes++;
            } else if (pxR > pxV && pxR > 8) {
                dir[i] = -1;
                if (i >= 2) vermelhas++;
            }
        }

        boolean subindo = (cInicio > 0 && cFim > 0) && ((yFim / cFim) < (yInicio / cInicio) - 5);
        boolean caindo = (cInicio > 0 && cFim > 0) && ((yFim / cFim) > (yInicio / cInicio) + 5);

        // Confluência com EMA 9 (menor Y = mais alto na tela)
        boolean emaAcimaPreco = false, emaAbaixoPreco = false;
        if (cEmaAtual > 3 && cVelaAtual > 3) {
            int mediaVela = yVelaAtual / cVelaAtual;
            int mediaEma = yEmaAtual / cEmaAtual;
            if (mediaVela < mediaEma - 4) emaAbaixoPreco = true; // Preço acima da EMA -> CALL
            if (mediaVela > mediaEma + 4) emaAcimaPreco = true;  // Preço abaixo da EMA -> PUT
        }

        int ultima = dir[7];
        int penultima = dir[6];

        // Cálculo rápido de pontuação para CALL
        if (verdes >= 3 && (ultima == 1 || penultima == 1)) {
            int score = 68 + (verdes * 4);
            if (subindo) score += 6;
            if (emaAbaixoPreco) score += 10;
            if (score > 96) score = 96;

            barraForca.setProgress(score);
            visorBox.setBackground(criarCard("#0D2B1D", "#00E676", 16));
            txtPrincipal.setText("▲ CALL (" + score + "%)");
            txtPrincipal.setTextColor(Color.parseColor("#00E676"));
            txtSub.setText("Entrada M1 • Compra Confirmada");
            txtTrend.setText("Fluxo: Alta (" + verdes + "/6)");
            txtLastCandle.setText(emaAbaixoPreco ? "EMA 9: Confirmada" : "EMA 9: Tendência");
            txtPattern.setText(penultima == -1 ? "Gatilho: Pullback" : "Gatilho: Impulso");
            txtQuality.setText("Força: " + score + "%");
        }
        // Cálculo rápido de pontuação para PUT
        else if (vermelhas >= 3 && (ultima == -1 || penultima == -1)) {
            int score = 68 + (vermelhas * 4);
            if (caindo) score += 6;
            if (emaAcimaPreco) score += 10;
            if (score > 96) score = 96;

            barraForca.setProgress(score);
            visorBox.setBackground(criarCard("#2B1115", "#FF5252", 16));
            txtPrincipal.setText("▼ PUT (" + score + "%)");
            txtPrincipal.setTextColor(Color.parseColor("#FF5252"));
            txtSub.setText("Entrada M1 • Venda Confirmada");
            txtTrend.setText("Fluxo: Baixa (" + vermelhas + "/6)");
            txtLastCandle.setText(emaAcimaPreco ? "EMA 9: Confirmada" : "EMA 9: Tendência");
            txtPattern.setText(penultima == 1 ? "Gatilho: Pullback" : "Gatilho: Impulso");
            txtQuality.setText("Força: " + score + "%");
        }
        // Aguardando
        else {
            int parcial = Math.max(verdes, vermelhas) * 14;
            barraForca.setProgress(parcial);
            visorBox.setBackground(criarCard("#1A232E", "#FFD600", 16));
            txtPrincipal.setText("AGUARDANDO (" + parcial + "%)");
            txtPrincipal.setTextColor(Color.parseColor("#FFD600"));
            txtSub.setText("Sem direção clara nas últimas velas");
            txtTrend.setText("Fluxo: Lateral");
            txtLastCandle.setText(cEmaAtual > 3 ? "EMA 9: Detectada" : "EMA 9: Sem linha");
            txtPattern.setText("Gatilho: Filtrando");
            txtQuality.setText("Força: " + parcial + "%");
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
