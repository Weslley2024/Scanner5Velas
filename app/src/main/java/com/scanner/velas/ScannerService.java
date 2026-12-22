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
