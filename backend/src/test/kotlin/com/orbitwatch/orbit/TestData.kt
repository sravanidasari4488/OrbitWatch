package com.orbitwatch.orbit

/** The ISS element set from the SGP4 verification suite (epoch 2008-09-20 12:25:40 UTC). */
object TestData {
    const val ISS_NAME = "ISS (ZARYA)"
    const val ISS_L1 = "1 25544U 98067A   08264.51782528 -.00002182  00000-0 -11606-4 0  2927"
    const val ISS_L2 = "2 25544  51.6416 247.4627 0006703 130.5360 325.0288 15.72125391563537"
    const val ISS_EPOCH_SEC = 1221913540L

    val iss: Tle get() = Tle.parse(ISS_NAME, ISS_L1, ISS_L2)

    /** 3-line CelesTrak style text. */
    val issText: String get() = "$ISS_NAME\n$ISS_L1\n$ISS_L2\n"
}
