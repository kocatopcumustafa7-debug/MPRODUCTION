package com.spektrum.denetleyici

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import java.nio.ByteBuffer

class EkranDenetimServisi : Service() {

    private var mediaProjection: MediaProjection? = null
    private var imageReader: ImageReader? = null
    private val arkaPlanIsParcacigi = HandlerThread("GPU_Denetim_Hatti").apply { start() }
    private val arkaPlanHandler = Handler(arkaPlanIsParcacigi.looper)

    @Volatile var aktifMi = false
    @Volatile var hataMesaji: String? = null
    @Volatile var toplamKare: Long = 0
    @Volatile var anomaliSayisi: Long = 0
    @Volatile var sonR = 0
    @Volatile var sonG = 0
    @Volatile var sonB = 0
    @Volatile var sonBant = 0
    @Volatile var sonSapma = 0
    @Volatile var anlikFps = 0

    private var kareSayaci = 0
    private var sonZaman = System.currentTimeMillis()

    companion object {
        init { System.loadLibrary("native_denetleyici") }
        val BANT_ADLARI = arrayOf("MOR", "LACIVERT", "MAVI", "YESIL", "SARI", "TURUNCU", "KIRMIZI")
    }

    external fun canliPikselDogrula(
        tampon: ByteBuffer, genislik: Int, yukseklik: Int, satirAdimi: Int, hedefX: Int, hedefY: Int
    ): IntArray?

    inner class YerelBaglayici : Binder() {
        fun servisiGetir(): EkranDenetimServisi = this@EkranDenetimServisi
    }

    override fun onBind(intent: Intent?): IBinder = YerelBaglayici()

    private fun onPlanBildirimiBaslat() {
        val kanalId = "spektrum_kanal"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val kanal = NotificationChannel(kanalId, "Spektrum Denetleyici", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(kanal)
        }
        val bildirim = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, kanalId)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
            .setContentTitle("Spektrum Telemetri Aktif")
            .setContentText("Canlı piksel ölçümü çalışıyor...")
            .setSmallIcon(android.R.mipmap.sym_def_app_icon)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(1, bildirim, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(1, bildirim)
        }
    }

    fun izindenBaslat(resultCode: Int, data: Intent) {
        try {
            onPlanBildirimiBaslat()
            val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val projection = projectionManager.getMediaProjection(resultCode, data) ?: return
            this.mediaProjection = projection

            projection.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    aktifMi = false
                    imageReader?.close()
                }
            }, arkaPlanHandler)

            aktifMi = true
            val genislik = 720
            val yukseklik = 1600
            val yogunluk = 320

            imageReader = ImageReader.newInstance(genislik, yukseklik, PixelFormat.RGBA_8888, 2)

            projection.createVirtualDisplay(
                "SpektrumDogrulamaEkrani",
                genislik, yukseklik, yogunluk,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                imageReader?.surface, null, arkaPlanHandler
            )

            imageReader?.setOnImageAvailableListener({ okuyucu ->
                val kare = okuyucu.acquireLatestImage() ?: return@setOnImageAvailableListener
                try {
                    val duzlem = kare.planes[0]
                    val sonuc = canliPikselDogrula(duzlem.buffer, genislik, yukseklik, duzlem.rowStride, 360, 800)
                    if (sonuc != null) {
                        toplamKare++
                        kareSayaci++
                        sonR = sonuc[0]
                        sonG = sonuc[1]
                        sonB = sonuc[2]
                        sonBant = sonuc[3]
                        sonSapma = sonuc[4]
                        if (sonSapma > 60) anomaliSayisi++

                        val simdi = System.currentTimeMillis()
                        if (simdi - sonZaman >= 1000) {
                            anlikFps = kareSayaci
                            kareSayaci = 0
                            sonZaman = simdi
                        }
                    }
                } finally {
                    kare.close()
                }
            }, arkaPlanHandler)
        } catch (e: Exception) {
            hataMesaji = e.toString()
        }
    }
}
