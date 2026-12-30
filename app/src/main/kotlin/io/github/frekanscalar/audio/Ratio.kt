package io.github.frekanscalar.audio

import kotlin.math.abs
import kotlin.math.floor

/** Hız oranı = num / den (çıkış örneği başına tüketilen giriş örneği). */
data class Ratio(val num: Int, val den: Int) {
    val value: Double get() = num.toDouble() / den

    companion object {
        val ONE = Ratio(1, 1)

        /** Sürekli kesirlerle en küçük paydalı yakın oran (432/440 -> 54/55). */
        fun of(x: Double, maxDen: Int = 1000, tolerance: Double = 2e-7): Ratio {
            require(x > 0.0)
            var rest = x
            var p0 = 0L
            var q0 = 1L
            var p1 = 1L
            var q1 = 0L
            while (true) {
                val a = floor(rest).toLong()
                val p2 = a * p1 + p0
                val q2 = a * q1 + q0
                if (q2 > maxDen) break
                p0 = p1; q0 = q1; p1 = p2; q1 = q2
                if (abs(p1.toDouble() / q1 - x) <= tolerance * x || rest - a < 1e-12) break
                rest = 1.0 / (rest - a)
            }
            return Ratio(p1.toInt(), q1.toInt())
        }
    }
}
