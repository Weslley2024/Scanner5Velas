package com.scanner.velas;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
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
import java.util.Calendar;
import java.util.TimeZone;

public class ScannerService extends Service {

    // ⚠️ COLE AQUI SUA NOVA CHAVE DO GEMINI (gerada no Google AI Studio)
    private static final String FALLBACK_API_KEY = "AQ.Ab8RN6LtPptYcyOr5C4kEqzs93A9oxIfhCps1ZeQnBcpG9yKSg";

    private static final String GEMINI_ENDPOINT =
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash-lite:generateContent";
    private static final String CHANNEL_ID = "kestrel_scanner_channel";

    private WindowManager windowManager;
    private LinearLayout rootView;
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

    private TextView txtStatus;
    private TextView txtTimer;
    private TextView txtIA;
    private ProgressBar barraForca;
    private Button btnMinimizar;
    private LinearLayout corpo;

    private int wins = 0;
    private int losses = 0;
    private boolean painelMinimizado = false;
    private String timeframeAtual = "M1";

    private long sinalAtivoAte = 0;
    private String sinalAtivoTexto = "SCANNING";
    private int sinalAtivoCor = Color.WHITE;

    private long ultimaChamadaIA = 0;
    private long iaBloqueadaAte = 0;
    private boolean iaEmExecucao = false;

    @Override
    public void onCreate() {
        super.onCreate();
        mainHandler = new Handler(Looper.getMainLooper());
        captureThread = new HandlerThread("ScannerCaptureThread");
        captureThread.start();
        captureHandler = new Handler(captureThread.getLooper());
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        atualizarDimensoes();
    }

