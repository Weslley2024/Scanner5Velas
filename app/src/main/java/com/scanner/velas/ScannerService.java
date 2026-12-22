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
    private TextView txtPrincipal, txtSub, txtTrend, txtLastCandle, txtPattern, txtQuality, txtPlacar;
    private Button btnAuto;
    private ProgressBar barraForca;
    private MediaProjection mediaProjection;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private int screenWidth, screenHeight, screenDensity;
    private Handler handler = new Handler(Looper.getMainLooper());

    private boolean escaneandoAuto = false;
    private boolean sinalTravado = false;
    private int segundosRestantes = 0;
    private int wins = 0;
    private int losses = 0;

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
                    iniciarRelogioTrava();
                }
            }
        }
        return START_NOT_STICKY;
    }

    private void criarNotificacao() {
        NotificationChannel channel = new NotificationChannel("scanner_ch", "Scanner Ativo", NotificationManager.IMPORTANCE_LOW);
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
        Notification notification = new Notification.Builder(this, "scanner_ch")
                .setContentTitle("Scanner Pro M1 Ativo")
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
        painel.setBackground(criarCard("#F511161D", "#263238", 24));
        painel.setPadding(20, 16, 20, 16);

        // Cabeçalho
        LinearLayout topo = new LinearLayout(this);
        topo.setOrientation(LinearLayout.HORIZONTAL);
        TextView marca = new TextView(this);
        marca.setText("SCANNER PRO • TRAVA DE SINAL");
        marca.setTextColor(Color.parseColor("#00E676"));
        marca.setTextSize(10);
        marca.setTypeface(null, Typeface.BOLD);
        marca.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView btnFechar = new TextView(this);
        btnFechar.setText(" ✕ ");
        btnFechar.setTextColor(Color.GRAY);
        btnFechar.setTextSize(14);
        btnFechar.setOnClickListener(v -> stopSelf());
        topo.addView(marca);
        topo.addView(btnFechar);
        painel.addView(topo);

        // Painel de Placar WIN / LOSS
        LinearLayout boxPlacar = new LinearLayout(this);
        boxPlacar.setOrientation(LinearLayout.HORIZONTAL);
        boxPlacar.setGravity(Gravity.CENTER_VERTICAL);
        boxPlacar.setBackground(criarCard("#1A232E", "#2E3B4E", 12));
        boxPlacar.setPadding(12, 8, 12, 8);
        LinearLayout.LayoutParams placarParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        placarParams.setMargins(0, 8, 0, 8);
        boxPlacar.setLayoutParams(placarParams);

        txtPlacar = new TextView(this);
        txtPlacar.setText("WIN: 0 | LOSS: 0 (0%)");
        txtPlacar.setTextColor(Color.WHITE);
        txtPlacar.setTextSize(11);
        txtPlacar.setTypeface(null, Typeface.BOLD);
        txtPlacar.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Button btnWin = new Button(this);
        btnWin.setText("+WIN");
        btnWin.setTextSize(9);
        btnWin.setTextColor(Color.BLACK);
        btnWin.setBackground(criarCard("#00E676", "#00C853", 8));
        btnWin.setOnClickListener(v -> { wins++; atualizarPlacar(); });

        Button btnLoss = new Button(this);
        btnLoss.setText("+LOSS");
        btnLoss.setTextSize(9);
        btnLoss.setTextColor(Color.WHITE);
        btnLoss.setBackground(criarCard("#FF5252", "#D50000", 8));
        LinearLayout.LayoutParams lossLp = new LinearLayout.LayoutParams(110, 62);
        lossLp.setMargins(6, 0, 0, 0);
        btnLoss.setLayoutParams(lossLp);
        btnLoss.setOnClickListener(v -> { losses++; atualizarPlacar(); });

        boxPlacar.addView(txtPlacar);
        boxPlacar.addView(btnWin, new LinearLayout.LayoutParams(105, 62));
        boxPlacar.addView(btnLoss);
        painel.addView(boxPlacar);

        // Visor Principal Travado
        visorBox = new LinearLayout(this);
        visorBox.setOrientation(LinearLayout.VERTICAL);
        visorBox.setGravity(Gravity.CENTER);
        visorBox.setBackground(criarCard("#1A232E", "#2E3B4E", 16));
        visorBox.setPadding(14, 14, 14, 14);

        txtPrincipal = new TextView(this);
        txtPrincipal.setText("PRONTO PARA ANALISAR");
        txtPrincipal.setTextColor(Color.WHITE);
        txtPrincipal.setTextSize(18);
        txtPrincipal.setTypeface(null, Typeface.BOLD);
        txtPrincipal.setGravity(Gravity.CENTER);

        txtSub = new TextView(this);
        txtSub.setText("Toque em Analisar Agora ou ligue o Auto");
        txtSub.setTextColor(Color.parseColor("#90A4AE"));
        txtSub.setTextSize(11);
        txtSub.setGravity(Gravity.CENTER);

        visorBox.addView(txtPrincipal);
        visorBox.addView(txtSub);
        painel.addView(visorBox);

        barraForca = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        barraForca.setMax(100);
        barraForca.setProgress(0);
        painel.addView(barraForca);

        // Grade de Diagnóstico
        LinearLayout linha1 = new LinearLayout(this);
        linha1.setOrientation(LinearLayout.HORIZONTAL);
        txtTrend = criarBoxInfo(linha1, "Veredito: --");
        txtLastCandle = criarBoxInfo(linha1, "EMA 9: --");
        painel.addView(linha1);

        LinearLayout linha2 = new LinearLayout(this);
        linha2.setOrientation(LinearLayout.HORIZONTAL);
        txtPattern = criarBoxInfo(linha2, "Vela Atual: --");
        txtQuality = criarBoxInfo(linha2, "Segurança: 0%");
        painel.addView(linha2);

        // Botões ANALISAR AGORA e AUTOMÁTICO
        LinearLayout botoes = new LinearLayout(this);
        botoes.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams btnRowParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        btnRowParams.setMargins(0, 10, 0, 0);
        botoes.setLayoutParams(btnRowParams);

        Button btnAnalisar = new Button(this);
        btnAnalisar.setText("ANALISAR AGORA");
        btnAnalisar.setTextColor(Color.BLACK);
        btnAnalisar.setTextSize(10);
        btnAnalisar.setTypeface(null, Typeface.BOLD);
        btnAnalisar.setBackground(criarCard("#00E5FF", "#00B8D4", 14));
        btnAnalisar.setLayoutParams(new LinearLayout.LayoutParams(0, 82, 1.3f));
        btnAnalisar.setOnClickListener(v -> {
            sinalTravado = false; // Destrava para leitura imediata sob demanda
            capturarEAnalisar(true);
        });

        btnAuto = new Button(this);
        btnAuto.setText("AUTO: OFF");
        btnAuto.setTextColor(Color.WHITE);
        btnAuto.setTextSize(10);
        btnAuto.setTypeface(null, Typeface.BOLD);
        btnAuto.setBackground(criarCard("#263238", "#37474F", 14));
        LinearLayout.LayoutParams autoParams = new LinearLayout.LayoutParams(0, 82, 1f);
        autoParams.setMargins(8, 0, 0, 0);
        btnAuto.setLayoutParams(autoParams);
        btnAuto.setOnClickListener(v -> {
            escaneandoAuto = !escaneandoAuto;
            btnAuto.setText(escaneandoAuto ? "AUTO: ON" : "AUTO: OFF");
            btnAuto.setBackground(criarCard(escaneandoAuto ? "#00E676" : "#263238", "#37474F", 14));
            btnAuto.setTextColor(escaneandoAuto ? Color.BLACK : Color.WHITE);
            if (escaneandoAuto) loopAuto();
        });

        botoes.addView(btnAnalisar);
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
        params.x = 50;
        params.y = 120;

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

    private void atualizarPlacar() {
        int total = wins + losses;
        int taxa = total > 0 ? (wins * 100) / total : 0;
        txtPlacar.setText("WIN: " + wins + " | LOSS: " + losses + " (" + taxa + "%)");
    }

    private TextView criarBoxInfo(LinearLayout pai, String textoInicial) {
        TextView tv = new TextView(this);
        tv.setText(textoInicial);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(10);
        tv.setBackground(criarCard("#1A232E", "#263238", 10));
        tv.setPadding(10, 8, 10, 8);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(4, 6, 4, 0);
        tv.setLayoutParams(lp);
        pai.addView(tv);
        return tv;
    }

    private void iniciarRelogioTrava() {
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (sinalTravado && segundosRestantes > 0) {
                    segundosRestantes--;
                    txtSub.setText("Sinal travado por " + segundosRestantes + "s (Não repinta)");
                    if (segundosRestantes == 0) {
                        sinalTravado = false;
                        txtSub.setText("Ciclo concluído • Pronto para próxima vela");
                    }
                }
                handler.postDelayed(this, 1000);
            }
        }, 1000);
    }

    private void loopAuto() {
        if (!escaneandoAuto) return;
        if (!sinalTravado) {
            capturarEAnalisar(false);
        }
        handler.postDelayed(this::loopAuto, 1200);
    }

    private void capturarEAnalisar(boolean leituraManual) {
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

            int x = (int) (screenWidth * 0.18);
            int y = (int) (screenHeight * 0.25);
            int w = (int) (screenWidth * 0.68);
            int h = (int) (screenHeight * 0.45);

            if (w > 40 && h > 40) {
                Bitmap recorte = Bitmap.createBitmap(fullBitmap, x, y, w, h);
                avaliarEntradaSegura(recorte, leituraManual);
                recorte.recycle();
            }
            fullBitmap.recycle();
        } finally {
            image.close();
        }
    }

    private void avaliarEntradaSegura(Bitmap area, boolean leituraManual) {
        int largura = area.getWidth();
        int altura = area.getHeight();
        int colunas = 8;
        int fatia = largura / colunas;

        int verdes = 0, vermelhas = 0;
        int yInicio = 0, cInicio = 0, yFim = 0, cFim = 0;
        int yVelaAtual = 0, cVelaAtual = 0;
        int yEmaAtual = 0, cEmaAtual = 0;
        int corpoVelaAtual = 0;
        int[] dir = new int[colunas];

        for (int i = 0; i < colunas; i++) {
            int pxV = 0, pxR = 0;
            for (int x = i * fatia + 2; x < (i + 1) * fatia - 2; x += 2) {
                for (int y = 4; y < altura - 4; y += 2) {
                    int p = area.getPixel(x, y);
                    int r = Color.red(p), g = Color.green(p), b = Color.blue(p);

                    if (g > r + 35 && g > b + 35) {
                        pxV++;
                        if (i < 4) { yInicio += y; cInicio++; }
                        if (i >= 4) { yFim += y; cFim++; }
                        if (i >= 6) { yVelaAtual += y; cVelaAtual++; }
                    } else if (r > g + 35 && r > b + 35) {
                        pxR++;
                        if (i < 4) { yInicio += y; cInicio++; }
                        if (i >= 4) { yFim += y; cFim++; }
                        if (i >= 6) { yVelaAtual += y; cVelaAtual++; }
                    } else if (i >= 5 && ((r > 180 && g > 170 && b < 110) || (b > 180 && g > 130 && r < 110))) {
                        yEmaAtual += y;
                        cEmaAtual++;
                    }
                }
            }

            if (i == 7) corpoVelaAtual = Math.max(pxV, pxR);

            if (pxV > pxR && pxV > 10) {
                dir[i] = 1;
                if (i >= 2) verdes++;
            } else if (pxR > pxV && pxR > 10) {
                dir[i] = -1;
                if (i >= 2) vermelhas++;
            }
        }

        boolean subindo = (cInicio > 0 && cFim > 0) && ((yFim / cFim) < (yInicio / cInicio) - 6);
        boolean caindo = (cInicio > 0 && cFim > 0) && ((yFim / cFim) > (yInicio / cInicio) + 6);

        boolean emaAbaixoPreco = false, emaAcimaPreco = false;
        if (cEmaAtual > 3 && cVelaAtual > 3) {
            int mediaVela = yVelaAtual / cVelaAtual;
            int mediaEma = yEmaAtual / cEmaAtual;
            if (mediaVela < mediaEma - 5) emaAbaixoPreco = true;
            if (mediaVela > mediaEma + 5) emaAcimaPreco = true;
        }

        int ultima = dir[7];
        boolean velaComForca = corpoVelaAtual > 18; // Evita entrar em Doji / vela indecisa

        // Critério rigoroso de CALL
        if (verdes >= 4 && ultima == 1 && subindo && velaComForca) {
            int score = 78 + (verdes * 2);
            if (emaAbaixoPreco) score += 8;
            if (score > 95) score = 95;

            sinalTravado = true;
            segundosRestantes = 60;
            barraForca.setProgress(score);
            visorBox.setBackground(criarCard("#0D2B1D", "#00E676", 16));
            txtPrincipal.setText("▲ ENTRAR CALL (" + score + "%)");
            txtPrincipal.setTextColor(Color.parseColor("#00E676"));
            txtSub.setText("Sinal travado por 60s (Não repinta)");
            txtTrend.setText("Veredito: VALE ENTRAR");
            txtLastCandle.setText(emaAbaixoPreco ? "EMA 9: A Favor" : "EMA 9: Tendência");
            txtPattern.setText("Vela Atual: Força Alta");
            txtQuality.setText("Segurança: " + score + "%");
        }
        // Critério rigoroso de PUT
        else if (vermelhas >= 4 && ultima == -1 && caindo && velaComForca) {
            int score = 78 + (vermelhas * 2);
            if (emaAcimaPreco) score += 8;
            if (score > 95) score = 95;

            sinalTravado = true;
            segundosRestantes = 60;
            barraForca.setProgress(score);
            visorBox.setBackground(criarCard("#2B1115", "#FF5252", 16));
            txtPrincipal.setText("▼ ENTRAR PUT (" + score + "%)");
            txtPrincipal.setTextColor(Color.parseColor("#FF5252"));
            txtSub.setText("Sinal travado por 60s (Não repinta)");
            txtTrend.setText("Veredito: VALE ENTRAR");
            txtLastCandle.setText(emaAcimaPreco ? "EMA 9: A Favor" : "EMA 9: Tendência");
            txtPattern.setText("Vela Atual: Força Baixa");
            txtQuality.setText("Segurança: " + score + "%");
        }
        // Vela ruim / indecisa / lateral
        else {
            int parcial = Math.max(verdes, vermelhas) * 11;
            barraForca.setProgress(parcial);
            visorBox.setBackground(criarCard("#1A232E", "#FFD600", 16));
            txtPrincipal.setText("NÃO ENTRAR (" + parcial + "%)");
            txtPrincipal.setTextColor(Color.parseColor("#FFD600"));
            txtSub.setText(leituraManual ? "Vela atual sem segurança • Aguarde" : "Modo Auto filtrando mercado...");
            txtTrend.setText("Veredito: ARRISCADO");
            txtLastCandle.setText(cEmaAtual > 3 ? "EMA 9: Detectada" : "EMA 9: Sem linha");
            txtPattern.setText(velaComForca ? "Vela: Sem direção" : "Vela: Indecisa/Doji");
            txtQuality.setText("Segurança: " + parcial + "%");
        }
    }

        @Override
    public void onDestroy() {
        escaneandoAuto = false;
        sinalTravado = false;
        if (rootView != null && windowManager != null) windowManager.removeView(rootView);
        if (virtualDisplay != null) virtualDisplay.release();
        if (mediaProjection != null) mediaProjection.stop();
        super.onDestroy();
    }
}

