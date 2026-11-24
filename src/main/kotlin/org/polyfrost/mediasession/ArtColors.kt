@file:JvmName("ArtColors")

package org.polyfrost.mediasession

private const val SAMPLE = 24
private const val MIN_VIVID = 2.0
private const val MIN_BRIGHTNESS = 170.0

/** Mean color of RGBA pixels as opaque ARGB, ignoring alpha. Null if [rgba] has no whole pixel. */
fun averageColor(rgba: ByteArray): Int? {
    var r = 0L
    var g = 0L
    var b = 0L
    for (i in 0 until rgba.size - 3 step 4) {
        r += rgba[i].toInt() and 0xFF
        g += rgba[i + 1].toInt() and 0xFF
        b += rgba[i + 2].toInt() and 0xFF
    }
    val count = rgba.size / 4L
    if (count == 0L) return null
    return 0xFF shl 24 or ((r / count).toInt() shl 16) or ((g / count).toInt() shl 8) or (b / count).toInt()
}

/**
 * Accent color of a [width] by [height] RGBA image, as opaque ARGB. Saturated pixels weigh most,
 * and mostly gray images fall back to the plain average. Dark results are lifted until the top channel hits 170.
 */
fun vividColor(rgba: ByteArray, width: Int, height: Int): Int {
    var r = 0.0
    var g = 0.0
    var b = 0.0
    var total = 0.0
    var plainR = 0.0
    var plainG = 0.0
    var plainB = 0.0
    for (y in 0 until SAMPLE) for (x in 0 until SAMPLE) {
        val i = ((y * 2 + 1) * height / (SAMPLE * 2) * width + (x * 2 + 1) * width / (SAMPLE * 2)) * 4
        val cr = rgba[i].toInt() and 0xFF
        val cg = rgba[i + 1].toInt() and 0xFF
        val cb = rgba[i + 2].toInt() and 0xFF
        val weight = (maxOf(cr, cg, cb) - minOf(cr, cg, cb)) / 255.0
        val w = weight * weight
        r += cr * w
        g += cg * w
        b += cb * w
        total += w
        plainR += cr
        plainG += cg
        plainB += cb
    }
    val vivid = total >= MIN_VIVID
    val divisor = if (vivid) total else SAMPLE * SAMPLE.toDouble()
    var rf = (if (vivid) r else plainR) / divisor
    var gf = (if (vivid) g else plainG) / divisor
    var bf = (if (vivid) b else plainB) / divisor
    val brightest = maxOf(rf, gf, bf)
    if (brightest > 0.0 && brightest < MIN_BRIGHTNESS) {
        val lift = MIN_BRIGHTNESS / brightest
        rf *= lift
        gf *= lift
        bf *= lift
    }
    return 0xFF shl 24 or (rf.toInt().coerceIn(0, 255) shl 16) or (gf.toInt().coerceIn(0, 255) shl 8) or bf.toInt().coerceIn(0, 255)
}
