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
import android.util.SparseIntArray;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Calendar;

public class ScannerService extends Service {
    private WindowManager windowManager;
    private LinearLayout rootView, visorBox;
    private TextView txtPrincipal, txtSub, txtDiag1, txtDiag2, txtPlacar;
    private Button btnAuto, btn10s, btnM1, btnM5;
    private ProgressBar barraForca;
    private MediaProjection mediaProjection;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private int screenWidth, screenHeight, screenDensity;
    private Handler handler = new Handler(Looper.getMainLooper());

    private boolean escaneandoAuto = false;
    private boolean sinalTravado = false;
    private int segundosRestantes = 0;
    private int tempoTravaAtual = 60;
    private String modoTempo = "M1";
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
                .setContentTitle("Scanner Velas Pro • Tendência & S/R")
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
        painel.setBackground(criarCard("#F511161D", "#263238", 22));
        painel.setPadding(18, 14, 18, 14);

        LinearLayout topo = new LinearLayout(this);
        topo.setOrientation(LinearLayout.HORIZONTAL);
        TextView marca = new TextView(this);
        marca.setText("SCANNER PRO • TENDÊNCIA & S/R");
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

        LinearLayout boxPlacar = new LinearLayout(this);
        boxPlacar.setOrientation(LinearLayout.HORIZONTAL);
        boxPlacar.setGravity(Gravity.CENTER_VERTICAL);
        boxPlacar.setBackground(criarCard("#1A232E", "#2E3B4E", 10));
        boxPlacar.setPadding(10, 6, 10, 6);
        LinearLayout.LayoutParams placarParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        placarParams.setMargins(0, 6, 0, 6);
        boxPlacar.setLayoutParams(placarParams);

        txtPlacar = new TextView(this);
        txtPlacar.setText("W: 0 | L: 0 (0%)");
        txtPlacar.setTextColor(Color.WHITE);
        txtPlacar.setTextSize(11);
        txtPlacar.setTypeface(null, Typeface.BOLD);
        txtPlacar.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Button btnWin = criarBotaoMini("+W", "#00E676", Color.BLACK);
        btnWin.setOnClickListener(v -> { wins++; atualizarPlacar(); });

        Button btnLoss = criarBotaoMini("+L", "#FF5252", Color.WHITE);
        btnLoss.setOnClickListener(v -> { losses++; atualizarPlacar(); });

        Button btnReset = criarBotaoMini("↺", "#455A64", Color.WHITE);
        btnReset.setOnClickListener(v -> { wins = 0; losses = 0; atualizarPlacar(); });

        boxPlacar.addView(txtPlacar);
        boxPlacar.addView(btnWin, new LinearLayout.LayoutParams(82, 58));
        LinearLayout.LayoutParams lpMini = new LinearLayout.LayoutParams(82, 58);
        lpMini.setMargins(6, 0, 0, 0);
        boxPlacar.addView(btnLoss, lpMini);
        LinearLayout.LayoutParams lpReset = new LinearLayout.LayoutParams(72, 58);
        lpReset.setMargins(6, 0, 0, 0);
        boxPlacar.addView(btnReset, lpReset);
        painel.addView(boxPlacar);

        LinearLayout boxTempo = new LinearLayout(this);
        boxTempo.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams tempoRowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tempoRowLp.setMargins(0, 0, 0, 8);
        boxTempo.setLayoutParams(tempoRowLp);

        btn10s = criarBotaoTempo("10 SEG", false);
        btnM1 = criarBotaoTempo("M1 (1m)", true);
        btnM5 = criarBotaoTempo("M5 (5m)", false);

        btn10s.setOnClickListener(v -> selecionarTempo("10s", 10));
        btnM1.setOnClickListener(v -> selecionarTempo("M1", 60));
        btnM5.setOnClickListener(v -> selecionarTempo("M5", 300));

        LinearLayout.LayoutParams lpT1 = new LinearLayout.LayoutParams(0, 62, 1f);
        LinearLayout.LayoutParams lpT2 = new LinearLayout.LayoutParams(0, 62, 1f);
        lpT2.setMargins(6, 0, 6, 0);
        LinearLayout.LayoutParams lpT3 = new LinearLayout.LayoutParams(0, 62, 1f);

        boxTempo.addView(btn10s, lpT1);
        boxTempo.addView(btnM1, lpT2);
        boxTempo.addView(btnM5, lpT3);
        painel.addView(boxTempo);

        visorBox = new LinearLayout(this);
        visorBox.setOrientation(LinearLayout.VERTICAL);
        visorBox.setGravity(Gravity.CENTER);
        visorBox.setBackground(criarCard("#1A232E", "#2E3B4E", 14));
        visorBox.setPadding(12, 12, 12, 12);

