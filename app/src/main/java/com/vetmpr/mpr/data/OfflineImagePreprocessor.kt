package com.vetmpr.mpr.data

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.util.Log
import kotlin.math.abs

/**
 * Memory-safe offline image preprocessing tailored for mobile photos of
 * Rajasthan Vet MPR printed tables and handwritten notebook pages:
 * - Adaptive shadow removal (local background illumination normalization)
 * - Auto-contrast + gentle unsharp mask (keeps thin blue/black pen strokes crisp)
 * - Automatic deskew from ML Kit line angles (crucial for 24/32-column grids)
 * - Manual 90° rotation helper
 */
object OfflineImagePreprocessor {
    private const val TAG = "OfflinePreprocessor"

    /** Rotates a bitmap clockwise by [degrees] (e.g. 90f, 180f, 270f). */
    fun rotate(src: Bitmap, degrees: Float): Bitmap {
        if (abs(degrees) < 0.5f) return src
        return try {
            val matrix = Matrix().apply { postRotate(degrees) }
            Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
        } catch (_: OutOfMemoryError) {
            src
        } catch (_: Exception) {
            src
        }
    }

    /**
     * Computes median tilt angle from ML Kit horizontal text line angles
     * and straightens the image when tilt is between 0.8° and 45°.
     */
    fun deskewIfNeeded(src: Bitmap, lineAngles: List<Float>): Bitmap {
        val reasonable = lineAngles
            .map { normalizeToHorizontal(it) }
            .filter { abs(it) in 0.8f..35f }
            .sorted()
        if (reasonable.size < 3) return src
        val medianAngle = reasonable[reasonable.size / 2]
        // Only rotate if line tilt is consistent (low spread)
        val q1 = reasonable[reasonable.size / 4]
        val q3 = reasonable[(reasonable.size * 3) / 4]
        if (abs(q3 - q1) > 10f) return src
        Log.d(TAG, "Auto-deskewing by ${-medianAngle} deg")
        return rotate(src, -medianAngle)
    }

    private fun normalizeToHorizontal(angle: Float): Float {
        var a = angle
        while (a > 90f) a -= 180f
        while (a < -90f) a += 180f
        return a
    }

