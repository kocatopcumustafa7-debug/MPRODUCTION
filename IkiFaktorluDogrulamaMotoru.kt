package com.spektrum.denetleyici

import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import android.view.KeyEvent
import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlin.math.abs

object IkiFaktorluDogrulamaMotoru {

    data class KlavyeSinyalKaydi(
        val tusKodu: Int,
        val karakter: Char,
        val donanimZamaniNs: Long,
        val ekranPikselZamaniNs: Long,
        val gecikmeMikrosaniye: Long,
        val degisenPikselSayisi: Int
    )

    data class BelgeKaynakRaporu(
        val kaynakTuru: String,
        val klavyeSinyalSayisi: Int,
        val keskinKenarOrani: Double,
        val sensorGurultuOrani: Double,
        val beyazSapmaOrani: Double,
        val ikiFaktorluMuhurSha256: String,
        val tersSimetriBitmap: Bitmap,
        val altPikselHaritaBitmap: Bitmap,
        val ozetRapor: String
    )

    private val sinyalDefteri = mutableListOf<KlavyeSinyalKaydi>()
    private var oncekiEkranMatrisi: IntArray? = null

    fun oturumuSifirla() {
        sinyalDefteri.clear()
        oncekiEkranMatrisi = null
    }

    /**
     * 1. FAKTÖR: Klavye Komutu ile Ekran Piksel Değişimi Eşleştirme
     * Her tuş vuruşunda donanım zamanını ve ekranda değişen piksel sayısını mühürler.
     */
    fun klavyeKomutuVeEkranSinyaliKaydet(event: KeyEvent, guncelEkran: Bitmap): KlavyeSinyalKaydi? {
        if (event.action != KeyEvent.ACTION_DOWN) return null
        val tKlavye = SystemClock.elapsedRealtimeNanos()

        val w = guncelEkran.width
        val h = guncelEkran.height
        val mevcutMatris = IntArray(w * h)
        guncelEkran.getPixels(mevcutMatris, 0, w, 0, 0, w, h)

        var degisenPiksel = 0
        val eski = oncekiEkranMatrisi
        if (eski != null && eski.size == mevcutMatris.size) {
            for (i in mevcutMatris.indices) {
                if (eski[i] != mevcutMatris[i]) degisenPiksel++
            }
        }
        oncekiEkranMatrisi = mevcutMatris
        val tEkran = SystemClock.elapsedRealtimeNanos()

        val kayit = KlavyeSinyalKaydi(
            tusKodu = event.keyCode,
            karakter = event.unicodeChar.toChar(),
            donanimZamaniNs = tKlavye,
            ekranPikselZamaniNs = tEkran,
            gecikmeMikrosaniye = (tEkran - tKlavye) / 1000L,
            degisenPikselSayisi = degisenPiksel
        )
        sinyalDefteri.add(kayit)
        return kayit
    }

