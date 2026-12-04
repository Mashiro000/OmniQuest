package com.omniquest.app.homescreen

import android.graphics.Bitmap
import android.util.Base64
import kotlin.math.abs

// Normalized silhouettes of dark and transparent Unity icons and two Unreal defaults.
private val engineSignatures = listOf(
    "AAAAAAAAAAIKDyF+1/sqAQAAAAAAAANRxfP+///+fQYAAAAACAkW8/vjnKz+/tgHAAAACqflwEMHCRb63uL5CgAAB7D+zg8BAAm7/TCK/kYACLf+ywwAAAJA/rQIIf6wCr7/0RMTExMX5PcQAA72mMH///v6+vr6+/58BwAOvA41+v7FlpWVlZj90wwAB905BTL4/UoKBQULk/5UBBL9wQAELff9TQUAAA3x8A5U/XQAAAMs9fxVDAYEVv6Pt/wnAAAAAiE8T+qfRBDU/PntCQAAAAAAAgy6/P398P/+tQUAAAAAAAAACChuxPX//0kEAAAAAAAAAAAABQgQMYsRAA==",
    "AAAAAAAAAAAAAAABHVELAAAAAAAAAAAvYcft///5UQAAAAAAAAABxfn/8ef//48AAAAAAD+fh00bBQf1z/HhAAAAAEPR31MAAAA1/XPb+wEABVX91QEAAABd81EAc/8jAFXd200AAAAAwfsNAD/vP0v///X19fX19/1zAAAAjwFL///19fX19ff9cwAAAI8BAFXd200AAAAAwfsNAD/vPwAFVf3VAQAAAFvzUQBz/yMAAABD0d9TAAAANf1z2/sBAAAAAD+hh00bBQn10fHhAAAAAAAAAAHF9//x5///jwAAAAAAAAAALWHH7f//+VEAAAAAAAAAAAAAAAABHVELAA==",
    "AAAAAABgxISGxlYAAAAAAAAAAGwWAAAAAAAAHlwAAAAAAMIAAAAAAAAAAAAAtgAAAGwAAAAE0AAAAAAEAABUAAAWAABe/wIAAAL8FAAAJABgAAAE///uAC7//AAAAABGxAAA3hT//wAE/+4AAAAAzIQAABgA//8ABP/wAAAAAJ6EAAAAAP//AAT/8AAAAACgxgAAAAD//wAE//IAjgAAzFgAAAAA//807v///wIAAEAAHAAASP/////s/zYAACoAAFwAAAACzPw0AAAAAABGAAAAuAAAAAAAAAAAAACoAAAAAABWIgAAAAAAACpIAAAAAAAAAABIzJyezEAAAAAAAA==",
    "AAAAAABF8///+UkBAAAAAAAAADHBi4WFhYeJm0cAAAAAAI9jhYWFeYWHh4d1rwAAABNLhYVVmYWHh4kFO20bAADvh4fr/0uJi4v98Y2NwwEHiYvp////kY///6WTk48An49V+33//5WT//2jl5mZ0fOT/ZWV//+Zmf35qZ2fn/Htf4mZm///n5/5862ho6PvmV+dn5///6Oj8+2zp6WpzwCBpaWn/fmrq+3ntWO5oRsA8amrh/n17+vl39kds+UBAAcRsa/x7+njZ9cjt10bAAAALym1tbcXu7m7uWNXAAAAAAAL5au7u7u9s98VAAAAAAAAAAAJz/H11QsBAAAAAA==",
).map { Base64.decode(it, Base64.DEFAULT) }

internal fun Bitmap.matchesStockEngineArtwork(): Boolean {
    val size = 64
    val sample = Bitmap.createScaledBitmap(this, size, size, true)
    val pixels = IntArray(size * size)
    sample.getPixels(pixels, 0, size, 0, 0, size, size)
    for (index in pixels.indices) {
        val pixel = pixels[index]
        val alpha = pixel ushr 24
        val luma = ((pixel shr 16 and 255) * 30 + (pixel shr 8 and 255) * 59 + (pixel and 255) * 11) / 100
        pixels[index] = (luma * alpha + 127 * (255 - alpha)) / 255
    }

    val corners = intArrayOf(pixels.first(), pixels[size - 1], pixels[size * (size - 1)], pixels.last())
    corners.sort()
    val background = (corners[1] + corners[2]) / 2
    for (index in pixels.indices) pixels[index] = abs(pixels[index] - background)
    val maximum = pixels.max()
    if (maximum < 24) return false
    val threshold = maxOf(12, maximum / 4)
    var left = size
    var top = size
    var right = 0
    var bottom = 0
    for (y in 0 until size) {
        for (x in 0 until size) {
            if (pixels[y * size + x] < threshold) continue
            left = minOf(left, x)
            top = minOf(top, y)
            right = maxOf(right, x + 1)
            bottom = maxOf(bottom, y + 1)
        }
    }
    if (right - left < 4 || bottom - top < 4) return false
    val signature = IntArray(256) { index ->
        val x = left + (2 * (index % 16) + 1) * (right - left) / 32
        val y = top + (2 * (index / 16) + 1) * (bottom - top) / 32
        pixels[y * size + x] * 255 / maximum
    }
    return engineSignatures.any { reference ->
        signature.indices.sumOf { abs(signature[it] - (reference[it].toInt() and 255)) } <= 27 * signature.size
    }
}
