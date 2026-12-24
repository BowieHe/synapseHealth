/*
 * SynapseHealth — Local BIA Body Composition Calculator
 * Copyright (C) 2026 SynapseHealth contributors
 * AFU BIA body-fat and composition formulas adapted from openScale
 * (Copyright (C) 2026 openScale contributors, GPL-3.0-or-later).
 *
 * Licensed under the GNU General Public License v3.0 or later (GPL-3.0-or-later).
 */
package dev.synapsehealth.scale.bia

import dev.synapsehealth.scale.api.BiologicalSex
import dev.synapsehealth.scale.api.ScaleUserProfile

data class CalculatedBodyComposition(
    val bmi: Double,
    val bodyFatPercent: Double?,
    val bmrKcalPerDay: Double?,
    val leanBodyMassKg: Double?,
    val bodyWaterMassKg: Double?,
    val boneMassKg: Double?,
    val visceralFatIndex: Double?,
    val proteinPercent: Double?,
    val skeletalMusclePercent: Double?,
)

object BodyCompositionCalculator {
    private const val BAND_LOW = 4.0
    private const val BAND_HIGH = 75.0
    private const val BMI_SCALE = 10_000.0
    private const val VFAL_DIV = 10_000.0

    fun calculate(
        weightKg: Double,
        impedanceOhm: Double?,
        profile: ScaleUserProfile,
        ageYears: Int,
    ): CalculatedBodyComposition {
        val heightM = profile.heightCm / 100.0
        val bmi = round1(weightKg / (heightM * heightM))
        val clampedAge = ageYears.coerceIn(10, 99)
        // Mifflin-St Jeor BMR (kcal/day)
        val bmr = round1(
            10.0 * weightKg + 6.25 * profile.heightCm - 5.0 * clampedAge +
                if (profile.sex == BiologicalSex.MALE) 5.0 else -161.0,
        ).takeIf { it in 500.0..5000.0 }

        val validOhm = impedanceOhm?.takeIf { it in 100.0..1500.0 }
            ?: return CalculatedBodyComposition(
                bmi = bmi,
                bodyFatPercent = null,
                bmrKcalPerDay = bmr,
                leanBodyMassKg = null,
                bodyWaterMassKg = null,
                boneMassKg = null,
                visceralFatIndex = null,
                proteinPercent = null,
                skeletalMusclePercent = null,
            )

        val sex = if (profile.sex == BiologicalSex.MALE) 1 else 0
        val bodyFat = bodyFatPercent(weightKg, profile.heightCm.toDouble(), clampedAge, sex, validOhm)
            ?: return CalculatedBodyComposition(
                bmi = bmi,
                bodyFatPercent = null,
                bmrKcalPerDay = bmr,
                leanBodyMassKg = null,
                bodyWaterMassKg = null,
                boneMassKg = null,
                visceralFatIndex = null,
                proteinPercent = null,
                skeletalMusclePercent = null,
            )

        val comp = deriveComposition(sex, clampedAge, profile.heightCm.toFloat(), weightKg.toFloat(), bodyFat)
        val leanMass = comp?.fatFreeMassKg?.toDouble() ?: (weightKg * (1.0 - bodyFat / 100.0))
        val waterMass = comp?.waterPercent?.let { (weightKg * (it / 100.0)).coerceIn(1.0, weightKg) }

        return CalculatedBodyComposition(
            bmi = bmi,
            bodyFatPercent = bodyFat.toDouble(),
            bmrKcalPerDay = bmr,
            leanBodyMassKg = round2(leanMass),
            bodyWaterMassKg = waterMass?.let(::round2),
            boneMassKg = comp?.boneMassKg?.toDouble()?.let(::round2),
            visceralFatIndex = comp?.visceralFatIndex?.toDouble(),
            proteinPercent = comp?.proteinPercent?.let(::round1),
            skeletalMusclePercent = comp?.skeletalMusclePercent?.let(::round1),
        )
    }

