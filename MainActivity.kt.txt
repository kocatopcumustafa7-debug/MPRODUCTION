package com.spektrum.denetleyici

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.*
import android.hardware.camera2.*
import android.media.*
import android.net.Uri
import android.os.*
import android.provider.MediaStore
import android.speech.tts.TextToSpeech
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.*

class MainActivity : AppCompatActivity() {

    private var t1Ns = 0L
    private var kameraBaslangicNs = 0L
    private var t2Kilitli = false
    @Volatile private var sonIsoDegeri = 0
    @Volatile private var sonPozlamaNs = 0L
    @Volatile private var sonOdakMm = 0f
    @Volatile private var sonDiyafram = 0f
    @Volatile private var t2Ns = 0L
    @Volatile private var t3Ns = 0L
    @Volatile private var aktifIstek = false
    private var seciliKameraId = "0"

    private var kameraCihazi: CameraDevice? = null
    private var yakalamaOturumu: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null

    private lateinit var anaDuzen: LinearLayout
    private lateinit var alarmMetni: TextView
    private lateinit var durumMetni: TextView
    private lateinit var vizorEkrani: TextureView
    private lateinit var cekButonu: Button
    private lateinit var videoButonu: Button
    private lateinit var analizEkrani: ImageView
    private lateinit var katmanBaslik: TextView
    private lateinit var camMgr: CameraManager

    private var sonKaydedilenUri: Uri? = null
    private var aktifAnimasyon: Runnable? = null
    private var bizimKameraAktif = false
    private var izleyiciKayitli = false
    private var aktifZilSesi: Ringtone? = null
    private var sesliUyariMotoru: TextToSpeech? = null

    private var flasModu = 0
    private var sonKaranlikOrani = 0.0
    private var vizorAnalizAktif = false
    private var spektralKaliteAktif = true
    private var sonOtomatikTorch = false
    private var videoKayitAktif = false
    private var videoBaslangicNs = 0L

    private val camThread = HandlerThread("Cam2Vizor").apply { start() }
    private val camHandler = Handler(camThread.looper)

