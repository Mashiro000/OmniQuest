package com.omniquest.app.webcast

/** H.264 sequence parameter set dimensions, including conformance cropping. */
internal fun avcDimensions(sps: ByteArray): Pair<Int, Int> {
    val raw = ByteArray(sps.size)
    var size = 0
    var zeros = 0
    for (index in 1 until sps.size) {
        val byte = sps[index].toInt() and 255
        if (zeros == 2 && byte == 3) {
            zeros = 0
            continue
        }
        raw[size++] = sps[index]
        zeros = if (byte == 0) minOf(zeros + 1, 2) else 0
    }
    var bit = 0
    fun read(count: Int): Int {
        require(count <= 30 && bit + count <= size * 8) { "H.264 SPS 不完整" }
        var result = 0
        repeat(count) {
            result = (result shl 1) or ((raw[bit / 8].toInt() ushr (7 - bit % 8)) and 1)
            bit++
        }
        return result
    }
    fun unsigned(): Int {
        var count = 0
        while (read(1) == 0) {
            require(++count <= 20) { "无效的 H.264 SPS" }
        }
        return (1 shl count) - 1 + read(count)
    }
    fun signed(): Int {
        val code = unsigned()
        return if (code % 2 == 0) -code / 2 else (code + 1) / 2
    }
    val profile = read(8)
    read(16)
    unsigned()
    var chroma = 1
    if (profile in setOf(44, 83, 86, 100, 110, 118, 122, 128, 134, 135, 138, 139, 144, 244)) {
        chroma = unsigned()
        require(chroma in 0..3)
        val separate = chroma == 3 && read(1) == 1
        unsigned()
        unsigned()
        read(1)
        if (read(1) == 1) {
            repeat(if (chroma == 3) 12 else 8) { index ->
                if (read(1) == 1) {
                    var last = 8
                    var next = 8
                    repeat(if (index < 6) 16 else 64) {
                        if (next != 0) next = (last + signed()) and 255
                        if (next != 0) last = next
                    }
                }
            }
        }
        if (separate) chroma = 0
    }
    unsigned()
    when (unsigned()) {
        0 -> unsigned()
        1 -> {
            read(1)
            signed()
            signed()
            repeat(unsigned().also { require(it <= 255) }) { signed() }
        }
    }
    unsigned()
    read(1)
    val columns = unsigned() + 1
    val rows = unsigned() + 1
    val fieldFactor = 2 - read(1)
    if (fieldFactor == 2) read(1)
    read(1)
    val crop = if (read(1) == 1) IntArray(4) { unsigned() } else IntArray(4)
    val chromaWidth = if (chroma == 1 || chroma == 2) 2 else 1
    val chromaHeight = if (chroma == 1) 2 else 1
    val width = columns * 16 - (crop[0] + crop[1]) * chromaWidth
    val height = (rows * 16 - (crop[2] + crop[3]) * chromaHeight) * fieldFactor
    require(width in 1..16384 && height in 1..16384) { "无效的 H.264 输出尺寸" }
    return width to height
}