    private fun bodyFatPercent(
        weightKg: Double,
        heightCm: Double,
        age: Int,
        sex: Int,
        impedanceOhm: Double,
    ): Float? {
        if (impedanceOhm <= 0.0 || weightKg <= 0.0 || heightCm <= 0.0 || age <= 0) return null
        val h = (heightCm / 100.0).toFloat()
        val hd = h.toDouble()
        val h2 = hd * hd
        var r: Double
        if (sex == 1) {
            val h2f = (h * (h * -486583.0f)).toDouble()
            r = 1625303.0 / impedanceOhm / impedanceOhm
            r += 9.146 * weightKg / h2 / impedanceOhm
            r += h2f / weightKg / impedanceOhm + 61.8
            r += -251.193 * h2 / weightKg / age
            r += impedanceOhm * -0.0139
            r += age * 0.05975
        } else {
            val h2f = (h * (h * -382280.0f)).toDouble()
            r = -186.422 * h2 / weightKg + 58.82
            r += h2f / weightKg / impedanceOhm
            r += 128.005 * weightKg / hd / impedanceOhm
            r += -0.0728 * weightKg / hd
            r += 7816.359 / hd / impedanceOhm
            r += -3.333 * weightKg / h2 / age
        }
        val clamped = r.toFloat().coerceIn(5f, 80f)
        return (Math.rint(clamped * 10.0) / 10.0).toFloat()
    }

    private data class DerivedComp(
        val waterPercent: Double,
        val skeletalMusclePercent: Double,
        val boneMassKg: Float,
        val visceralFatIndex: Int,
        val proteinPercent: Double,
        val fatFreeMassKg: Float,
    )

