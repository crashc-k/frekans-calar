package io.github.frekanscalar.audio

/** Kanıt düzeyi metinleri. Masaüstü kanit.py ile aynı; sağlık iddiası içermez. */
object Evidence {
    private const val SHIFT = "Bir şarkıyı bu frekansa kaydırmak, saf ton dinletmekle aynı şey değildir."
    private const val NONE_PAIN = "yok. Karışık frekanslı kayıtlı bir deneme var, sonucu görülemedi."
    private const val NONE_HUMAN = "yok. İnsan denemesi bulunamadı (olmadığı kanıtlanmış da değil)."

    private val TARGETS = mapOf(
        432 to "zayıf. Küçük çalışmalarda nabız, solunum ve tansiyonda hafif düşüş.",
        528 to "zayıf (9 kişilik bir çalışmada kortizol düştü). “DNA onarımı” için insan kanıtı yok.",
        174 to NONE_PAIN, 285 to NONE_PAIN, 396 to NONE_PAIN,
        417 to NONE_HUMAN, 639 to NONE_HUMAN, 741 to NONE_HUMAN, 852 to NONE_HUMAN, 963 to NONE_HUMAN,
    )

    fun text(targetHz: Double): String {
        val whole = targetHz.toInt()
        val level = if (whole.toDouble() == targetHz) TARGETS[whole] else null
        val label = formatHz(targetHz)
        return if (level != null) "Kanıt ($label Hz): $level $SHIFT"
        else "Kanıt ($label Hz): araştırma notunda bu frekans için bilgi yok. $SHIFT"
    }
}

/** Hazır ayarlar (Hz). 432, "A4 = 432" demektir. */
val PRESETS = listOf(432, 174, 285, 396, 417, 528, 639, 741, 852, 963)

/** "432", "432.5" gibi: en çok 3 ondalık, gereksiz sıfır yok. */
fun formatHz(hz: Double): String =
    java.math.BigDecimal(hz).setScale(3, java.math.RoundingMode.HALF_EVEN).stripTrailingZeros().toPlainString()
