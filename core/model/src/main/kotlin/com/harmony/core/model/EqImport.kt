package com.harmony.core.model

import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln

/** Bands read from an Equalizer APO or AutoEQ text, and what had to be left out. */
class EqImport(
    val bands: List<PeqBand>,
    /** The file's own "Preamp:" line, if it has one. */
    val preampDb: Float?,
    /** Filters that are on in the file but that Harmony couldn't take. */
    val skipped: Int,
    /** The file held a GraphicEQ curve, so the bands follow it approximately. */
    val fitted: Boolean,
) {
    companion object {
        private const val NUM = """([+-]?[\d.,]*\d)"""
        private val PREAMP = Regex("""^\s*Preamp\s*:\s*$NUM""", RegexOption.IGNORE_CASE)
        private val CHANNEL = Regex("""^\s*Channel\s*:\s*(.*)""", RegexOption.IGNORE_CASE)
        private val FILTER = Regex("""^\s*Filter\s*\d*\s*:\s*(ON|OFF)\s+([A-Z]+)(.*)""", RegexOption.IGNORE_CASE)
        private val GRAPHIC = Regex("""^\s*Graphic\s*EQ\s*:\s*(.*)""", RegexOption.IGNORE_CASE)
        private val FC = Regex("""\bFc\s+$NUM\s*Hz""", RegexOption.IGNORE_CASE)
        private val GAIN = Regex("""\bGain\s+$NUM\s*dB""", RegexOption.IGNORE_CASE)
        private val Q = Regex("""\bQ\s+$NUM""", RegexOption.IGNORE_CASE)
        private val BANDWIDTH = Regex("""\bBW\b""", RegexOption.IGNORE_CASE)
        private val THOUSANDS = Regex(""",(?=\d{3}(\D|$))""")

        /** Null when [text] holds neither filters nor a GraphicEQ curve. */
        fun parse(text: String): EqImport? {
            var preamp: Float? = null
            var skipped = 0
            var otherSide = false
            var curve: List<Pair<Double, Double>> = emptyList()
            val bands = mutableListOf<PeqBand>()
            for (raw in text.lineSequence()) {
                val line = raw.replace('\u2212', '-').removePrefix("\uFEFF")
                CHANNEL.find(line)?.let {
                    // Harmony plays one curve on both sides: a separate right channel is left out.
                    otherSide = it.groupValues[1].trim().uppercase(Locale.ROOT) in setOf("R", "2")
                }
                PREAMP.find(line)?.let { if (!otherSide) preamp = number(it.groupValues[1])?.toFloat() }
                GRAPHIC.find(line)?.let { if (!otherSide && curve.isEmpty()) curve = points(it.groupValues[1]) }
                val m = FILTER.find(line) ?: continue
                val on = m.groupValues[1].equals("ON", ignoreCase = true)
                if (m.groupValues[2].equals("None", ignoreCase = true)) continue
                val band = if (otherSide) null else band(m.groupValues[2], m.groupValues[3], on)
                if (band != null) bands += band else if (on) skipped++
            }
            if (bands.isNotEmpty()) {
                val kept = (if (bands.size > Parametric.MAX_BANDS) bands.filter { it.on } else bands)
                skipped += (kept.size - Parametric.MAX_BANDS).coerceAtLeast(0)
                return EqImport(kept.take(Parametric.MAX_BANDS), preamp, skipped, fitted = false)
            }
            if (curve.size < 2) return null
            // Its preamp belongs to the curve's own level, which the fit leaves out.
            return EqImport(fit(curve), null, skipped, fitted = true)
        }

        private fun band(type: String, rest: String, on: Boolean): PeqBand? {
            val kind = when (type.uppercase(Locale.ROOT)) {
                "PK", "PEQ" -> PeqType.PEAK
                "LS", "LSC", "LSQ" -> PeqType.LOW_SHELF
                "HS", "HSC", "HSQ" -> PeqType.HIGH_SHELF
                "HP", "HPQ" -> PeqType.HIGH_PASS
                "LP", "LPQ" -> PeqType.LOW_PASS
                else -> return null
            }
            // A width in octaves instead of Q: better left out than given the wrong width.
            if (BANDWIDTH.containsMatchIn(rest)) return null
            val hz = FC.find(rest)?.groupValues?.get(1)?.replace(THOUSANDS, "")?.let(::number)?.takeIf { it > 0 } ?: return null
            val gain = GAIN.find(rest)?.groupValues?.get(1)?.let(::number) ?: if (kind.hasGain) return null else 0.0
            val q = Q.find(rest)?.groupValues?.get(1)?.let(::number)?.takeIf { it > 0 } ?: 0.71
            return PeqBand(kind, hz.toFloat(), gain.toFloat(), q.toFloat(), on).safe()
        }

        /** A decimal comma counts as a point (files saved on a European system). */
        private fun number(s: String): Double? = s.replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }

        private fun points(list: String): List<Pair<Double, Double>> = list.split(';').mapNotNull { p ->
            val x = p.trim().split(Regex("""\s+"""))
            val hz = x.getOrNull(0)?.let(::number)?.takeIf { it > 0 } ?: return@mapNotNull null
            hz to (x.getOrNull(1)?.let(::number) ?: return@mapNotNull null)
        }.distinctBy { it.first }.sortedBy { it.first }

        /**
         * Ten bands that follow a GraphicEQ curve: two shelves, then a peak
         * wherever the curve is furthest off, all of them nudged until nothing
         * improves. Only the shape is matched; the overall level is the preamp's.
         */
        private fun fit(curve: List<Pair<Double, Double>>): List<PeqBand> {
            val hz = Parametric.logGrid(96)
            val target = DoubleArray(hz.size) { at(curve, hz[it]) }
            val bands = mutableListOf(
                PeqBand(PeqType.LOW_SHELF, 105f, 0f, 0.71f),
                PeqBand(PeqType.HIGH_SHELF, 8_000f, 0f, 0.71f),
            )
            val parts = bands.map { Parametric.curveDb(it, hz) }.toMutableList()

            /** What's still missing with [skip] replaced by [part], around its own mean. */
            fun residual(skip: Int = -1, part: FloatArray? = null): DoubleArray {
                val r = DoubleArray(hz.size) { i ->
                    var v = target[i]
                    for (b in parts.indices) v -= if (b == skip) part!![i] else parts[b][i]
                    v
                }
                val mean = r.average()
                for (i in r.indices) r[i] -= mean
                return r
            }

            fun error(r: DoubleArray) = r.sumOf { it * it }

            fun refine(passes: Int) {
                var step = 1f
                var best = error(residual())
                repeat(passes) {
                    var better = false
                    for (b in bands.indices) {
                        val f = 1f + 0.12f * step
                        val q = 1f + 0.25f * step
                        val tries: List<(PeqBand) -> PeqBand> = listOf(
                            { x -> x.copy(gainDb = x.gainDb + step) }, { x -> x.copy(gainDb = x.gainDb - step) },
                            { x -> x.copy(freqHz = x.freqHz * f) }, { x -> x.copy(freqHz = x.freqHz / f) },
                            { x -> x.copy(q = (x.q * q).coerceAtMost(6f)) }, { x -> x.copy(q = (x.q / q).coerceAtLeast(0.3f)) },
                        )
                        for (t in tries) {
                            val next = t(bands[b]).safe()
                            val part = Parametric.curveDb(next, hz)
                            val e = error(residual(b, part))
                            if (e < best) {
                                best = e; bands[b] = next; parts[b] = part; better = true
                            }
                        }
                    }
                    if (!better) step /= 2
                    if (step < 0.02f) return
                }
            }

            refine(10)
            while (bands.size < Parametric.MAX_BANDS) {
                val r = residual()
                val worst = r.indices.maxBy { abs(r[it]) }
                if (abs(r[worst]) < 0.1) break
                val next = PeqBand(PeqType.PEAK, hz[worst].toFloat(), r[worst].toFloat(), 1.4f).safe()
                bands += next
                parts += Parametric.curveDb(next, hz)
                refine(6)
            }
            refine(40)
            return bands.filter { abs(it.gainDb) >= 0.05f }.sortedBy { it.freqHz }
        }

        private fun at(curve: List<Pair<Double, Double>>, hz: Double): Double {
            val i = curve.indexOfFirst { it.first >= hz }
            if (i == 0) return curve.first().second
            if (i < 0) return curve.last().second
            val (f0, d0) = curve[i - 1]
            val (f1, d1) = curve[i]
            return d0 + (d1 - d0) * ln(hz / f0) / ln(f1 / f0)
        }

        /** The same text format, for a file other equalizers can open. */
        fun export(bands: List<PeqBand>, preampDb: Float): String =
            (listOf("Preamp: %.1f dB".format(Locale.ROOT, preampDb)) + bands.mapIndexed { i, b ->
                val type = when (b.type) {
                    PeqType.LOW_SHELF -> "LSC"; PeqType.HIGH_SHELF -> "HSC"; PeqType.PEAK -> "PK"
                    PeqType.HIGH_PASS -> "HPQ"; PeqType.LOW_PASS -> "LPQ"
                }
                val gain = if (b.type.hasGain) " Gain %.1f dB".format(Locale.ROOT, b.gainDb) else ""
                "Filter ${i + 1}: ${if (b.on) "ON" else "OFF"} $type Fc ${b.freqHz.toInt()} Hz$gain Q ${"%.2f".format(Locale.ROOT, b.q)}"
            }).joinToString("\r\n")
    }
}