        txtPrincipal = new TextView(this);
        txtPrincipal.setText("PRONTO (" + modoTempo + ")");
        txtPrincipal.setTextColor(Color.WHITE);
        txtPrincipal.setTextSize(16);
        txtPrincipal.setTypeface(null, Typeface.BOLD);
        txtPrincipal.setGravity(Gravity.CENTER);

        txtSub = new TextView(this);
        txtSub.setText("Sincronizado com relógio • Ligue o Auto");
        txtSub.setTextColor(Color.parseColor("#90A4AE"));
        txtSub.setTextSize(10);
        txtSub.setGravity(Gravity.CENTER);

        visorBox.addView(txtPrincipal);
        visorBox.addView(txtSub);
        painel.addView(visorBox);

        barraForca = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        barraForca.setMax(100);
        barraForca.setProgress(0);
        painel.addView(barraForca);

        LinearLayout linhaDiag = new LinearLayout(this);
        linhaDiag.setOrientation(LinearLayout.HORIZONTAL);
        txtDiag1 = criarBoxInfo(linhaDiag, "Tendência: --");
        txtDiag2 = criarBoxInfo(linhaDiag, "Zona: --");
        painel.addView(linhaDiag);

        LinearLayout botoes = new LinearLayout(this);
        botoes.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams btnRowParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        btnRowParams.setMargins(0, 8, 0, 0);
        botoes.setLayoutParams(btnRowParams);

        Button btnAnalisar = new Button(this);
        btnAnalisar.setText("ANALISAR");
        btnAnalisar.setTextColor(Color.BLACK);
        btnAnalisar.setTextSize(11);
        btnAnalisar.setPadding(4, 0, 4, 0);
        btnAnalisar.setTypeface(null, Typeface.BOLD);
        btnAnalisar.setBackground(criarCard("#00E5FF", "#00B8D4", 12));
        btnAnalisar.setLayoutParams(new LinearLayout.LayoutParams(0, 78, 1f));
        btnAnalisar.setOnClickListener(v -> {
            sinalTravado = false;
            capturarEAnalisar(true);
        });

        btnAuto = new Button(this);
        btnAuto.setText("AUTO: OFF");
        btnAuto.setTextColor(Color.WHITE);
        btnAuto.setTextSize(11);
        btnAuto.setPadding(4, 0, 4, 0);
        btnAuto.setTypeface(null, Typeface.BOLD);
        btnAuto.setBackground(criarCard("#263238", "#37474F", 12));
        LinearLayout.LayoutParams autoParams = new LinearLayout.LayoutParams(0, 78, 1f);
        autoParams.setMargins(8, 0, 0, 0);
        btnAuto.setLayoutParams(autoParams);
        btnAuto.setOnClickListener(v -> {
            escaneandoAuto = !escaneandoAuto;
            btnAuto.setText(escaneandoAuto ? "AUTO: ON" : "AUTO: OFF");
            btnAuto.setBackground(criarCard(escaneandoAuto ? "#00E676" : "#263238", "#37474F", 12));
            btnAuto.setTextColor(escaneandoAuto ? Color.BLACK : Color.WHITE);
            if (escaneandoAuto) loopAuto();
        });

        botoes.addView(btnAnalisar);
        botoes.addView(btnAuto);
        painel.addView(botoes);

        rootView.addView(painel, new LinearLayout.LayoutParams(560, LinearLayout.LayoutParams.WRAP_CONTENT));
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
        params.x = 40;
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

    private Button criarBotaoMini(String texto, String corBg, int corTxt) {
        Button b = new Button(this);
        b.setText(texto);
        b.setTextSize(10);
        b.setPadding(0, 0, 0, 0);
        b.setTextColor(corTxt);
        b.setTypeface(null, Typeface.BOLD);
        b.setBackground(criarCard(corBg, corBg, 8));
        return b;
    }

    private Button criarBotaoTempo(String texto, boolean ativo) {
        Button b = new Button(this);
        b.setText(texto);
        b.setTextSize(10);
        b.setPadding(0, 0, 0, 0);
        b.setTypeface(null, Typeface.BOLD);
        b.setTextColor(ativo ? Color.BLACK : Color.WHITE);
        b.setBackground(criarCard(ativo ? "#00E676" : "#1A232E", "#2E3B4E", 8));
        return b;
    }

