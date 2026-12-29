package com.omniquest.app.phonecast.receive

import kotlin.math.abs
import kotlin.math.ln

/** Horizon OS chooses the top-level panel from the activity layout at launch. */
internal enum class MirrorShape(val width: Int, val height: Int) {
    Phone(468,832),
    Tall(392,848),
    Long(378,840),
    Tablet(600,800),
    Book(512,820),
    Square(700,700),
    Landscape(1024,576),
    Wide(1040,480),
    Cinema(1080,486),
    Monitor(960,720),
    Laptop(1008,630),
    Classic(960,640),
    WidePhone(1000,500),
    Slim(420,840);

    companion object {
        fun from(w: Int, h: Int): MirrorShape? {
            if (w<=0 || h<=0) return null
            val ratio=w.toDouble()/h
            return entries.minBy { abs(ln(ratio * it.height / it.width)) }
        }
    }
}
