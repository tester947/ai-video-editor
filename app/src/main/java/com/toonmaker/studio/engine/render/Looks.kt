package com.toonmaker.studio.engine.render

/** Colour looks as 3x3 RGB matrices (row-major). Used by the renderer and the filter thumbnails. */
object Looks {
    data class Look(val id: String, val title: String, val group: String, val m: FloatArray, val brightness: Float = 0f, val contrast: Float = 0f)

    private val I = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)

    fun saturation(s: Float): FloatArray {
        val lr = 0.2126f * (1 - s); val lg = 0.7152f * (1 - s); val lb = 0.0722f * (1 - s)
        return floatArrayOf(lr + s, lg, lb, lr, lg + s, lb, lr, lg, lb + s)
    }

    fun mul(a: FloatArray, b: FloatArray): FloatArray = FloatArray(9) { i ->
        val r = i / 3; val c = i % 3
        a[r * 3] * b[c] + a[r * 3 + 1] * b[3 + c] + a[r * 3 + 2] * b[6 + c]
    }

    private fun diag(r: Float, g: Float, b: Float) = floatArrayOf(r, 0f, 0f, 0f, g, 0f, 0f, 0f, b)
    private val SEPIA = floatArrayOf(0.393f, 0.769f, 0.189f, 0.349f, 0.686f, 0.168f, 0.272f, 0.534f, 0.131f)

    val ALL = listOf(
        Look("natural", "Original", "Filters", I),
        Look("vibrant", "Vibrant", "Filters", saturation(1.4f), contrast = 0.08f),
        Look("cinematic", "Cinematic", "Filters", mul(diag(1.06f, 1.0f, 0.95f), saturation(0.85f)), contrast = 0.18f),
        Look("warm", "Warm", "Filters", mul(diag(1.1f, 1.02f, 0.85f), saturation(1.1f))),
        Look("cool", "Cool", "Filters", mul(diag(0.9f, 1.0f, 1.12f), saturation(1.05f))),
        Look("vintage", "Vintage", "Filters", SEPIA, contrast = -0.05f),
        Look("black_white", "B&W", "Filters", saturation(0f), contrast = 0.12f),
        Look("moody", "Moody", "Filters", mul(diag(0.92f, 0.95f, 1.0f), saturation(0.7f)), brightness = -0.05f, contrast = 0.2f),
        Look("bright_clean", "Clear", "Filters", saturation(1.12f), brightness = 0.05f, contrast = 0.1f),
        Look("pastel", "Pastel", "Filters", saturation(0.7f), brightness = 0.1f, contrast = -0.12f),
        Look("teal_orange", "Teal & Orange", "LUTs", mul(floatArrayOf(1.12f, 0f, -0.05f, -0.02f, 1.02f, 0f, -0.08f, 0.05f, 1.1f), saturation(1.1f)), contrast = 0.15f),
        Look("film", "Film Stock", "LUTs", mul(diag(1.04f, 1.0f, 0.9f), saturation(0.9f)), contrast = 0.1f),
        Look("noir", "Noir", "LUTs", saturation(0f), brightness = -0.06f, contrast = 0.35f),
        Look("sunset", "Golden Hour", "LUTs", mul(diag(1.18f, 1.0f, 0.78f), saturation(1.15f))),
        Look("neon", "Neon Night", "LUTs", mul(diag(1.08f, 0.9f, 1.2f), saturation(1.5f)), contrast = 0.12f),
        Look("forest", "Forest", "LUTs", mul(diag(0.95f, 1.1f, 0.92f), saturation(1.1f))),
    )

    fun get(id: String) = ALL.firstOrNull { it.id == id } ?: ALL.first()

    /** Blend between identity and the look by [intensity], then apply extra saturation (-1..1). */
    fun matrix(id: String, intensity: Float, extraSaturation: Float = 0f): FloatArray {
        val l = get(id)
        val m = FloatArray(9) { I[it] + (l.m[it] - I[it]) * intensity }
        return if (extraSaturation != 0f) mul(saturation(1f + extraSaturation), m) else m
    }

    /** 3x3 row-major -> 4x4 column-major for Media3 RgbMatrix. */
    fun toGl(m: FloatArray): FloatArray = floatArrayOf(
        m[0], m[3], m[6], 0f,
        m[1], m[4], m[7], 0f,
        m[2], m[5], m[8], 0f,
        0f, 0f, 0f, 1f,
    )

    /** For Compose previews: 4x5 row-major ColorMatrix values. */
    fun toColorMatrix(m: FloatArray, brightness: Float = 0f, contrast: Float = 0f): FloatArray {
        val c = 1f + contrast
        val off = (brightness * 255f) + 128f * (1 - c)
        return floatArrayOf(
            m[0] * c, m[1] * c, m[2] * c, 0f, off,
            m[3] * c, m[4] * c, m[5] * c, 0f, off,
            m[6] * c, m[7] * c, m[8] * c, 0f, off,
            0f, 0f, 0f, 1f, 0f,
        )
    }
}