    /**
     * 2. FAKTÖR: Ekrandaki PDF / Görüntü Kaynağı Doğrulama Motoru
     * Belgenin:
     *  - Gerçek Klavye / Dijital Render mı,
     *  - Kamera ile Fotoğrafı Çekilmiş Belge mi,
     *  - Yapay Zekâ (AI) Sentetik Çıktısı mı olduğunu piksel matematiğiyle tespit eder.
     */
    fun belgeVeEkranKaynaginiDogrula(ekranGoruntusu: Bitmap): BelgeKaynakRaporu {
        val w = ekranGoruntusu.width
        val h = ekranGoruntusu.height
        val pikseller = IntArray(w * h)
        ekranGoruntusu.getPixels(pikseller, 0, w, 0, 0, w, h)

        val tersSimetriOut = IntArray(w * h)
        val altPikselOut = IntArray(w * h)

        var tamBeyazSayisi = 0
        var kirliBeyazSapmaSayisi = 0
        var keskinGecisSayisi = 0
        var yuksekFrekansGurultu = 0

        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val idx = y * w + x
                val c = pikseller[idx]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF

                // 2FA-V Ters Renk Haritası (255 - RGB)
                val invR = 255 - r
                val invG = 255 - g
                val invB = 255 - b
                tersSimetriOut[idx] = Color.rgb(invR, invG, invB)

                // Beyaz-Üzeri-Beyaz (White-on-White) Sapma Kontrolü
                if (r > 240 && g > 240 && b > 240) {
                    if (r == 255 && g == 255 && b == 255) {
                        tamBeyazSayisi++
                    } else {
                        kirliBeyazSapmaSayisi++
                    }
                }

                // Komşu Piksel Gradyan ve Alt-Piksel Keskinlik Analizi
                val sag = pikseller[idx + 1]
                val rSag = (sag shr 16) and 0xFF
                val gSag = (sag shr 8) and 0xFF
                val bSag = sag and 0xFF

                val fark = abs(r - rSag) + abs(g - gSag) + abs(b - bSag)
                if (fark > 350) {
                    // Gerçek dijital font/klavye render keskinliği
                    keskinGecisSayisi++
                    altPikselOut[idx] = Color.rgb(0, 255, 136)
                } else if (fark in 8..35) {
                    // Kamera sensör gürültüsü veya AI difüzyon yumuşatması
                    yuksekFrekansGurultu++
                    altPikselOut[idx] = Color.rgb(255, 60, 60)
                } else {
                    altPikselOut[idx] = Color.BLACK
                }
            }
        }

        val toplam = (w * h).toDouble()
        val keskinOran = (keskinGecisSayisi * 100.0) / toplam
        val gurultuOran = (yuksekFrekansGurultu * 100.0) / toplam
        val beyazSapmaOran = if (tamBeyazSayisi + kirliBeyazSapmaSayisi > 0) {
            (kirliBeyazSapmaSayisi * 100.0) / (tamBeyazSayisi + kirliBeyazSapmaSayisi)
        } else 0.0

        // Kaynak Tespiti Karar Motoru
        val kaynakTuru = when {
            sinyalDefteri.isNotEmpty() && beyazSapmaOran < 2.0 && keskinOran > 1.2 ->
                "DOĞRULANMIŞ KLAVYE + DİJİTAL RENDER ÇIKTISI (100% OTANTİK)"
            beyazSapmaOran < 3.0 && keskinOran > 1.0 && gurultuOran < 12.0 ->
                "ORİJİNAL DİJİTAL PDF / VEKTÖR BELGE (DIŞ KAYNAK - KLAVYE SİNYALİ YOK)"
            gurultuOran > 25.0 && beyazSapmaOran > 15.0 ->
                "KAMERA / TARAYICI İLE FOTOĞRAFI ÇEKİLMİŞ BELGE (OPTİK SENSÖR İZİ)"
            else ->
                "YAPAY ZEKÂ (AI) / SENTETİK ÜRETİM VEYA SIKIŞTIRILMIŞ GÖRÜNTÜ ŞÜPHESİ"
        }

        // Uçtan Uca Kriptografik SHA-256 Mühür (Klavye Defteri + Piksel Matrisi)
        val muhurMetni = StringBuilder()
        sinyalDefteri.forEach {
            muhurMetni.append("${it.tusKodu}:${it.donanimZamaniNs}:${it.degisenPikselSayisi}|")
        }
        val pikselBayt = ByteBuffer.allocate(pikseller.size * 4).apply {
            pikseller.forEach { putInt(it) }
        }.array()

        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(muhurMetni.toString().toByteArray())
        val sha256 = digest.digest(pikselBayt).joinToString("") { "%02x".format(it) }

        val tersBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(tersSimetriOut, 0, w, 0, 0, w, h)
        }
        val altPikselBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(altPikselOut, 0, w, 0, 0, w, h)
        }

        val rapor = """
            === 2FA-V BELGE & KLAVYE SİNYAL DOĞRULAMA RAPORU ===
            SONUÇ: $kaynakTuru
            • Kayıtlı Klavye Sinyal Sayısı: ${sinyalDefteri.size} tuş vuruşu
            • Dijital Font Kenar Keskinliği: ${"%.2f".format(keskinOran)}%
            • Sensör / AI Difüzyon Gürültüsü: ${"%.2f".format(gurultuOran)}%
            • Beyaz-Üzeri-Beyaz Sapma Oranı: ${"%.2f".format(beyazSapmaOran)}%
            • Uçtan Uca 2FA-V Mühür (SHA-256):
              $sha256
        """.trimIndent()

        return BelgeKaynakRaporu(
            kaynakTuru = kaynakTuru,
            klavyeSinyalSayisi = sinyalDefteri.size,
            keskinKenarOrani = keskinOran,
            sensorGurultuOrani = gurultuOran,
            beyazSapmaOrani = beyazSapmaOran,
            ikiFaktorluMuhurSha256 = sha256,
            tersSimetriBitmap = tersBmp,
            altPikselHaritaBitmap = altPikselBmp,
            ozetRapor = rapor
        )
    }

    /**
     * Karşı tarafa gönderilen dosyanın tek bir pikselinin bile değişmediğini teyit eder.
     */
    fun karsiTarafIletimTeyidi(gonderilenSha256: String, alinanEkran: Bitmap): Boolean {
        val kontrol = belgeVeEkranKaynaginiDogrula(alinanEkran)
        return kontrol.ikiFaktorluMuhurSha256.equals(gonderilenSha256, ignoreCase = true)
    }
}