    private void selecionarTempo(String modo, int segundosTrava) {
        modoTempo = modo;
        tempoTravaAtual = segundosTrava;
        sinalTravado = false;

        btn10s.setBackground(criarCard(modo.equals("10s") ? "#00E676" : "#1A232E", "#2E3B4E", 8));
        btn10s.setTextColor(modo.equals("10s") ? Color.BLACK : Color.WHITE);

        btnM1.setBackground(criarCard(modo.equals("M1") ? "#00E676" : "#1A232E", "#2E3B4E", 8));
        btnM1.setTextColor(modo.equals("M1") ? Color.BLACK : Color.WHITE);

        btnM5.setBackground(criarCard(modo.equals("M5") ? "#00E676" : "#1A232E", "#2E3B4E", 8));
        btnM5.setTextColor(modo.equals("M5") ? Color.BLACK : Color.WHITE);

        txtPrincipal.setText("MODO " + modoTempo + " ATIVO");
        txtPrincipal.setTextColor(Color.WHITE);
        txtSub.setText("Aguardando janela da vela em " + modoTempo);
    }

    private void atualizarPlacar() {
        int total = wins + losses;
        int taxa = total > 0 ? (wins * 100) / total : 0;
        txtPlacar.setText("W: " + wins + " | L: " + losses + " (" + taxa + "%)");
    }

    private TextView criarBoxInfo(LinearLayout pai, String textoInicial) {
        TextView tv = new TextView(this);
        tv.setText(textoInicial);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(10);
        tv.setBackground(criarCard("#1A232E", "#263238", 10));
        tv.setPadding(10, 6, 10, 6);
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
                    txtSub.setText("Operação ativa (" + modoTempo + ") • " + segundosRestantes + "s");
                    if (segundosRestantes == 0) {
                        sinalTravado = false;
                        txtSub.setText("Vela encerrada • Buscando próximo gatilho");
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
        handler.postDelayed(this::loopAuto, 500);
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

            int x = (int) (screenWidth * 0.20);
            int y = (int) (screenHeight * 0.22);
            int w = (int) (screenWidth * 0.65);
            int h = (int) (screenHeight * 0.48);

            if (w > 40 && h > 40) {
                Bitmap recorte = Bitmap.createBitmap(fullBitmap, x, y, w, h);
                analisarTendenciaESuporteResistencia(recorte, leituraManual);
                recorte.recycle();
            }
            fullBitmap.recycle();
        } finally {
            image.close();
        }
    }

