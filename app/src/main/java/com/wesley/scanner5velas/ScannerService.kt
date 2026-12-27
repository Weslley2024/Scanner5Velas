package com.wesley.scanner5velas

import android.app.*
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.view.*
import android.widget.TextView
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.*
import java.util.Calendar
import java.util.TimeZone

class ScannerService : Service() {

    private lateinit var mediaProjection: MediaProjection
    private lateinit var virtualDisplay: VirtualDisplay
    private lateinit var imageReader: ImageReader
    private lateinit var tvSignal: TextView
    private lateinit var windowManager: WindowManager
    private var timeframe = "M1"
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createNotificationChannel()

        val notification = NotificationCompat.Builder(this, "scanner_channel")
            .setContentTitle("Scanner ativo")
            .setContentText("Analisando gráfico...")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(1, notification,
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(1, notification)
        }

        val resultCode = intent?.getIntExtra("resultCode", 0) ?: 0
        val data = intent?.getParcelableExtra<Intent>("data")
        val manager = getSystemService(MediaProjectionManager::class.java)
        mediaProjection = manager.getMediaProjection(resultCode, data!!)

        val metrics = resources.displayMetrics
        val w = metrics.widthPixels
        val h = metrics.heightPixels

        imageReader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        virtualDisplay = mediaProjection.createVirtualDisplay(
            "ScannerCapture", w, h, metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader.surface, null, null
        )

        showOverlay()
        startScanLoop()
        return START_STICKY
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                "scanner_channel",
                "Scanner",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun showOverlay() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val params = WindowManager.LayoutParams().apply {
            type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else
                WindowManager.LayoutParams.TYPE_PHONE
            flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            width = WindowManager.LayoutParams.WRAP_CONTENT
            height = WindowManager.LayoutParams.WRAP_CONTENT
            gravity = Gravity.TOP or Gravity.END
            x = 20; y = 120
            format = PixelFormat.TRANSLUCENT
        }

        tvSignal = TextView(this).apply {
            text = "SCANNING"
            textSize = 18f
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(0xCC000000.toInt())
            setPadding(24, 12, 24, 12)
        }
        windowManager.addView(tvSignal, params)
    }

    private fun startScanLoop() {
        scope.launch {
            while (isActive) {
                val restante = segundosRestantes(timeframe)
                if (restante <= 8) {
                    val roi = captureRoi()
                    if (roi != null) {
                        val ia = callAI(roi, timeframe)
                        val final = finalDecision(ia)
                        withContext(Dispatchers.Main) { updateOverlay(final) }
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        tvSignal.text = "SCANNING"
                        tvSignal.setTextColor(0xFFFFFFFF.toInt())
                    }
                }
                delay(1000)
            }
        }
    }

    private fun captureRoi(): Bitmap? {
        val image = imageReader.acquireLatestImage() ?: return null
        val plane = image.planes[0]
        val buffer = plane.buffer
        val bitmap = Bitmap.createBitmap(image.width, image.height, Bitmap.Config.ARGB_8888)
        bitmap.copyPixelsFromBuffer(buffer)
        image.close()

        val x1 = (bitmap.width * 0.55).toInt()
        val x2 = (bitmap.width * 0.98).toInt()
        val y1 = (bitmap.height * 0.15).toInt()
        val y2 = (bitmap.height * 0.75).toInt()
        return Bitmap.createBitmap(bitmap, x1, y1, x2 - x1, y2 - y1)
    }

    private fun segundosRestantes(tf: String): Int {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        val sec = cal.get(Calendar.SECOND)
        return when (tf) {
            "M1" -> 60 - sec
            "M5" -> 300 - ((cal.get(Calendar.MINUTE) % 5) * 60 + sec)
            else -> 60 - sec
        }
    }

    private fun updateOverlay(result: String) {
        when (result) {
            "COMPRA_FORTE" -> { tvSignal.text = "COMPRA FORTE"; tvSignal.setTextColor(0xFF00FF88.toInt()) }
            "COMPRA_FRACO" -> { tvSignal.text = "COMPRA FRACO"; tvSignal.setTextColor(0xFF88FF88.toInt()) }
            "VENDA_FORTE" -> { tvSignal.text = "VENDA FORTE"; tvSignal.setTextColor(0xFFFF4444.toInt()) }
            "VENDA_FRACO" -> { tvSignal.text = "VENDA FRACO"; tvSignal.setTextColor(0xFFFF8888.toInt()) }
            else -> { tvSignal.text = "AGUARDAR"; tvSignal.setTextColor(0xFFAAAAAA.toInt()) }
        }
    }

    private suspend fun callAI(roi: Bitmap, tf: String): SignalResult {
        return SignalResult("AGUARDAR", "FRACO", 0, "neutro", "nenhum")
    }

    private fun finalDecision(ia: SignalResult): String {
        if (ia.sinal == "AGUARDAR") return "AGUARDAR"
        var pontos = 0
        if (ia.forca == "FORTE") pontos += 2
        if (ia.fluxo == if (ia.sinal == "COMPRA") "comprador" else "vendedor") pontos += 1
        if (ia.nivelChave != "nenhum") pontos += 1
        if (ia.confianca >= 70) pontos += 1
        val direcao = if (ia.sinal == "COMPRA") "COMPRA" else "VENDA"
        return when {
            pontos >= 5 -> "${direcao}_FORTE"
            pontos >= 3 -> "${direcao}_FRACO"
            else -> "AGUARDAR"
        }
    }

    override fun onDestroy() {
        scope.cancel()
        if (::virtualDisplay.isInitialized) virtualDisplay.release()
        if (::imageReader.isInitialized) imageReader.close()
        if (::mediaProjection.isInitialized) mediaProjection.stop()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

data class SignalResult(
    val sinal: String,
    val forca: String,
    val confianca: Int,
    val fluxo: String,
    val nivelChave: String
)
