package dev.synapsehealth.home

/** Pure design tokens shared by the Braun-style home UI and future iOS/SwiftUI rendering. */
object HomeDesignTokens {
    // Colors (ARGB)
    const val DESK = 0xFFE5E1D8
    const val PAPER = 0xFFF4F1EA
    const val STONE = 0xFFEAE6DC
    const val STONE_DEEP = 0xFFE2DDD1
    const val INK = 0xFF1A1A18
    const val INK_SOFT = 0xFF45443F
    const val GRAPHITE = 0xFF6E6C64
    const val HAIRLINE = 0xFFC8C4B8
    const val SIGNAL = 0xFFD94E28
    const val AMBER_HOLD = 0xFFEFE2C8

    // Vault Boy palette
    const val VAULT_BLUE = 0xFF2F5475
    const val VAULT_BLUE_SHADOW = 0xFF23405B
    const val VAULT_YELLOW = 0xFFE5A93B
    const val SKIN = 0xFFFAD2AE
    const val SKIN_SHADOW = 0xFFE5AE82
    const val HAIR = 0xFFF2C14E
    const val HAIR_SHADOW = 0xFFD69828

    object Spacing {
        const val XS = 4f
        const val SM = 8f
        const val MD = 12f
        const val LG = 16f
        const val XL = 20f
    }

    object Type {
        const val HUD_TITLE_SP = 21f
        const val HUD_SUB_SP = 12f
        const val MONO_LABEL_SP = 10f
        const val WEIGHT_INT_SP = 62f
        const val WEIGHT_DEC_SP = 38f
        const val METRIC_SP = 15f
    }

    const val WAIT_IMPEDANCE_SECONDS = 4.5
    const val UNDO_SECONDS = 5.0
    const val NORMAL_DELTA_KG = 3.0
    const val ANOMALY_DELTA_KG = 5.0
    const val BLE_SCAN_MIN_INTERVAL_MS = 30_000L
}