    private void analisarTendenciaESuporteResistencia(Bitmap area, boolean leituraManual) {
        int largura = area.getWidth();
        int altura = area.getHeight();
        int colunas = 12;
        int fatia = largura / colunas;

        SparseIntArray dir = new SparseIntArray();
        SparseIntArray centroY = new SparseIntArray();
        SparseIntArray topoY = new SparseIntArray();
        SparseIntArray fundoY = new SparseIntArray();

        int resistenciaGlobalY = altura;
        int suporteGlobalY = 0;

        for (int i = 0; i < colunas; i++) {
            int pxV = 0, pxR = 0;
            int somaY = 0, totalPx = 0;
            int minY = altura, maxY = 0;

            for (int x = i * fatia + 2; x < (i + 1) * fatia - 2; x += 2) {
                for (int y = 4; y < altura - 4; y += 2) {
                    int p = area.getPixel(x, y);
                    int r = Color.red(p), g = Color.green(p), b = Color.blue(p);

                    boolean isVerde = (g > r + 35 && g > b + 35);
                    boolean isVermelho = (r > g + 35 && r > b + 35);

                    if (isVerde || isVermelho) {
                        if (isVerde) pxV++; else pxR++;
                        somaY += y;
                        totalPx++;
                        if (y < minY) minY = y;
                        if (y > maxY) maxY = y;
                    }
                }
            }

            if (totalPx > 6) {
                dir.put(i, (pxV > pxR) ? 1 : -1);
                centroY.put(i, somaY / totalPx);
                topoY.put(i, minY);
                fundoY.put(i, maxY);

                if (i < colunas - 2) {
                    if (minY < resistenciaGlobalY) resistenciaGlobalY = minY;
                    if (maxY > suporteGlobalY) suporteGlobalY = maxY;
                }
            }
        }

        int yAntigo = 0, countAntigo = 0;
        for (int i = 1; i <= 4; i++) {
            if (centroY.get(i) > 0) { yAntigo += centroY.get(i); countAntigo++; }
        }
        int yRecente = 0, countRecente = 0;
        for (int i = 8; i <= 10; i++) {
            if (centroY.get(i) > 0) { yRecente += centroY.get(i); countRecente++; }
        }

        int inclinacao = 0;
        if (countAntigo > 0 && countRecente > 0) {
            inclinacao = (yAntigo / countAntigo) - (yRecente / countRecente);
        }

        String statusTendencia = "LATERAL";
        if (inclinacao > (altura * 0.08)) statusTendencia = "ALTA";
        else if (inclinacao < -(altura * 0.08)) statusTendencia = "BAIXA";

        int atualY = centroY.get(11);
        int atualTopo = topoY.get(11);
        int atualFundo = fundoY.get(11);
        int dirAtual = dir.get(11);
        int dirAnterior = dir.get(10);

        int margemSR = (int) (altura * 0.07);
        boolean tocouResistencia = (atualTopo > 0 && Math.abs(atualTopo - resistenciaGlobalY) <= margemSR);
        boolean tocouSuporte = (atualFundo > 0 && Math.abs(atualFundo - suporteGlobalY) <= margemSR);

        Calendar cal = Calendar.getInstance();
        int seg = cal.get(Calendar.SECOND);
        int min = cal.get(Calendar.MINUTE);

        boolean janelaAberturaVela = false;
        boolean janelaRetracao = false;
        int tempoParaFecharVela = 60 - seg;

        if (modoTempo.equals("M1")) {
            janelaAberturaVela = (seg >= 57 || seg <= 1);
            janelaRetracao = (seg >= 5 && seg <= 35);
            tempoParaFecharVela = (seg >= 57) ? 60 : (60 - seg);
        } else if (modoTempo.equals("M5")) {
            int restoMin = min % 5;
            janelaAberturaVela = (restoMin == 4 && seg >= 56) || (restoMin == 0 && seg <= 2);
            janelaRetracao = (restoMin < 3);
            tempoParaFecharVela = ((4 - restoMin) * 60) + (60 - seg);
        } else {
            janelaAberturaVela = true;
            janelaRetracao = true;
            tempoParaFecharVela = 10;
        }

        String sinal = "AGUARDAR";
        String subTexto = "";
        int score = 0;

        if ((janelaRetracao || leituraManual) && atualY > 0) {
            if (tocouSuporte && (atualY - atualTopo) < (atualFundo - atualY)) {
                sinal = "▲ CALL • RETRAÇÃO";
                score = statusTendencia.equals("ALTA") ? 88 : 74;
                subTexto = "Toque no Suporte • Entre na MESMA vela (" + tempoParaFecharVela + "s)";
            } else if (tocouResistencia && (atualFundo - atualY) < (atualY - atualTopo)) {
                sinal = "▼ PUT • RETRAÇÃO";
                score = statusTendencia.equals("BAIXA") ? 88 : 74;
                subTexto = "Toque na Resistência • Entre na MESMA vela (" + tempoParaFecharVela + "s)";
            }
        }

        if (sinal.equals("AGUARDAR") && (janelaAberturaVela || leituraManual)) {
            if (statusTendencia.equals("ALTA") && dirAtual == 1 && !tocouResistencia) {
                sinal = "▲ CALL • TENDÊNCIA";
                score = (dirAnterior == 1) ? 85 : 72;
                subTexto = "Fluxo de Alta • Entre na ABERTURA (" + modoTempo + ")";
            } else if (statusTendencia.equals("BAIXA") && dirAtual == -1 && !tocouSuporte) {
                sinal = "▼ PUT • TENDÊNCIA";
                score = (dirAnterior == -1) ? 85 : 72;
                subTexto = "Fluxo de Baixa • Entre na ABERTURA (" + modoTempo + ")";
            }
        }

        txtDiag1.setText("Tend: " + statusTendencia);
        txtDiag2.setText(tocouResistencia ? "Zona: RESIST." : (tocouSuporte ? "Zona: SUPORTE" : "Zona: LIVRE"));

        if (!sinal.equals("AGUARDAR") && score >= 70) {
            sinalTravado = true;
            segundosRestantes = tempoParaFecharVela;
            barraForca.setProgress(score);

            if (sinal.contains("CALL")) {
                visorBox.setBackground(criarCard("#0D2B1D", "#00E676", 14));
                txtPrincipal.setText(sinal + " (" + score + "%)");
                txtPrincipal.setTextColor(Color.parseColor("#00E676"));
            } else {
                visorBox.setBackground(criarCard("#2B1115", "#FF5252", 14));
                txtPrincipal.setText(sinal + " (" + score + "%)");
                txtPrincipal.setTextColor(Color.parseColor("#FF5252"));
            }
            txtSub.setText(subTexto);
        } else {
            int parcial = Math.min(48, Math.abs(inclinacao));
            barraForca.setProgress(parcial);
            visorBox.setBackground(criarCard("#1A232E", "#FFD600", 14));
            txtPrincipal.setText("MONITORANDO (" + seg + "s)");
            txtPrincipal.setTextColor(Color.parseColor("#FFD600"));
            txtSub.setText(statusTendencia.equals("LATERAL")
                    ? "Mercado lateral • Buscando toque em S/R"
                    : "Tendência de " + statusTendencia + " • Aguardando gatilho");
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
