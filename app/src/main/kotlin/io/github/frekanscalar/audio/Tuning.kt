package io.github.frekanscalar.audio

import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/** Akort hesabı. Masaüstü Frekans Dönüştürücü (cekirdek.py, tuning) ile aynı formül. */
data class Tuning(
    val targetHz: Double,
    val sourceA4: Double,
    val note: String,
    val noteHz: Double,
    val ratio: Double,
    val a4: Double,
    val cents: Double,
)

private val NOTE_NAMES = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
private val SOLFEGE = arrayOf("Do", "Do#", "Re", "Re#", "Mi", "Fa", "Fa#", "Sol", "Sol#", "La", "La#", "Si")

private fun log2(x: Double) = ln(x) / ln(2.0)

/**
 * 432 hazır ayarı A4 = 432 demektir. Diğer değerlerde hedef, eşit tamperamanda
 * kendisine en yakın notaya oturtulur.
 */
fun tuning(targetHz: Double, sourceA4: Double = 440.0, isA4: Boolean = targetHz == 432.0): Tuning {
    require(sourceA4 in 380.0..500.0) { "Kaynak A4 değeri 380 ile 500 Hz arasında olmalı." }
    require(targetHz in 20.0..20000.0) { "Hedef frekans 20 ile 20000 Hz arasında olmalı." }
    val semis = if (isA4) 0 else (12 * log2(targetHz / sourceA4)).roundToInt()
    val noteHz = sourceA4 * 2.0.pow(semis / 12.0)
    val ratio = targetHz / noteHz
    val index = semis + 57 // A4, C0'dan 57 yarım ses yukarıda
    val name = "${NOTE_NAMES[Math.floorMod(index, 12)]}${Math.floorDiv(index, 12)} " +
        "(${SOLFEGE[Math.floorMod(index, 12)]})"
    return Tuning(targetHz, sourceA4, name, noteHz, ratio, sourceA4 * ratio, 1200 * log2(ratio))
}