    private fun deriveComposition(
        sex: Int,
        age: Int,
        heightCm: Float,
        weightKg: Float,
        bodyFatPercent: Float,
    ): DerivedComp? {
        if (sex !in 0..1 || age !in 10..99) return null
        if (heightCm < 90f || heightCm > 240f || weightKg < 10f || weightKg > 200f) return null

        val bf = bodyFatPercent.toDouble()
        val w = weightKg.toDouble()
        val h = heightCm.toDouble()
        if ((bf <= BAND_LOW && bf <= 3.999) || (bf >= BAND_HIGH && (bf <= 74.999 || bf > 75.001))) {
            return null
        }
        val bandLow = bf <= BAND_LOW
        val bandHigh = bf >= BAND_HIGH
        val bmi = (w * BMI_SCALE / (heightCm * heightCm).toDouble()).toFloat()

        val recomputedBf: Float = run {
            val num: Double
            val denom: Double
            if (sex == 0) {
                if (age <= 15) {
                    num = ((-556421.0 / bmi).toFloat() + 17387.0).toFloat().toDouble()
                    denom = bf - 44.19
                } else {
                    num = ((-518695.0 / bmi).toFloat() + 15802.0).toFloat().toDouble()
                    denom = bf - 42.86 + age * -0.057
                }
            } else {
                if (age <= 15) {
                    num = ((-506791.0 / bmi).toFloat() + 12009.0).toFloat().toDouble()
                    denom = bf - 63.25 + age * 1.121
                } else {
                    num = ((-460857.0 / bmi).toFloat() + 10645.0).toFloat().toDouble()
                    denom = bf - 37.74 + age * -0.0511
                }
            }
            (num / denom).toFloat()
        }

        val c0: Float = when {
            bandLow -> (if (sex == 0) 66.5 else 66.0).toFloat()
            bandHigh -> (if (sex == 0) 18.0 else 15.0).toFloat()
            sex == 0 -> {
                var s2 = (3752.4 * heightCm).toFloat(); s2 *= heightCm
                var s3 = (444.93 + (556707.0 / recomputedBf).toFloat()).toFloat()
                s2 /= recomputedBf
                s3 /= weightKg
                s2 = (s2 / 10000.0).toFloat()
                val sa = (10276.0 / recomputedBf).toFloat()
                (24.305 + (s3 + s2 - sa)).toFloat()
            }
            else -> {
                var s2 = (3705.3 * heightCm).toFloat(); s2 *= heightCm
                var s3 = (299.43 + (696819.0 / recomputedBf).toFloat()).toFloat()
                s2 /= recomputedBf
                s3 /= weightKg
                s2 = (s2 / 10000.0).toFloat()
                val sa = (10770.0 / recomputedBf).toFloat()
                (29.61 + (s3 + s2 - sa)).toFloat()
            }
        }
        val c4 = (c0.toDouble() * w / 100.0).toFloat()

        val boneMassKg: Float = if (bandLow || bandHigh) {
            val fac = if (bandLow) (if (sex == 0) 5.8 else 5.0) else (if (sex == 0) 1.6 else 1.3)
            ((w * fac).toFloat() / 100.0).toFloat()
        } else {
            val fac = if (sex == 0) 0.061 else 0.052
            val p1 = (w * fac).toFloat()
            val p2 = (100.0 - bf).toFloat()
            (p1.toDouble() * p2.toDouble() / 100.0).toFloat()
        }

        val s1: Float
        val s4: Float
        if (bandLow) {
            s1 = (if (sex == 0) 56.6 else 59.0).toFloat()
            s4 = (if (sex == 0) 90.2 else 91.0).toFloat()
        } else if (bandHigh) {
            s1 = (if (sex == 0) 15.1 else 17.9).toFloat()
            s4 = (if (sex == 0) 23.4 else 23.7).toFloat()
        } else {
            s1 = if (sex == 0) c0 * 0.857f - 0.36f else c0 * 0.895f
            val mf = if (sex == 0) 0.939f else 0.948f
            s4 = mf * (100f - bf.toFloat())
        }
        val skeletalMusclePercent = ((s1 * w).toFloat() / 100.0).toFloat() * 100.0 / w
        val muscleKg = ((s4 * w).toFloat() / 100.0).toFloat()
        val proteinRate = ((muscleKg - c4) * 100.0 / w).toFloat()

        val vfal: Int = when {
            bandLow -> 1
            bandHigh -> 30
            sex == 1 -> {
                val bf64 = recomputedBf.toDouble()
                var acc = 77.216 / bf64 + 0.068
                acc *= w
                val d17 = acc + 0.5
                var d5 = (-5489.0 / recomputedBf).toFloat().toDouble() + 2.8
                d5 *= h; d5 *= h
                var d6 = d17 + d5 / VFAL_DIV
                d6 += 6096.3 / bf64
                (-1.22 + (d6 + 0.1668 * age)).toInt().coerceIn(1, 30)
            }
            else -> {
                val bf64 = recomputedBf.toDouble()
                var acc = 71.92 / bf64 + 0.0876
                acc *= w
                val d17 = acc + 0.5
                var d5 = (-1261.7 / bf64).toFloat().toDouble() - 2.88
                d5 *= h; d5 *= h
                var d6 = d17 + d5 / VFAL_DIV
                d6 += -1545.6 / bf64
                (5.9 + (d6 + 0.068 * age)).toInt().coerceIn(1, 30)
            }
        }

        val bonePct = boneMassKg * 100.0 / w
        val fatMassKg = (w * bf).toFloat()
        val fatFreeMassKg = (w + (fatMassKg / -100.0).toFloat()).toFloat()

        return DerivedComp(
            waterPercent = (100.0 - bf - bonePct - proteinRate).coerceIn(10.0, 85.0),
            skeletalMusclePercent = skeletalMusclePercent.coerceIn(10.0, 85.0),
            boneMassKg = boneMassKg.coerceIn(0.5f, 10f),
            visceralFatIndex = vfal,
            proteinPercent = proteinRate.toDouble().coerceIn(5.0, 40.0),
            fatFreeMassKg = fatFreeMassKg.coerceIn(1f, weightKg),
        )
    }

    private fun round1(v: Double): Double = Math.rint(v * 10.0) / 10.0
    private fun round2(v: Double): Double = Math.rint(v * 100.0) / 100.0
}