    /**
     * Adaptive illumination normalization + gentle sharpening:
     * 1) Scales longest side to <= 2048px (safe memory on low-RAM phones).
     * 2) Computes a smooth local background map (coarse 1/24th downsample + box blur).
     * 3) Divides each pixel by its local background brightness -> completely removes
     *    phone/hand shadows on paper registers while preserving faint blue pen strokes!
     * 4) Applies gentle contrast stretch + mild unsharp mask.
     */
    fun enhanceForTableOcr(src: Bitmap, maxDim: Int = 2048): Bitmap {
        var working = src
        var ownsWorking = false
        return try {
            val maxSide = maxOf(src.width, src.height)
            if (maxSide > maxDim) {
                val ratio = maxDim.toFloat() / maxSide.toFloat()
                working = Bitmap.createScaledBitmap(
                    src,
                    (src.width * ratio).toInt().coerceAtLeast(1),
                    (src.height * ratio).toInt().coerceAtLeast(1),
                    true
                )
                ownsWorking = working !== src
            }
            val w = working.width
            val h = working.height
            if (w < 32 || h < 32) return working

            val pixels = IntArray(w * h)
            working.getPixels(pixels, 0, w, 0, 0, w, h)

            // Convert to luminance [0..255]
            val lum = IntArray(w * h)
            for (i in pixels.indices) {
                val c = pixels[i]
                lum[i] = ((Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000)
            }

            // Coarse local background illumination grid (eliminates shadows!)
            val step = 24
            val gw = (w + step - 1) / step
            val gh = (h + step - 1) / step
            val grid = IntArray(gw * gh)
            for (gy in 0 until gh) {
                val y0 = gy * step
                val y1 = minOf(h, y0 + step)
                for (gx in 0 until gw) {
                    val x0 = gx * step
                    val x1 = minOf(w, x0 + step)
                    // Use ~75th-percentile proxy (average of upper values) so ink doesn't darken background
                    var sum = 0
                    var count = 0
                    var maxV = 0
                    for (y in y0 until y1 step 4) {
                        val row = y * w
                        for (x in x0 until x1 step 4) {
                            val v = lum[row + x]
                            sum += v
                            count++
                            if (v > maxV) maxV = v
                        }
                    }
                    val avg = if (count > 0) sum / count else 200
                    grid[gy * gw + gx] = ((avg + maxV) / 2).coerceAtLeast(45)
                }
            }
            // Smooth background grid once (3x3 box filter)
            val smooth = IntArray(gw * gh)
            for (gy in 0 until gh) {
                for (gx in 0 until gw) {
                    var s = 0
                    var c = 0
                    for (dy in -1..1) {
                        val ny = gy + dy
                        if (ny !in 0 until gh) continue
                        for (dx in -1..1) {
                            val nx = gx + dx
                            if (nx !in 0 until gw) continue
                            s += grid[ny * gw + nx]
                            c++
                        }
                    }
                    smooth[gy * gw + gx] = (s / c.coerceAtLeast(1)).coerceAtLeast(45)
                }
            }

            // Divide by local illumination & push contrast
            val norm = IntArray(w * h)
            for (y in 0 until h) {
                val fy = (y.toFloat() / step).coerceAtMost((gh - 1).toFloat())
                val gy0 = fy.toInt()
                val gy1 = (gy0 + 1).coerceAtMost(gh - 1)
                val wy = fy - gy0
                val row = y * w
                for (x in 0 until w) {
                    val fx = (x.toFloat() / step).coerceAtMost((gw - 1).toFloat())
                    val gx0 = fx.toInt()
                    val gx1 = (gx0 + 1).coerceAtMost(gw - 1)
                    val wx = fx - gx0

                    val top = smooth[gy0 * gw + gx0] * (1f - wx) + smooth[gy0 * gw + gx1] * wx
                    val bot = smooth[gy1 * gw + gx0] * (1f - wx) + smooth[gy1 * gw + gx1] * wx
                    val bg = (top * (1f - wy) + bot * wy).coerceAtLeast(40f)

                    val ratio = (lum[row + x] / bg) * 238f
                    // Gentle ink-darkening curve
                    val v = ((ratio - 140f) * 1.28f + 140f).toInt().coerceIn(0, 255)
                    norm[row + x] = v
                }
            }

            // Mild unsharp pass (less aggressive than [0,-1,0,-1,5,-1,0,-1,0] to avoid noisy halos)
            for (y in 1 until h - 1) {
                val row = y * w
                for (x in 1 until w - 1) {
                    val idx = row + x
                    val center = norm[idx]
                    val avg4 = (norm[idx - w] + norm[idx + w] + norm[idx - 1] + norm[idx + 1]) shr 2
                    val sharp = (center + ((center - avg4) * 3) / 4).coerceIn(0, 255)
                    pixels[idx] = Color.rgb(sharp, sharp, sharp)
                }
            }
            for (x in 0 until w) {
                val topV = norm[x]
                val botV = norm[(h - 1) * w + x]
                pixels[x] = Color.rgb(topV, topV, topV)
                pixels[(h - 1) * w + x] = Color.rgb(botV, botV, botV)
            }
            for (y in 0 until h) {
                val lV = norm[y * w]
                val rV = norm[y * w + w - 1]
                pixels[y * w] = Color.rgb(lV, lV, lV)
                pixels[y * w + w - 1] = Color.rgb(rV, rV, rV)
            }

            val out = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
            if (ownsWorking && !working.isRecycled) working.recycle()
            out
        } catch (e: OutOfMemoryError) {
            Log.w(TAG, "OOM during preprocessing, returning original", e)
            if (ownsWorking && !working.isRecycled) {
                try { working.recycle() } catch (_: Exception) {}
            }
            src
        } catch (e: Exception) {
            Log.w(TAG, "Preprocessing failed, fallback", e)
            if (ownsWorking && working !== src) working else src
        }
    }
}