    private val izleyici = object : CameraManager.AvailabilityCallback() {
        override fun onCameraUnavailable(id: String) {
            val t = SystemClock.elapsedRealtimeNanos()
            runOnUiThread {
                if (!bizimKameraAktif) {
                    anaDuzen.setBackgroundColor(Color.parseColor("#4A0000"))
                    alarmMetni.text = "ALARM: KAMERA ($id) İZİNSİZ AÇILDI!\nT1: $t ns"
                    alarmMetni.setTextColor(Color.RED)
                    yetkisizKameraAlarminiTetikle(id)
                } else {
                    alarmMetni.text = "VİZÖR AKTİF ($id) | T1: $t1Ns ns"
                    alarmMetni.setTextColor(Color.GREEN)
                }
            }
        }
        override fun onCameraAvailable(id: String) {
            runOnUiThread {
                if (!bizimKameraAktif) {
                    anaDuzen.setBackgroundColor(Color.parseColor("#121212"))
                    alarmMetni.text = "GÜVENLİK: Kamera ($id) kapalı (OFFLINE)."
                    alarmMetni.setTextColor(Color.YELLOW)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        anaDuzen = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(30, 30, 30, 30)
            setBackgroundColor(Color.parseColor("#121212"))
        }

        alarmMetni = TextView(this).apply { typeface = Typeface.MONOSPACE; textSize = 12f; setTextColor(Color.GRAY) }
        vizorEkrani = TextureView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 520).apply { setMargins(0, 15, 0, 15) }
        }
        cekButonu = Button(this).apply { text = "📸 KARE YAKALA VE T1-T2-T3 ÖLÇ" }
        videoButonu = Button(this).apply {
            text = "🔴 VİDEO KAYIT BAŞLAT"
            setOnClickListener { if (!videoKayitAktif) videoKaydiBaslat() else videoKaydiDurdur() }
        }
        val flasButonu = Button(this).apply {
            text = "SPEKTRAL FLAŞ: AKILLI OTO"
            setOnClickListener {
                val m = arrayOf("1. Akıllı Oto-Flaş", "2. Zorunlu Flaş", "3. Sürekli Fener", "4. Kapalı")
                AlertDialog.Builder(this@MainActivity).setTitle("Spektral Flaş & Işık").setItems(m) { dialog, s ->
                    flasModu = s; text = "SPEKTRAL FLAŞ: " + m[s]
                }.show()
            }
        }
        val kaliteButonu = Button(this).apply {
            text = "SPEKTRAL NETLİK: AÇIK"
            setOnClickListener {
                spektralKaliteAktif = !spektralKaliteAktif
                text = if (spektralKaliteAktif) "SPEKTRAL NETLİK: AÇIK" else "SPEKTRAL NETLİK: KAPALI"
                if (!spektralKaliteAktif) vizorEkrani.setLayerType(View.LAYER_TYPE_NONE, null)
            }
        }
        val kameraAnahtarButonu = Button(this).apply {
            text = "KAMERA: ONLINE / OFFLINE"
            setOnClickListener { if (kameraCihazi != null) kamerayiOfflineKapat() else kamerayiOnlineAc() }
        }
        val analizButonu = Button(this).apply {
            text = "ANALİZ MENÜSÜ (11 SEÇENEK)"
            setOnClickListener {
                kamerayiOfflineKapat()
                val h = sonKaydedilenUri
                if (h != null) analizMenusunuAc(h) else galeriAc()
            }
        }
        val galeriButonu = Button(this).apply {
            text = "GALERİDEN FOTOĞRAF SEÇ"
            setOnClickListener { kamerayiOfflineKapat(); galeriAc() }
        }
        katmanBaslik = TextView(this).apply {
            typeface = Typeface.MONOSPACE; textSize = 13f; setTextColor(Color.parseColor("#00FF88"))
            setBackgroundColor(Color.parseColor("#11161D")); setPadding(16, 16, 16, 16); text = "Analiz veri kartı hazır."
        }
        analizEkrani = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 520)
            scaleType = ImageView.ScaleType.FIT_CENTER; setBackgroundColor(Color.BLACK)
        }
        durumMetni = TextView(this).apply {
            typeface = Typeface.MONOSPACE; textSize = 12f; setTextColor(Color.GREEN)
            setPadding(0, 15, 0, 0); text = "Kamera vizörü hazırlanıyor..."
        }

        anaDuzen.addView(alarmMetni); anaDuzen.addView(vizorEkrani); anaDuzen.addView(cekButonu)
        anaDuzen.addView(videoButonu); anaDuzen.addView(flasButonu); anaDuzen.addView(kaliteButonu)
        anaDuzen.addView(kameraAnahtarButonu); anaDuzen.addView(analizButonu); anaDuzen.addView(galeriButonu)
        anaDuzen.addView(katmanBaslik); anaDuzen.addView(analizEkrani); anaDuzen.addView(durumMetni)
        setContentView(ScrollView(this).apply { addView(anaDuzen) })

        camMgr = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        seciliKameraId = camMgr.cameraIdList.firstOrNull { id ->
            camMgr.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        } ?: camMgr.cameraIdList.firstOrNull() ?: "0"

        camMgr.registerAvailabilityCallback(izleyici, Handler(Looper.getMainLooper()))
        izleyiciKayitli = true

        vizorEkrani.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                    kamerayiBaslat(st)
                } else {
                    ActivityCompat.requestPermissions(this@MainActivity, arrayOf(Manifest.permission.CAMERA), 100)
                }
            }
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean = true
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
        }

        cekButonu.setOnClickListener {
            if (kameraCihazi == null && vizorEkrani.isAvailable) {
                vizorEkrani.surfaceTexture?.let { kamerayiBaslat(it) }
            } else {
                deklansorDonmaEfekti()
                tekKareYakala()
            }
        }
    }

    private fun kamerayiBaslat(st: SurfaceTexture) {
        try {
            aktifIstek = true
            bizimKameraAktif = true
            t1Ns = 0L
            st.setDefaultBufferSize(1280, 720)
            val onizlemeYuzeyi = Surface(st)
            imageReader = ImageReader.newInstance(1280, 720, ImageFormat.JPEG, 2)

            if (sesliUyariMotoru == null) {
                try { sesliUyariMotoru = TextToSpeech(this) { d -> if (d == TextToSpeech.SUCCESS) sesliUyariMotoru?.language = Locale("tr", "TR") } } catch (ex: Exception) {}
            }
            if (!vizorAnalizAktif) {
                vizorAnalizAktif = true
                canliSpektrumAnalizDongusu()
            }

            imageReader?.setOnImageAvailableListener({ r ->
                val img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
                try {
                    val buf = img.planes[0].buffer