    private void atualizarDimensoes() {
        DisplayMetrics metrics = new DisplayMetrics();
        if (windowManager != null) {
            windowManager.getDefaultDisplay().getRealMetrics(metrics);
            screenWidth = metrics.widthPixels;
            screenHeight = metrics.heightPixels;
            screenDensity = metrics.densityDpi;
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        iniciarNotificacao();

        if (rootView == null) {
            construirPainelFlutuante();
            iniciarLoop();
        }

        if (intent != null && mediaProjection == null) {
            int resultCode = intent.getIntExtra("RESULT_CODE", -1);
            Intent data = intent.getParcelableExtra("DATA");
            if (resultCode == Activity.RESULT_OK && data != null) {
                try {
                    MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
                    if (mpm != null) {
                        mediaProjection = mpm.getMediaProjection(resultCode, data);
                        configurarCapturaTela();
                    }
                } catch (Exception e) {
                    atualizarStatus("Erro captura", Color.RED);
                }
            }
        }

        return START_STICKY;
    }

    private void iniciarNotificacao() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    "Kestrel Scanner",
                    NotificationManager.IMPORTANCE_LOW
            );
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) manager.createNotificationChannel(channel);
        }

        Notification.Builder builder = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);

        Notification notif = builder
                .setContentTitle("Scanner5Velas ativo")
                .setContentText("Analisando gráfico...")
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
                    liberarCaptura();
                }
            }, captureHandler);

            if (imageReader != null) imageReader.close();
            imageReader = ImageReader.newInstance(screenWidth, screenHeight, PixelFormat.RGBA_8888, 2);
            virtualDisplay = mediaProjection.createVirtualDisplay(
                    "ScannerCapture",
                    screenWidth,
                    screenHeight,
                    screenDensity,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    imageReader.getSurface(),
                    null,
                    captureHandler
            );
        } catch (Exception e) {
            atualizarStatus("Erro VirtualDisplay", Color.RED);
        }
    }

    private void liberarCaptura() {
        try {
            if (virtualDisplay != null) { virtualDisplay.release(); virtualDisplay = null; }
            if (imageReader != null) { imageReader.close(); imageReader = null; }
            if (mediaProjection != null) { mediaProjection.stop(); mediaProjection = null; }
        } catch (Exception ignored) {}
    }

    private void construirPainelFlutuante() {
        rootView = new LinearLayout(this);
        rootView.setOrientation(LinearLayout.VERTICAL);
        rootView.setPadding(24, 16, 24, 16);

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#CC0B0F19"));
        bg.setCornerRadius(24);
        bg.setStroke(2, Color.parseColor("#00FF88"));
        rootView.setBackground(bg);

        // Cabeçalho
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView txtTitulo = new TextView(this);
        txtTitulo.setText("KESTREL SCANNER");
        txtTitulo.setTextColor(Color.WHITE);
        txtTitulo.setTextSize(12);
        txtTitulo.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams lpTitle = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        header.addView(txtTitulo, lpTitle);

        Button btnMinimizar = new Button(this);
        btnMinimizar.setText("—");
        btnMinimizar.setTextSize(12);
        btnMinimizar.setTextColor(Color.WHITE);
        btnMinimizar.setBackgroundColor(Color.TRANSPARENT);
        btnMinimizar.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                painelMinimizado = !painelMinimizado;
                corpo.setVisibility(painelMinimizado ? View.GONE : View.VISIBLE);
            }
        });
        header.addView(btnMinimizar);

        rootView.addView(header);

        // Placar
        TextView txtPlacar = new TextView(this);
        txtPlacar.setText("WINS " + wins + " | LOSSES " + losses);
        txtPlacar.setTextColor(Color.parseColor("#00FF88"));
        txtPlacar.setTextSize(13);
        txtPlacar.setTypeface(Typeface.DEFAULT_BOLD);
        rootView.addView(txtPlacar);

        // Corpo
        corpo = new LinearLayout(this);
        corpo.setOrientation(LinearLayout.VERTICAL);

        txtStatus = new TextView(this);
        txtStatus.setText("SCANNING");
        txtStatus.setTextColor(Color.WHITE);
        txtStatus.setTextSize(16);
        txtStatus.setTypeface(Typeface.DEFAULT_BOLD);
        corpo.addView(txtStatus);

        txtTimer = new TextView(this);
        txtTimer.setText("--");
        txtTimer.setTextColor(Color.parseColor("#AAAAAA"));
        txtTimer.setTextSize(12);
        corpo.addView(txtTimer);

        txtIA = new TextView(this);
        txtIA.setText("IA: aguardando");
        txtIA.setTextColor(Color.parseColor("#88FF88"));
        txtIA.setTextSize(11);
        corpo.addView(txtIA);

        barraForca = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        barraForca.setMax(100);
        barraForca.setProgress(0);
        corpo.addView(barraForca);

        rootView.addView(corpo);

        // Arrastar
        rootView.setOnTouchListener(new View.OnTouchListener() {
            float dx, dy;
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        dx = event.getRawX() - windowParams.x;
                        dy = event.getRawY() - windowParams.y;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        windowParams.x = (int) (event.getRawX() - dx);
                        windowParams.y = (int) (event.getRawY() - dy);
                        windowManager.updateViewLayout(rootView, windowParams);
                        return true;
                }
                return false;
            }
        });

        windowParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
        );
        windowParams.gravity = Gravity.TOP | Gravity.END;
        windowParams.x = 24;
        windowParams.y = 180;

        try {
            windowManager.addView(rootView, windowParams);
        } catch (Exception ignored) {}
    }

    private void atualizarStatus(final String txt, final int cor) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (txtStatus != null) {
                    txtStatus.setText(txt);
                    txtStatus.setTextColor(cor);
                }
            }
        });
    }

    private void atualizarTimer(final String txt) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (txtTimer != null) txtTimer.setText(txt);
            }
        });
    }

    private void atualizarIA(final String txt, final int forca) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (txtIA != null) txtIA.setText(txt);
                if (barraForca != null) barraForca.setProgress(forca);
            }
        });
    }

    private void iniciarLoop() {
        mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                tick();
                mainHandler.postDelayed(this, 1000);
            }
        }, 1000);
    }

    private void tick() {
        int restante = segundosRestantes(timeframeAtual);
        atualizarTimer("Vela: " + restante + "s");

        if (System.currentTimeMillis() < sinalAtivoAte) {
            atualizarStatus(sinalAtivoTexto, sinalAtivoCor);
            return;
        }

        if (restante <= 8) {
            if (!iaEmExecucao && System.currentTimeMillis() > iaBloqueadaAte
                    && System.currentTimeMillis() - ultimaChamadaIA > 6000) {
                analisarComIA();
            }
        } else {
            atualizarStatus("SCANNING", Color.WHITE);
        }
    }

    private int segundosRestantes(String tf) {
        Calendar cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        int sec = cal.get(Calendar.SECOND);
        if ("M5".equals(tf)) {
            int min = cal.get(Calendar.MINUTE) % 5;
            return 300 - (min * 60 + sec);
        }
        return 60 - sec;
    }

    private Bitmap capturarTela() {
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

    private void analisarComIA() {
        if (FALLBACK_API_KEY == null || FALLBACK_API_KEY.trim().isEmpty()
                || "COLE_SUA_CHAVE_AQUI".equals(FALLBACK_API_KEY)) {
            atualizarStatus("CONFIGURE CHAVE API", Color.YELLOW);
            return;
        }
        iaEmExecucao = true;
        ultimaChamadaIA = System.currentTimeMillis();

        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Bitmap full = capturarTela();
                    if (full == null) {
                        atualizarStatus("SEM CAPTURA", Color.YELLOW);
                        return;
                    }

                    int x1 = (int) (full.getWidth() * 0.55);
                    int x2 = (int) (full.getWidth() * 0.98);
                    int y1 = (int) (full.getHeight() * 0.15);
                    int y2 = (int) (full.getHeight() * 0.75);
                    Bitmap roi = Bitmap.createBitmap(full, x1, y1, x2 - x1, y2 - y1);

                    ByteArrayOutputStream baos = new ByteArrayOutputStream();
                    roi.compress(Bitmap.CompressFormat.JPEG, 80, baos);
                    String base64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);

                    String prompt = "Você é um analista quantitativo de opções binárias. "
                            + "Analise a imagem recortada do gráfico (lado direito, últimas velas). "
                            + "Timeframe: " + timeframeAtual + ". "
                            + "Identifique padrão de vela, suporte/resistência próximo, fluxo e tendência. "
                            + "Responda SOMENTE com JSON válido: "
                            + "{\"sinal\":\"COMPRA\"|\"VENDA\"|\"AGUARDAR\","
                            + "\"forca\":\"FORTE\"|\"FRACO\","
                            + "\"motivo\":\"curto\","
                            + "\"nivel_chave\":\"suporte\"|\"resistencia\"|\"nenhum\","
                            + "\"fluxo\":\"comprador\"|\"vendedor\"|\"neutro\","
                            + "\"confianca\":0-100}. "
                            + "Se não houver confluência clara, retorne AGUARDAR/FRACO.";

                    JSONObject body = new JSONObject();
                    JSONArray contents = new JSONArray();
                    JSONObject content = new JSONObject();
                    JSONArray parts = new JSONArray();

                    JSONObject textPart = new JSONObject();
                    textPart.put("text", prompt);
                    parts.put(textPart);

                    JSONObject inline = new JSONObject();
                    inline.put("mime_type", "image/jpeg");
                    inline.put("data", base64);
                    JSONObject imagePart = new JSONObject();
                    imagePart.put("inline_data", inline);
                    parts.put(imagePart);

                    content.put("parts", parts);
                    contents.put(content);
                    body.put("contents", contents);

                    URL url = new URL(GEMINI_ENDPOINT + "?key=" + FALLBACK_API_KEY);
                    HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                    conn.setRequestMethod("POST");
                    conn.setRequestProperty("Content-Type", "application/json");
                    conn.setDoOutput(true);
                    conn.setConnectTimeout(20000);
                    conn.setReadTimeout(30000);

                    OutputStream os = conn.getOutputStream();
                    os.write(body.toString().getBytes("UTF-8"));
                    os.flush();
                    os.close();

                    int code = conn.getResponseCode();
                    if (code == 429) {
                        iaBloqueadaAte = System.currentTimeMillis() + 45000;
                        atualizarIA("IA: Pausa Cota (429)", 0);
                        return;
                    }
                    if (code != 200) {
                        atualizarIA("Erro IA (" + code + ")", 0);
                        return;
                    }

                    BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                    br.close();

                    String text = new JSONObject(sb.toString())
                            .getJSONArray("candidates")
                            .getJSONObject(0)
                            .getJSONObject("content")
                            .getJSONArray("parts")
                            .getJSONObject(0)
                            .getString("text");

                    text = text.replace("```json", "").replace("```", "").trim();
                    JSONObject obj = new JSONObject(text);

                    String sinal = obj.optString("sinal", "AGUARDAR");
                    String forca = obj.optString("forca", "FRACO");
                    String fluxo = obj.optString("fluxo", "neutro");
                    String nivel = obj.optString("nivel_chave", "nenhum");
                    int conf = obj.optInt("confianca", 0);

                    if ("AGUARDAR".equalsIgnoreCase(sinal)) {
                        atualizarStatus("AGUARDAR", Color.GRAY);
                        atualizarIA("IA: neutro (" + conf + "%)", conf);
                        return;
                    }

                    int pontos = 0;
                    if ("FORTE".equalsIgnoreCase(forca)) pontos += 2;
                    if (("COMPRA".equalsIgnoreCase(sinal) && "comprador".equalsIgnoreCase(fluxo))
                            || ("VENDA".equalsIgnoreCase(sinal) && "vendedor".equalsIgnoreCase(fluxo))) pontos += 1;
                    if (!"nenhum".equalsIgnoreCase(nivel)) pontos += 1;
                    if (conf >= 70) pontos += 1;

                    boolean forteFinal = pontos >= 5;
                    String direcao = "COMPRA".equalsIgnoreCase(sinal) ? "COMPRA" : "VENDA";
                    String texto = direcao + (forteFinal ? " FORTE" : " FRACO");
                    int cor = "COMPRA".equalsIgnoreCase(sinal)
                            ? (forteFinal ? Color.parseColor("#00FF88") : Color.parseColor("#88FF88"))
                            : (forteFinal ? Color.parseColor("#FF4444") : Color.parseColor("#FF8888"));

                    sinalAtivoTexto = texto;
                    sinalAtivoCor = cor;
                    sinalAtivoAte = System.currentTimeMillis() + 10000;

                    atualizarStatus(texto, cor);
                    atualizarIA("IA: " + direcao + " (" + conf + "%)", conf);
                } catch (Exception e) {
                    atualizarIA("Falha IA", 0);
                } finally {
                    iaEmExecucao = false;
                }
            }
        }).start();
    }

    @Override
    public void onDestroy() {
        liberarCaptura();
        if (windowManager != null && rootView != null) {
            try { windowManager.removeView(rootView); } catch (Exception ignored) {}
        }
        if (captureThread != null) captureThread.quitSafely();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
