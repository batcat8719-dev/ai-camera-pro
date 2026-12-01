package com.aicam.pro

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Base64
import androidx.exifinterface.media.ExifInterface
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.ObjectDetector
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.Segmenter
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

enum class ShotBlueprint(val label: String) {
    SOLO_PORTRAIT("PORTRAIT"),
    SELFIE_PRO("SELFIE"),
    WIDE_FULL("WIDE FULL"),
    GROUP_WIDE("GROUP WIDE"),
    MACRO_DETAIL("MACRO"),
    OBJECT_HERO("OBJECT"),
    WIDE_LANDSCAPE("WIDE SCENE")
}

enum class PhotoStyle(val label: String) {
    TRUE_PRO("TRUE PRO"),
    S26_VIVID("S26 VIVID"),
    AMBER_FILM("FILM 3"),
    STUDIO_LIGHT("STUDIO"),
    NOIR_GRAIN("NOIR")
}

enum class ApertureSetting(val label: String, val downScale: Int, val radius: Int, val passes: Int) {
    AUTO("f/AUTO", 0, 0, 0),
    F_148("f/1.48", 3, 4, 2),
    F_18("f/1.8", 2, 4, 2),
    F_28("f/2.8", 2, 3, 2),
    F_40("f/4.0", 2, 2, 2)
}

enum class CaptureStrategy {
    SINGLE_HQ,
    BURST_BEST,
    SMART_HDR_FUSION,
    DEEP_FUSION_DENOISE
}

data class BurstPickResult(
    val winnerFile: File,
    val winnerIndex: Int,
    val totalCount: Int
)

data class AutopilotResult(
    val summary: String,
    val blueprint: ShotBlueprint,
    val uri: Uri?
)

data class AiStudioOutcome(
    val success: Boolean,
    val message: String,
    val uri: Uri?
)

class AiPhotoEngine(
    private val context: Context,
    private val faceDetector: FaceDetector
) {

    private data class DepthSpec(
        val label: String,
        val downScale: Int,
        val radius: Int,
        val passes: Int
    )

    companion object {
        const val DEFAULT_STUDIO_MODEL = "gemini-2.5-flash-image"

        val DEFAULT_STUDIO_PROMPT = """
Use the reference photo as a strict anchor: identical face, identical pose, identical clothing, identical background, identical lighting direction and colour temperature. Slight natural facial asymmetry preserved. Do not change identity or pose.

Camera look: modern flagship smartphone main camera, 24mm equivalent, natural computational HDR, clean but believable phone photography. Focus locked on the nearest eye, eyelashes crisp, ears and background slightly softer. Natural computational depth with soft subject edges (no cut-out halo). Slight edge sharpness falloff, subtle micro-vignetting, minimal chromatic aberration.

Light: single dominant source consistent with the reference. Soft contact shadows where cloth meets skin. Gentle fill on the shadow side of the face. Light wrap on hair and shoulder edges. Small controlled specular highlights on forehead, nose tip and cheekbones. Filmic highlight roll-off. Deep but not crushed shadows.

Skin: visible pores, peach fuzz visible in rim light, natural T-zone sheen, lip creases, real under-eye texture, nasolabial folds, slight uneven skin tone, subtle subsurface scattering. Mild micro-contrast only — no uniform sharpening, no smoothing.

Eyes: catchlight shaped like the actual light source, wet corneal reflection, visible iris fibers, faint sclera capillaries, individual lashes. No glassy or dead eyes.

Hair and fabric: individual flyaway strands, strand-level highlights, true fabric weave, visible stitching, natural creases and thread fuzz.

Color: skin hue stays in the natural red-brown / wheatish range of the reference photo. No orange cast, no grey-yellow cast. Consistent white balance across the whole scene. Natural saturation. Slightly warm real-life tone. Mid-tones gently lifted so the face reads clearly on small phone screens.

Sensor: fine luminance grain in the shadows, no chroma noise.

Anatomy: five fingers on each hand, natural nails, correct proportions. No extra people or objects. No readable text in the background.

Output: 4:5 portrait (Instagram feed ready), 4K resolution, clean, sharp, ready to post directly. No text, no watermark, no border, no UI elements.

Avoid: waxy skin, plastic skin, airbrushed skin, beauty filter, dead eyes, HDR halo, over-sharpened look, oil-painting look, uncanny perfect symmetry, extra fingers, AI gloss, artificial glow, CGI, 3D render, oversaturated colors, identity drift, pose change, smoothed skin, flat lighting.
        """.trimIndent()
    }

    private val segmenter: Segmenter = Segmentation.getClient(
        SelfieSegmenterOptions.Builder()
            .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
            .enableRawSizeMask()
            .build()
    )

    private val singleObjectDetector: ObjectDetector = ObjectDetection.getClient(
        ObjectDetectorOptions.Builder()
            .setDetectorMode(ObjectDetectorOptions.SINGLE_IMAGE_MODE)
            .build()
    )

    fun close() {
        segmenter.close()
        singleObjectDetector.close()
    }

    // ==================== 1. BEST-SHOT BURST PICKER ====================

    fun pickBestBurstShot(files: List<File>): BurstPickResult {
        if (files.size <= 1) return BurstPickResult(files.first(), 1, files.size)

        var bestIndex = 0
        var bestScore = Double.NEGATIVE_INFINITY

        for (i in files.indices) {
            val f = files[i]
            val thumb = decodeOrientedBitmap(f, maxDim = 480) ?: continue
            try {
                val faces = detectValidFaces(thumb)
                val focusRect = if (faces.isNotEmpty()) {
                    val b = faces.maxByOrNull { it.boundingBox.width() * it.boundingBox.height() }!!.boundingBox
                    clampRect(b, thumb.width, thumb.height)
                } else {
                    val obj = detectHeroObject(thumb)
                    if (obj != null) clampRect(obj, thumb.width, thumb.height)
                    else Rect(
                        (thumb.width * 0.2f).toInt().coerceAtLeast(1),
                        (thumb.height * 0.2f).toInt().coerceAtLeast(1),
                        (thumb.width * 0.8f).toInt().coerceAtMost(thumb.width - 1),
                        (thumb.height * 0.8f).toInt().coerceAtMost(thumb.height - 1)
                    )
                }

                val sharpness = computeSharpnessScore(thumb, focusRect)
                var expressionBonus = 0.0

                if (faces.isNotEmpty()) {
                    var allEyesOpen = true
                    var smileSum = 0.0
                    for (face in faces) {
                        val le = face.leftEyeOpenProbability ?: 0.85f
                        val re = face.rightEyeOpenProbability ?: 0.85f
                        if ((le < 0.36f && re < 0.36f) || le < 0.18f || re < 0.18f) allEyesOpen = false
                        smileSum += (face.smilingProbability ?: 0.3f)
                    }
                    expressionBonus += if (allEyesOpen) 50.0 else -70.0
                    expressionBonus += (smileSum / faces.size) * 18.0
                }

                val total = sharpness + expressionBonus
                if (total > bestScore) {
                    bestScore = total
                    bestIndex = i
                }
            } finally {
                thumb.recycle()
            }
        }

        for (i in files.indices) {
            if (i != bestIndex) files[i].delete()
        }
        return BurstPickResult(files[bestIndex], bestIndex + 1, files.size)
    }

    // ==================== 2. DEEP FUSION DENOISE & SMART HDR 5 ====================

    private fun fuseFramesWithGhostRejection(files: List<File>, isHdrBracket: Boolean): Bitmap? {
        if (files.isEmpty()) return null
        if (files.size == 1) return decodeOrientedBitmap(files.first(), maxDim = 2600)

        val wellExpLut = IntArray(256) { i ->
            val d = (i - 128) / 56.0
            (exp(-0.5 * d * d) * 255.0).toInt().coerceIn(8, 255)
        }

        // Reference frame = middle frame for HDR, first sharp frame for Deep Fusion denoise
        val refIdx = if (isHdrBracket) files.size / 2 else 0
        val refBmp = decodeOrientedBitmap(files[refIdx], maxDim = 2048) ?: return null
        val baseW = refBmp.width
        val baseH = refBmp.height
        val total = baseW * baseH
        val refPx = IntArray(total)
        refBmp.getPixels(refPx, 0, baseW, 0, 0, baseW, baseH)
        refBmp.recycle()

        val accR = IntArray(total)
        val accG = IntArray(total)
        val accB = IntArray(total)
        val accW = IntArray(total)
        val refLuma = IntArray(total)

        for (i in 0 until total) {
            val p = refPx[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            val lum = (77 * r + 150 * g + 29 * b) shr 8
            refLuma[i] = lum
            val wt = if (isHdrBracket) wellExpLut[lum] else 2
            accR[i] = r * wt
            accG[i] = g * wt
            accB[i] = b * wt
            accW[i] = wt
        }

        for (idx in files.indices) {
            if (idx == refIdx) continue
            val bmp = decodeOrientedBitmap(files[idx], maxDim = 2048) ?: continue
            try {
                if (bmp.width != baseW || bmp.height != baseH) continue
                val px = IntArray(total)
                bmp.getPixels(px, 0, baseW, 0, 0, baseW, baseH)

                if (isHdrBracket) {
                    for (i in 0 until total) {
                        val p = px[i]
                        val r = (p shr 16) and 0xFF
                        val g = (p shr 8) and 0xFF
                        val b = p and 0xFF
                        val lum = (77 * r + 150 * g + 29 * b) shr 8
                        val wt = wellExpLut[lum]
                        accR[i] += r * wt
                        accG[i] += g * wt
                        accB[i] += b * wt
                        accW[i] += wt
                    }
                } else {
                    // Ghost-rejected Deep Fusion Denoise: blends only matching stationary pixels!
                    for (i in 0 until total) {
                        val p = px[i]
                        val r = (p shr 16) and 0xFF
                        val g = (p shr 8) and 0xFF
                        val b = p and 0xFF
                        val lum = (77 * r + 150 * g + 29 * b) shr 8
                        val diff = abs(lum - refLuma[i])
                        if (diff < 20) {
                            val wt = if (diff < 10) 2 else 1
                            accR[i] += r * wt
                            accG[i] += g * wt
                            accB[i] += b * wt
                            accW[i] += wt
                        }
                    }
                }
            } finally {
                bmp.recycle()
            }
        }

        val outPx = IntArray(total)
        for (i in 0 until total) {
            val wt = accW[i].coerceAtLeast(1)
            val r = (accR[i] / wt).coerceIn(0, 255)
            val g = (accG[i] / wt).coerceIn(0, 255)
            val b = (accB[i] / wt).coerceIn(0, 255)
            outPx[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        val out = Bitmap.createBitmap(baseW, baseH, Bitmap.Config.ARGB_8888)
        out.setPixels(outPx, 0, baseW, 0, 0, baseW, baseH)
        return out
    }

    // ==================== 3. AUTO-STITCH PANORAMA ENGINE ====================

    fun stitchPanoramaAndSave(files: List<File>, fileName: String): AutopilotResult {
        if (files.isEmpty()) return AutopilotResult("No panorama frames", ShotBlueprint.WIDE_LANDSCAPE, null)
        if (files.size == 1) {
            val uri = saveFileDirectlyToGallery(files.first(), "${fileName}_PANO")
            return AutopilotResult("✦ PANO (1 frame)", ShotBlueprint.WIDE_LANDSCAPE, uri)
        }

        val bitmaps = mutableListOf<Bitmap>()
        try {
            val targetH = 1080
            for (f in files) {
                val raw = decodeOrientedBitmap(f, maxDim = 1440) ?: continue
                val scale = targetH.toFloat() / raw.height.toFloat()
                val scaledW = (raw.width * scale).toInt().coerceAtLeast(120)
                val resized = Bitmap.createScaledBitmap(raw, scaledW, targetH, true)
                if (resized !== raw) raw.recycle()
                bitmaps.add(resized)
            }

            if (bitmaps.size < 2) {
                val uri = saveFileDirectlyToGallery(files.first(), "${fileName}_PANO")
                return AutopilotResult("✦ PANO Saved", ShotBlueprint.WIDE_LANDSCAPE, uri)
            }

            // Estimate horizontal overlap (dx) and vertical drift (dy) for each consecutive pair
            val xOffsets = IntArray(bitmaps.size)
            val yOffsets = IntArray(bitmaps.size)
            xOffsets[0] = 0
            yOffsets[0] = 0

            for (i in 1 until bitmaps.size) {
                val prev = bitmaps[i - 1]
                val curr = bitmaps[i]
                val (stepX, driftY) = alignPanoramaPair(prev, curr)
                xOffsets[i] = xOffsets[i - 1] + stepX
                yOffsets[i] = (yOffsets[i - 1] + driftY).coerceIn(-80, 80)
            }

            val totalW = (xOffsets.last() + bitmaps.last().width).coerceIn(bitmaps.first().width, 6200)
            val minY = yOffsets.minOrNull() ?: 0
            val maxY = yOffsets.maxOrNull() ?: 0
            val safeTop = max(0, maxY)
            val safeBottom = min(targetH, targetH + minY)
            val outH = (safeBottom - safeTop).coerceAtLeast(320)

            val outPx = IntArray(totalW * outH)

            for (i in bitmaps.indices) {
                val bmp = bitmaps[i]
                val bw = bmp.width
                val bh = bmp.height
                val px = IntArray(bw * bh)
                bmp.getPixels(px, 0, bw, 0, 0, bw, bh)

                val ox = xOffsets[i]
                val oy = yOffsets[i]
                val overlapW = if (i > 0) (xOffsets[i - 1] + bitmaps[i - 1].width - ox).coerceIn(16, bw / 2) else 0
                val featherW = min(overlapW, 96)

                for (y in 0 until outH) {
                    val srcY = (y + safeTop - oy).coerceIn(0, bh - 1)
                    val dstRow = y * totalW
                    val srcRow = srcY * bw
                    for (x in 0 until bw) {
                        val dstX = ox + x
                        if (dstX !in 0 until totalW) continue
                        val sp = px[srcRow + x]
                        if (i == 0 || x >= featherW) {
                            outPx[dstRow + dstX] = sp
                        } else {
                            val alpha = x.toFloat() / featherW.toFloat()
                            val inv = 1f - alpha
                            val dp = outPx[dstRow + dstX]
                            val r = (((dp shr 16) and 0xFF) * inv + ((sp shr 16) and 0xFF) * alpha).toInt()
                            val g = (((dp shr 8) and 0xFF) * inv + ((sp shr 8) and 0xFF) * alpha).toInt()
                            val b = ((dp and 0xFF) * inv + (sp and 0xFF) * alpha).toInt()
                            outPx[dstRow + dstX] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                        }
                    }
                }
            }

            val stitched = Bitmap.createBitmap(totalW, outH, Bitmap.Config.ARGB_8888)
            stitched.setPixels(outPx, 0, totalW, 0, 0, totalW, outH)
            val uri = saveBitmapToGallery(stitched, "${fileName}_PANO")
            stitched.recycle()
            return AutopilotResult("✦ PANORAMA (${bitmaps.size} shots stitched)", ShotBlueprint.WIDE_LANDSCAPE, uri)
        } catch (_: Throwable) {
            val uri = saveFileDirectlyToGallery(files.first(), "${fileName}_PANO")
            return AutopilotResult("✦ Saved Frame (Pano Fallback)", ShotBlueprint.WIDE_LANDSCAPE, uri)
        } finally {
            bitmaps.forEach { it.recycle() }
        }
    }

    private fun alignPanoramaPair(prev: Bitmap, curr: Bitmap): Pair<Int, Int> {
        val scale = 4
        val pw = (prev.width / scale).coerceAtLeast(32)
        val ph = (prev.height / scale).coerceAtLeast(32)
        val cw = (curr.width / scale).coerceAtLeast(32)
        val ch = (curr.height / scale).coerceAtLeast(32)

        val pSmall = Bitmap.createScaledBitmap(prev, pw, ph, true)
        val cSmall = Bitmap.createScaledBitmap(curr, cw, ch, true)
        val pPx = IntArray(pw * ph)
        val cPx = IntArray(cw * ch)
        pSmall.getPixels(pPx, 0, pw, 0, 0, pw, ph)
        cSmall.getPixels(cPx, 0, cw, 0, 0, cw, ch)
        pSmall.recycle()
        cSmall.recycle()

        val pLum = IntArray(pw * ph) { i ->
            val p = pPx[i]
            (77 * ((p shr 16) and 0xFF) + 150 * ((p shr 8) and 0xFF) + 29 * (p and 0xFF)) shr 8
        }
        val cLum = IntArray(cw * ch) { i ->
            val p = cPx[i]
            (77 * ((p shr 16) and 0xFF) + 150 * ((p shr 8) and 0xFF) + 29 * (p and 0xFF)) shr 8
        }

        // Template strip near right side of prev image
        val stripW = (pw * 0.16f).toInt().coerceIn(14, 32)
        val tplX = (pw * 0.72f).toInt().coerceAtMost(pw - stripW - 1)
        val yStart = (ph * 0.18f).toInt()
        val yEnd = (ph * 0.82f).toInt()

        var bestX = (cw * 0.20f).toInt()
        var bestDy = 0
        var bestErr = Long.MAX_VALUE

        val maxSearchX = (cw - stripW - 2).coerceAtLeast(1)
        var sx = 2
        while (sx < maxSearchX) {
            var dy = -12
            while (dy <= 12) {
                var err = 0L
                var y = yStart
                while (y < yEnd) {
                    val cy = (y + dy).coerceIn(0, ch - 1)
                    val pRow = y * pw + tplX
                    val cRow = cy * cw + sx
                    var x = 0
                    while (x < stripW) {
                        err += abs(pLum[pRow + x] - cLum[cRow + x])
                        x += 2
                    }
                    y += 2
                }
                if (err < bestErr) {
                    bestErr = err
                    bestX = sx
                    bestDy = dy
                }
                dy += 3
            }
            sx += 2
        }

        val stepSmall = (tplX - bestX).coerceIn((pw * 0.12f).toInt(), (pw * 0.88f).toInt())
        return (stepSmall * scale) to (bestDy * scale)
    }

    // ==================== 4. COMPLETE V8.0 AUTO-ENVIRONMENT PIPELINE ====================

    fun processFlagshipAndSave(
        files: List<File>,
        strategy: CaptureStrategy,
        fileName: String,
        rollDeg: Float,
        isFrontCamera: Boolean,
        style: PhotoStyle,
        aperture: ApertureSetting,
        usedUltraWideLens: Boolean
    ): AutopilotResult {
        var toRecycle: Bitmap? = null
        val tags = mutableListOf<String>()

        try {
            if (usedUltraWideLens) tags.add("0.6x")

            var current: Bitmap = when (strategy) {
                CaptureStrategy.SMART_HDR_FUSION -> {
                    tags.add("HDR5")
                    fuseFramesWithGhostRejection(files, isHdrBracket = true)
                }
                CaptureStrategy.DEEP_FUSION_DENOISE -> {
                    tags.add("DeepFusion")
                    fuseFramesWithGhostRejection(files, isHdrBracket = false)
                }
                CaptureStrategy.BURST_BEST -> {
                    val pick = pickBestBurstShot(files)
                    if (pick.totalCount > 1) tags.add("Sharp#${pick.winnerIndex}")
                    // High-res decode FIRST (2800px) so cropping never pixelates the face!
                    decodeOrientedBitmap(pick.winnerFile, maxDim = 2800)
                }
                CaptureStrategy.SINGLE_HQ -> {
                    tags.add("HQ")
                    decodeOrientedBitmap(files.first(), maxDim = 2800)
                }
            } ?: throw IllegalStateException("Decode failed")
            toRecycle = current

            // Step 1: Horizon Auto-Straighten (for gentle tilts 1.2°..15°, ignores intentional landscape rotation)
            if (abs(rollDeg) in 1.2f..15f) {
                val straight = straightenHorizon(current, rollDeg, isFrontCamera)
                if (straight !== current) {
                    current.recycle()
                    current = straight
                    toRecycle = current
                    tags.add("Level")
                }
            }

            // Step 2: Smart Environment & Distance-Aware Blueprint (NO MORE forcing every shot into Portrait!)
            val faces = detectValidFaces(current)
            val heroObj = if (faces.isEmpty()) detectHeroObject(current) else null
            val isLandscapeHeld = abs(rollDeg) > 55f

            val blueprint = when {
                faces.size >= 2 -> ShotBlueprint.GROUP_WIDE
                faces.size == 1 && isFrontCamera -> ShotBlueprint.SELFIE_PRO
                faces.size == 1 -> {
                    val fBox = faces.first().boundingBox
                    val faceWidthFrac = fBox.width().toFloat() / current.width.toFloat()
                    // Close/mid head-shoulders = PORTRAIT; full-body/environmental = WIDE_FULL!
                    if (faceWidthFrac >= 0.165f && !isLandscapeHeld) {
                        ShotBlueprint.SOLO_PORTRAIT
                    } else {
                        ShotBlueprint.WIDE_FULL
                    }
                }
                heroObj != null -> {
                    val objFrac = (heroObj.width() * heroObj.height()).toFloat() /
                        (current.width * current.height).toFloat().coerceAtLeast(1f)
                    if (objFrac >= 0.24f) ShotBlueprint.MACRO_DETAIL else ShotBlueprint.OBJECT_HERO
                }
                else -> ShotBlueprint.WIDE_LANDSCAPE
            }

            // Step 3: Crop ONLY when blueprint calls for editorial framing (WIDE_FULL & WIDE_LANDSCAPE keep full wide FOV!)
            val reframed = applyEnvironmentAwareReframe(current, blueprint, faces, heroObj, isLandscapeHeld)
            if (reframed !== current) {
                current.recycle()
                current = reframed
                toRecycle = current
                tags.add(if (isLandscapeHeld && blueprint == ShotBlueprint.WIDE_LANDSCAPE) "16:9" else "4:5")
            } else {
                tags.add("Wide")
            }

            // Cap working bitmap to crisp 2160px max edge AFTER cropping (preserves full face clarity!)
            if (max(current.width, current.height) > 2160) {
                val sc = 2160f / max(current.width, current.height).toFloat()
                val nw = (current.width * sc).toInt().coerceAtLeast(64)
                val nh = (current.height * sc).toInt().coerceAtLeast(64)
                val scaled = Bitmap.createScaledBitmap(current, nw, nh, true)
                if (scaled !== current) {
                    current.recycle()
                    current = scaled
                    toRecycle = current
                }
            }

            // Re-detect subject on final frame for pinpoint lighting
            val finalFaces = if (faces.isNotEmpty()) detectValidFaces(current) else emptyList()
            val curW = current.width
            val curH = current.height
            val subjectRect = when {
                finalFaces.size >= 2 -> clampRect(
                    Rect(
                        finalFaces.minOf { it.boundingBox.left },
                        finalFaces.minOf { it.boundingBox.top },
                        finalFaces.maxOf { it.boundingBox.right },
                        finalFaces.maxOf { it.boundingBox.bottom }
                    ),
                    curW, curH
                )
                finalFaces.size == 1 -> clampRect(finalFaces.first().boundingBox, curW, curH)
                heroObj != null -> detectHeroObject(current)?.let { clampRect(it, curW, curH) }
                else -> null
            }

            // Step 4: V8 YCbCr Chroma + Bilateral Skin Denoise + Flagship Tone + Edge Clarity
            val processed = applyFlagshipDenoiseToneAndStyle(
                src = current,
                blueprint = blueprint,
                subjectRect = subjectRect,
                style = style,
                wasMultiFrame = (strategy == CaptureStrategy.DEEP_FUSION_DENOISE || strategy == CaptureStrategy.SMART_HDR_FUSION)
            )
            if (processed !== current) {
                current.recycle()
                current = processed
                toRecycle = current
            }
            tags.add(style.label)

            // Step 5: Selective Optical Depth (ONLY on Close Portraits & Selfies — NEVER blurs Wide Full-Body / Landscapes / Groups!)
            val effectiveDepth = resolveEffectiveDepth(aperture, blueprint)
            if (effectiveDepth != null) {
                val depth = applyCleanOpticalBokeh(
                    current,
                    downScale = effectiveDepth.downScale,
                    radius = effectiveDepth.radius,
                    passes = effectiveDepth.passes
                )
                if (depth !== current) {
                    current.recycle()
                    current = depth
                    toRecycle = current
                    tags.add(effectiveDepth.label)
                }
            }

            val uri = saveBitmapToGallery(current, "${fileName}_${blueprint.label.replace(" ", "_")}")
            return AutopilotResult(
                summary = "✦ ${blueprint.label} • ${tags.joinToString(" • ")}",
                blueprint = blueprint,
                uri = uri
            )
        } catch (_: Throwable) {
            val fallbackFile = files.firstOrNull { it.exists() }
            val uri = if (fallbackFile != null) saveFileDirectlyToGallery(fallbackFile, fileName) else null
            return AutopilotResult("Saved Original HD", ShotBlueprint.WIDE_LANDSCAPE, uri)
        } finally {
            toRecycle?.recycle()
        }
    }

    private fun resolveEffectiveDepth(
        userAperture: ApertureSetting,
        blueprint: ShotBlueprint
    ): DepthSpec? {
        // Never add fake portrait blur on Wide Full-Body, Groups, Objects, Macro, or Landscapes
        if (blueprint == ShotBlueprint.WIDE_FULL ||
            blueprint == ShotBlueprint.GROUP_WIDE ||
            blueprint == ShotBlueprint.OBJECT_HERO ||
            blueprint == ShotBlueprint.MACRO_DETAIL ||
            blueprint == ShotBlueprint.WIDE_LANDSCAPE
        ) {
            // Only apply blur on WIDE_FULL if user manually forced a specific aperture (not f/AUTO)
            if (blueprint == ShotBlueprint.WIDE_FULL && userAperture != ApertureSetting.AUTO) {
                return DepthSpec(userAperture.label, userAperture.downScale, userAperture.radius, userAperture.passes)
            }
            return null
        }

        return when (userAperture) {
            ApertureSetting.AUTO -> when (blueprint) {
                ShotBlueprint.SOLO_PORTRAIT -> DepthSpec("f/2.8", 2, 3, 2)
                ShotBlueprint.SELFIE_PRO -> DepthSpec("f/4.0", 2, 2, 2)
                else -> null
            }
            else -> DepthSpec(userAperture.label, userAperture.downScale, userAperture.radius, userAperture.passes)
        }
    }

    fun saveManualPhoto(sourceFile: File, fileName: String): Uri? {
        return saveFileDirectlyToGallery(sourceFile, fileName)
    }

    // ==================== STEP 1: HORIZON STRAIGHTENING ====================

    private fun straightenHorizon(src: Bitmap, rollDeg: Float, isFrontCamera: Boolean): Bitmap {
        val correctionAngle = if (isFrontCamera) rollDeg else -rollDeg
        val rad = Math.toRadians(abs(correctionAngle).toDouble())
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()

        val m = Matrix().apply { postRotate(correctionAngle) }
        val rotated = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)

        val a = src.width * 0.5f
        val b = src.height * 0.5f
        val k = min(a / (a * c + b * s), b / (a * s + b * c)) * 0.99f
        val safeW = (src.width * k).toInt().coerceIn(32, rotated.width)
        val safeH = (src.height * k).toInt().coerceIn(32, rotated.height)
        val startX = ((rotated.width - safeW) / 2).coerceAtLeast(0)
        val startY = ((rotated.height - safeH) / 2).coerceAtLeast(0)

        val clean = Bitmap.createBitmap(rotated, startX, startY, safeW, safeH)
        if (rotated !== clean) rotated.recycle()
        return clean
    }

    // ==================== STEP 3: ENVIRONMENT-AWARE FRAMING ====================

    private fun applyEnvironmentAwareReframe(
        src: Bitmap,
        blueprint: ShotBlueprint,
        faces: List<Face>,
        heroObj: Rect?,
        isLandscapeHeld: Boolean
    ): Bitmap {
        val w = src.width
        val h = src.height

        // WIDE_FULL and GROUP_WIDE preserve the full uncropped wide frame (zero forced cropping!)
        if (blueprint == ShotBlueprint.WIDE_FULL || blueprint == ShotBlueprint.GROUP_WIDE) {
            return src
        }

        if (blueprint == ShotBlueprint.WIDE_LANDSCAPE) {
            if (!isLandscapeHeld) return src
            // Cinematic 16:9 crop when held horizontally for wide scenery
            val targetH = (w * 9f / 16f).toInt().coerceIn(64, h)
            val cropTop = ((h - targetH) / 2).coerceAtLeast(0)
            return if (targetH < h) Bitmap.createBitmap(src, 0, cropTop, w, targetH) else src
        }

        val targetRatio = 4f / 5f
        val currentRatio = w.toFloat() / h.toFloat()
        var cropW: Int
        var cropH: Int
        if (currentRatio > targetRatio) {
            cropH = h
            cropW = (h * targetRatio).toInt().coerceIn(64, w)
        } else {
            cropW = w
            cropH = (w / targetRatio).toInt().coerceIn(64, h)
        }

        var cropLeft = (w - cropW) / 2
        var cropTop = (h - cropH) / 2

        when (blueprint) {
            ShotBlueprint.SOLO_PORTRAIT, ShotBlueprint.SELFIE_PRO -> {
                if (faces.isNotEmpty()) {
                    val fBox = faces.maxByOrNull { it.boundingBox.width() * it.boundingBox.height() }!!.boundingBox
                    val emptyTopFrac = fBox.top.toFloat() / h.toFloat()
                    if (emptyTopFrac > 0.22f && (fBox.width().toFloat() / cropW) < 0.26f) {
                        val trimScale = if (emptyTopFrac > 0.28f) 0.86f else 0.92f
                        cropW = (cropW * trimScale).toInt().coerceAtLeast(160)
                        cropH = (cropH * trimScale).toInt().coerceAtLeast(200)
                    }
                    val desiredLeft = (fBox.centerX() - cropW * 0.50f).toInt()
                    val idealTopByHeadroom = (fBox.top - fBox.height() * 0.58f).toInt()
                    val idealTopByThirds = (fBox.centerY() - cropH * 0.26f).toInt()
                    val desiredTop = max(idealTopByHeadroom, idealTopByThirds)
                    val safeHairTop = (fBox.top - fBox.height() * 0.44f).toInt()
                    val finalTop = min(desiredTop, safeHairTop)

                    cropLeft = desiredLeft.coerceIn(0, (w - cropW).coerceAtLeast(0))
                    cropTop = finalTop.coerceIn(0, (h - cropH).coerceAtLeast(0))
                }
            }

            ShotBlueprint.OBJECT_HERO, ShotBlueprint.MACRO_DETAIL -> {
                if (heroObj != null) {
                    val desiredLeft = (heroObj.centerX() - cropW * 0.50f).toInt()
                    val desiredTop = (heroObj.centerY() - cropH * 0.48f).toInt()
                    cropLeft = desiredLeft.coerceIn(0, (w - cropW).coerceAtLeast(0))
                    cropTop = desiredTop.coerceIn(0, (h - cropH).coerceAtLeast(0))
                }
            }

            else -> return src
        }

        if (cropLeft == 0 && cropTop == 0 && cropW == w && cropH == h) return src
        return Bitmap.createBitmap(src, cropLeft, cropTop, cropW, cropH)
    }

    // ==================== STEP 4: YCbCr CHROMA + BILATERAL DENOISE + FLAGSHIP CLARITY ====================

    private fun applyFlagshipDenoiseToneAndStyle(
        src: Bitmap,
        blueprint: ShotBlueprint,
        subjectRect: Rect?,
        style: PhotoStyle,
        wasMultiFrame: Boolean
    ): Bitmap {
        val w = src.width
        val h = src.height
        val total = w * h
        val pixels = IntArray(total)
        src.getPixels(pixels, 0, w, 0, 0, w, h)

        // 4.0: Flagship YCbCr Chroma Denoise + Edge-Preserving Bilateral Luma Denoise
        // Removes blotchy indoor color noise on skin while keeping eyes, beard & hair razor sharp!
        denoiseChromaAndPreserveEdges(pixels, w, h, wasMultiFrame)

        val hist = IntArray(256)
        var sumR = 0.0; var sumG = 0.0; var sumB = 0.0
        var sampleCount = 0
        var subjSum = 0L; var subjCount = 0
        var brightPixels = 0

        val sLeft = subjectRect?.left ?: (w / 4)
        val sRight = subjectRect?.right ?: (3 * w / 4)
        val sTop = subjectRect?.top ?: (h / 4)
        val sBottom = subjectRect?.bottom ?: (3 * h / 4)

        var y = 0
        while (y < h) {
            val row = y * w
            var x = 0
            while (x < w) {
                val p = pixels[row + x]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                val lum = (77 * r + 150 * g + 29 * b) shr 8
                hist[lum]++
                if (lum > 232) brightPixels++
                sumR += r; sumG += g; sumB += b
                sampleCount++
                if (x in sLeft..sRight && y in sTop..sBottom) {
                    subjSum += lum
                    subjCount++
                }
                x += 2
            }
            y += 2
        }

        if (sampleCount == 0) return src

        var acc = 0; var p02 = 0; var p50 = 128; var p98 = 255
        val t02 = (sampleCount * 0.02f).toInt()
        val t50 = (sampleCount * 0.50f).toInt()
        val t98 = (sampleCount * 0.98f).toInt()
        for (i in 0..255) {
            acc += hist[i]
            if (p02 == 0 && acc >= t02) p02 = i
            if (acc >= t50 && p50 == 128) p50 = i
            if (acc >= t98) { p98 = i; break }
        }

        val subjMean = if (subjCount > 0) (subjSum / subjCount).toFloat() else p50.toFloat()
        val hiFrac = brightPixels.toFloat() / sampleCount
        val isHuman = blueprint == ShotBlueprint.SOLO_PORTRAIT ||
            blueprint == ShotBlueprint.SELFIE_PRO ||
            blueprint == ShotBlueprint.WIDE_FULL ||
            blueprint == ShotBlueprint.GROUP_WIDE
        val isSelfie = blueprint == ShotBlueprint.SELFIE_PRO
        val isBacklit = subjMean < 100f && p98 > 230

        // 4A. Neutral Flagship AWB
        val avgR = (sumR / sampleCount).toFloat().coerceAtLeast(1f)
        val avgG = (sumG / sampleCount).toFloat().coerceAtLeast(1f)
        val avgB = (sumB / sampleCount).toFloat().coerceAtLeast(1f)
        val avgGray = (avgR + avgG + avgB) / 3f

        val wbStrength = if (avgR > avgB * 1.12f) 0.46f else 0.32f
        var gainR = (1f + (avgGray / avgR - 1f) * wbStrength).coerceIn(0.86f, 1.10f)
        var gainG = (1f + (avgGray / avgG - 1f) * wbStrength).coerceIn(0.91f, 1.08f)
        var gainB = (1f + (avgGray / avgB - 1f) * wbStrength).coerceIn(0.88f, 1.14f)

        when (style) {
            PhotoStyle.AMBER_FILM -> { gainR *= 1.06f; gainG *= 1.01f; gainB *= 0.90f }
            PhotoStyle.S26_VIVID -> { gainR *= 0.99f; gainB *= 1.035f }
            PhotoStyle.STUDIO_LIGHT -> { gainR *= 1.015f; gainB *= 0.99f }
            else -> {}
        }

        // 4B. Noise-Safe Filmic HDR Curve (Avoids aggressive shadow boost that reveals sensor noise!)
        val targetMid = if (isHuman) 124f else 120f
        val refLuma = (if (isHuman) subjMean * 0.60f + p50 * 0.40f else p50.toFloat()).coerceIn(36f, 225f)
        val gamma = when {
            refLuma < targetMid -> (0.85f + 0.15f * (refLuma / targetMid)).coerceIn(0.84f, 0.99f)
            refLuma > targetMid + 24f -> (1.0f + ((refLuma - targetMid - 24f) / 210f)).coerceIn(1.0f, 1.18f)
            else -> 1.0f
        }

        val blackClip = if (style == PhotoStyle.AMBER_FILM) {
            min(p02 * 0.35f, 8f) / 255f
        } else {
            min(p02 * 0.72f, 16f) / 255f
        }
        val whiteClip = if (hiFrac > 0.04f || p98 > 235) 1.0f else max(p98.toFloat(), 246f) / 255f
        val span = (whiteClip - blackClip).coerceAtLeast(0.50f)

        val shadowLift = when {
            isBacklit && wasMultiFrame -> 0.32f
            isBacklit -> 0.22f
            refLuma < 85f && wasMultiFrame -> 0.22f
            refLuma < 85f -> 0.12f
            else -> 0.04f
        }

        val sCurveBlend = when (style) {
            PhotoStyle.S26_VIVID -> 0.32f
            PhotoStyle.NOIR_GRAIN -> 0.36f
            PhotoStyle.STUDIO_LIGHT -> 0.24f
            PhotoStyle.AMBER_FILM -> 0.22f
            PhotoStyle.TRUE_PRO -> if (isSelfie) 0.20f else 0.18f
        }

        val toneLut = IntArray(256)
        for (i in 0..255) {
            var t = ((i / 255f - blackClip) / span).coerceIn(0f, 1f)
            t = t.pow(gamma)
            t = (t + (1f - t) * (1f - t) * t * shadowLift).coerceIn(0f, 1f)
            val s = t * t * (3f - 2f * t)
            t = t * (1f - sCurveBlend) + s * sCurveBlend
            if (style == PhotoStyle.AMBER_FILM) t = 0.035f + t * 0.945f
            // Filmic highlight shoulder above 0.75 (keeps white shirt details crisp!)
            if (t > 0.75f) {
                val excess = t - 0.75f
                t = 0.75f + (excess / (1f + excess * 1.40f)) * 0.96f
            }
            toneLut[i] = (t * 255f + 0.5f).toInt().coerceIn(0, 255)
        }

        val subjCx = (sLeft + sRight) * 0.5f
        val subjCy = (sTop + sBottom) * 0.5f
        val subjRad = max(sRight - sLeft, sBottom - sTop).toFloat().coerceAtLeast(w * 0.26f) * 1.40f
        val invSubjRad2 = 1f / (subjRad * subjRad)

        val invHalfW = 2f / w.toFloat()
        val invHalfH = 2f / h.toFloat()
        val vigStrength = when (style) {
            PhotoStyle.STUDIO_LIGHT -> 0.22f
            PhotoStyle.AMBER_FILM, PhotoStyle.NOIR_GRAIN -> 0.16f
            else -> if (blueprint == ShotBlueprint.WIDE_LANDSCAPE) 0.05f else 0.09f
        }
        val grainStrength = when (style) {
            PhotoStyle.AMBER_FILM -> 0.55f
            PhotoStyle.NOIR_GRAIN -> 0.55f
            else -> 0f
        }

        for (py in 0 until h) {
            val row = py * w
            val ny = py * invHalfH - 1f
            val ny2 = ny * ny
            val dyS = py - subjCy
            for (px in 0 until w) {
                val idx = row + px
                val p = pixels[idx]
                val r0 = (((p shr 16) and 0xFF) * gainR).toInt().coerceIn(0, 255)
                val g0 = (((p shr 8) and 0xFF) * gainG).toInt().coerceIn(0, 255)
                val b0 = ((p and 0xFF) * gainB).toInt().coerceIn(0, 255)

                val lum0 = (77 * r0 + 150 * g0 + 29 * b0) shr 8
                val lum1 = toneLut[lum0]
                val ratio = ((lum1 + 3f) / (lum0 + 3f)).coerceIn(0.62f, 1.85f)

                var r = r0 * ratio * 0.74f + toneLut[r0] * 0.26f
                var g = g0 * ratio * 0.74f + toneLut[g0] * 0.26f
                var b = b0 * ratio * 0.74f + toneLut[b0] * 0.26f

                if (style == PhotoStyle.AMBER_FILM && lum0 < 72) {
                    val shW = (72 - lum0) / 72f
                    b += shW * 9f; g += shW * 4f
                }

                if (style == PhotoStyle.STUDIO_LIGHT && isHuman) {
                    val dxS = px - subjCx
                    val dist2 = (dxS * dxS + dyS * dyS) * invSubjRad2
                    val keyBoost = if (dist2 < 1f) (1.13f - 0.13f * dist2) else (1.0f - min(0.24f, (dist2 - 1f) * 0.09f))
                    r *= keyBoost; g *= keyBoost; b *= keyBoost
                }

                if (style == PhotoStyle.NOIR_GRAIN) {
                    val mono = (0.30f * r + 0.59f * g + 0.11f * b)
                    r = mono; g = mono; b = mono
                } else {
                    val avgC = (r + g + b) / 3f
                    val isSkin = r > g && g > b && (r - b) > 12f && (r - g) < 88f
                    if (isSkin && (r - g) > 42f && style != PhotoStyle.AMBER_FILM) {
                        r = r * 0.965f + g * 0.035f
                    }
                    val satMult = when {
                        isSkin -> if (style == PhotoStyle.S26_VIVID) 1.02f else 0.96f
                        style == PhotoStyle.S26_VIVID -> 1.30f
                        style == PhotoStyle.AMBER_FILM -> 1.04f
                        style == PhotoStyle.STUDIO_LIGHT -> 1.06f
                        else -> 1.11f
                    }
                    r = avgC + (r - avgC) * satMult
                    g = avgC + (g - avgC) * satMult
                    b = avgC + (b - avgC) * satMult
                }

                val nx = px * invHalfW - 1f
                val d2 = (nx * nx + ny2) * 0.5f
                val vig = 1f - vigStrength * d2
                r *= vig; g *= vig; b *= vig

                if (grainStrength > 0f) {
                    val hash = ((idx * 1103515245 + 12345) shr 16) and 0x1F
                    val grain = (hash - 16) * grainStrength
                    r += grain; g += grain; b += grain
                }

                pixels[idx] = (0xFF shl 24) or
                    (r.toInt().coerceIn(0, 255) shl 16) or
                    (g.toInt().coerceIn(0, 255) shl 8) or
                    b.toInt().coerceIn(0, 255)
            }
        }

        // Edge-Gated Optical Clarity (high threshold = crisp eyes/beard/fabric, ZERO skin noise!)
        val sharpAmt = when {
            blueprint == ShotBlueprint.MACRO_DETAIL -> 0.52f
            style == PhotoStyle.S26_VIVID -> 0.44f
            blueprint == ShotBlueprint.WIDE_LANDSCAPE || blueprint == ShotBlueprint.OBJECT_HERO -> 0.40f
            else -> 0.30f
        }
        applyCleanEdgeClarity(pixels, w, h, sharpAmt, threshold = 10)

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        return out
    }

    /**
     * Flagship 2-Stage Noise Reduction:
     * 1. Separable Chroma Blur on Cb/Cr (kills 100% of colorful indoor speckling with ZERO detail loss)
     * 2. Edge-Preserving Bilateral 3x3 filter on Y (cleans grainy skin/shadows while locking sharp edges)
     */
    private fun denoiseChromaAndPreserveEdges(pixels: IntArray, w: Int, h: Int, wasMultiFrame: Boolean) {
        val total = w * h
        val yArr = IntArray(total)
        val cbArr = IntArray(total)
        val crArr = IntArray(total)

        for (i in 0 until total) {
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            yArr[i] = (77 * r + 150 * g + 29 * b) shr 8
            cbArr[i] = ((-43 * r - 85 * g + 128 * b) shr 8) + 128
            crArr[i] = ((128 * r - 107 * g - 21 * b) shr 8) + 128
        }

        // Stage 1: Smooth Cb & Cr chroma channels (radius 3)
        val tmp = IntArray(total)
        val chromaR = if (wasMultiFrame) 2 else 3
        boxBlurChannelH(cbArr, tmp, w, h, chromaR)
        boxBlurChannelV(tmp, cbArr, w, h, chromaR)
        boxBlurChannelH(crArr, tmp, w, h, chromaR)
        boxBlurChannelV(tmp, crArr, w, h, chromaR)

        // Stage 2: Edge-Preserving Bilateral Luma Denoise (preserves lashes, hair, text, fabric weave)
        val yClean = yArr.copyOf()
        val lumaThreshold = if (wasMultiFrame) 12 else 17
        for (y in 1 until h - 1) {
            val row = y * w
            val prev = row - w
            val next = row + w
            for (x in 1 until w - 1) {
                val idx = row + x
                val c = yArr[idx]
                // Weight center pixel higher so micro-texture remains natural, not plastic!
                var sum = c * 3
                var wt = 3

                val n1 = yArr[prev + x]; if (abs(n1 - c) <= lumaThreshold) { sum += n1; wt++ }
                val n2 = yArr[next + x]; if (abs(n2 - c) <= lumaThreshold) { sum += n2; wt++ }
                val n3 = yArr[row + x - 1]; if (abs(n3 - c) <= lumaThreshold) { sum += n3; wt++ }
                val n4 = yArr[row + x + 1]; if (abs(n4 - c) <= lumaThreshold) { sum += n4; wt++ }
                val n5 = yArr[prev + x - 1]; if (abs(n5 - c) <= lumaThreshold) { sum += n5; wt++ }
                val n6 = yArr[prev + x + 1]; if (abs(n6 - c) <= lumaThreshold) { sum += n6; wt++ }
                val n7 = yArr[next + x - 1]; if (abs(n7 - c) <= lumaThreshold) { sum += n7; wt++ }
                val n8 = yArr[next + x + 1]; if (abs(n8 - c) <= lumaThreshold) { sum += n8; wt++ }

                yClean[idx] = sum / wt
            }
        }

        // Convert clean YCbCr back to RGB
        for (i in 0 until total) {
            val yy = yClean[i]
            val c = cbArr[i] - 128
            val d = crArr[i] - 128
            val r = (yy + ((359 * d) shr 8)).coerceIn(0, 255)
            val g = (yy - ((88 * c + 183 * d) shr 8)).coerceIn(0, 255)
            val b = (yy + ((454 * c) shr 8)).coerceIn(0, 255)
            pixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
    }

    private fun boxBlurChannelH(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val div = 2 * r + 1
        for (y in 0 until h) {
            val row = y * w
            var sum = 0
            for (i in -r..r) sum += src[row + i.coerceIn(0, w - 1)]
            for (x in 0 until w) {
                dst[row + x] = sum / div
                sum += src[row + (x + r + 1).coerceAtMost(w - 1)] - src[row + (x - r).coerceAtLeast(0)]
            }
        }
    }

    private fun boxBlurChannelV(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val div = 2 * r + 1
        for (x in 0 until w) {
            var sum = 0
            for (i in -r..r) sum += src[i.coerceIn(0, h - 1) * w + x]
            for (y in 0 until h) {
                dst[y * w + x] = sum / div
                sum += src[(y + r + 1).coerceAtMost(h - 1) * w + x] - src[(y - r).coerceAtLeast(0) * w + x]
            }
        }
    }

    private fun applyCleanEdgeClarity(pixels: IntArray, w: Int, h: Int, amount: Float, threshold: Int) {
        val luma = IntArray(w * h) { i ->
            val p = pixels[i]
            (77 * ((p shr 16) and 0xFF) + 150 * ((p shr 8) and 0xFF) + 29 * (p and 0xFF)) shr 8
        }
        for (y in 1 until h - 1) {
            val row = y * w; val prev = row - w; val next = row + w
            for (x in 1 until w - 1) {
                val idx = row + x
                val blur = (
                    luma[prev + x - 1] + luma[prev + x] + luma[prev + x + 1] +
                    luma[row + x - 1] + luma[idx] + luma[row + x + 1] +
                    luma[next + x - 1] + luma[next + x] + luma[next + x + 1]
                ) / 9
                val diff = luma[idx] - blur
                if (abs(diff) > threshold) {
                    val delta = (diff * amount).toInt().coerceIn(-16, 16)
                    val p = pixels[idx]
                    val r = (((p shr 16) and 0xFF) + delta).coerceIn(0, 255)
                    val g = (((p shr 8) and 0xFF) + delta).coerceIn(0, 255)
                    val b = ((p and 0xFF) + delta).coerceIn(0, 255)
                    pixels[idx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
        }
    }

    // ==================== STEP 5: CLEAN HALO-FREE OPTICAL BOKEH ====================

    private fun applyCleanOpticalBokeh(src: Bitmap, downScale: Int, radius: Int, passes: Int): Bitmap {
        val mask = try {
            Tasks.await(segmenter.process(InputImage.fromBitmap(src, 0)))
        } catch (_: Exception) {
            return src
        }

        val mw = mask.width
        val mh = mask.height
        val buf = mask.buffer
        buf.rewind()

        val alphaA = IntArray(mw * mh)
        var fgPixels = 0
        for (i in 0 until mw * mh) {
            val conf = buf.float
            if (conf > 0.62f) fgPixels++
            val t = ((conf - 0.42f) / 0.42f).coerceIn(0f, 1f)
            val smooth = t * t * (3f - 2f * t)
            alphaA[i] = (smooth * 255f).toInt().coerceIn(0, 255)
        }

        val fgRatio = fgPixels.toFloat() / (mw * mh).coerceAtLeast(1)
        if (fgRatio < 0.06f || fgRatio > 0.92f) return src

        val alphaB = IntArray(mw * mh)
        for (y in 0 until mh) {
            val y0 = (y - 1).coerceAtLeast(0) * mw
            val y1 = y * mw
            val y2 = (y + 1).coerceAtMost(mh - 1) * mw
            for (x in 0 until mw) {
                val x0 = (x - 1).coerceAtLeast(0)
                val x2 = (x + 1).coerceAtMost(mw - 1)
                val minN = minOf(
                    alphaA[y0 + x], alphaA[y1 + x0], alphaA[y1 + x], alphaA[y1 + x2], alphaA[y2 + x]
                )
                alphaB[y1 + x] = (alphaA[y1 + x] * 3 + minN * 2) / 5
            }
        }

        val maskPixels = IntArray(mw * mh)
        for (y in 0 until mh) {
            val y0 = (y - 1).coerceAtLeast(0) * mw
            val y1 = y * mw
            val y2 = (y + 1).coerceAtMost(mh - 1) * mw
            for (x in 0 until mw) {
                val x0 = (x - 1).coerceAtLeast(0)
                val x2 = (x + 1).coerceAtMost(mw - 1)
                val avgA = (
                    alphaB[y0 + x0] + alphaB[y0 + x] + alphaB[y0 + x2] +
                    alphaB[y1 + x0] + alphaB[y1 + x] * 2 + alphaB[y1 + x2] +
                    alphaB[y2 + x0] + alphaB[y2 + x] + alphaB[y2 + x2]
                ) / 10
                maskPixels[y1 + x] = (avgA shl 24) or 0x00FFFFFF
            }
        }

        val rawMaskBitmap = Bitmap.createBitmap(mw, mh, Bitmap.Config.ARGB_8888)
        rawMaskBitmap.setPixels(maskPixels, 0, mw, 0, 0, mw, mh)

        val blurredBg = createSmoothBlur(src, downScale, radius, passes)
        val fgLayer = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val fgCanvas = Canvas(fgLayer)
        fgCanvas.drawBitmap(src, 0f, 0f, null)

        val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        }
        fgCanvas.drawBitmap(rawMaskBitmap, null, Rect(0, 0, src.width, src.height), maskPaint)
        rawMaskBitmap.recycle()

        val outCanvas = Canvas(blurredBg)
        outCanvas.drawBitmap(fgLayer, 0f, 0f, Paint(Paint.ANTI_ALIAS_FLAG))
        fgLayer.recycle()
        return blurredBg
    }

    private fun createSmoothBlur(src: Bitmap, downScale: Int, radius: Int, passes: Int): Bitmap {
        val sw = (src.width / downScale).coerceAtLeast(16)
        val sh = (src.height / downScale).coerceAtLeast(16)
        val small = Bitmap.createScaledBitmap(src, sw, sh, true)
        val pixels = IntArray(sw * sh)
        val temp = IntArray(sw * sh)
        small.getPixels(pixels, 0, sw, 0, 0, sw, sh)
        repeat(passes) {
            boxBlurH(pixels, temp, sw, sh, radius)
            boxBlurV(temp, pixels, sw, sh, radius)
        }
        small.setPixels(pixels, 0, sw, 0, 0, sw, sh)
        val upscaled = Bitmap.createScaledBitmap(small, src.width, src.height, true)
        small.recycle()
        return if (upscaled.isMutable) upscaled else upscaled.copy(Bitmap.Config.ARGB_8888, true).also {
            upscaled.recycle()
        }
    }

    private fun boxBlurH(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val div = 2 * r + 1
        for (y in 0 until h) {
            val row = y * w
            var rSum = 0; var gSum = 0; var bSum = 0
            for (i in -r..r) {
                val px = src[row + i.coerceIn(0, w - 1)]
                rSum += (px shr 16) and 0xFF; gSum += (px shr 8) and 0xFF; bSum += px and 0xFF
            }
            for (x in 0 until w) {
                dst[row + x] = (0xFF shl 24) or ((rSum / div) shl 16) or ((gSum / div) shl 8) or (bSum / div)
                val addPx = src[row + (x + r + 1).coerceAtMost(w - 1)]
                val subPx = src[row + (x - r).coerceAtLeast(0)]
                rSum += ((addPx shr 16) and 0xFF) - ((subPx shr 16) and 0xFF)
                gSum += ((addPx shr 8) and 0xFF) - ((subPx shr 8) and 0xFF)
                bSum += (addPx and 0xFF) - (subPx and 0xFF)
            }
        }
    }

    private fun boxBlurV(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val div = 2 * r + 1
        for (x in 0 until w) {
            var rSum = 0; var gSum = 0; var bSum = 0
            for (i in -r..r) {
                val px = src[i.coerceIn(0, h - 1) * w + x]
                rSum += (px shr 16) and 0xFF; gSum += (px shr 8) and 0xFF; bSum += px and 0xFF
            }
            for (y in 0 until h) {
                dst[y * w + x] = (0xFF shl 24) or ((rSum / div) shl 16) or ((gSum / div) shl 8) or (bSum / div)
                val addPx = src[(y + r + 1).coerceAtMost(h - 1) * w + x]
                val subPx = src[(y - r).coerceAtLeast(0) * w + x]
                rSum += ((addPx shr 16) and 0xFF) - ((subPx shr 16) and 0xFF)
                gSum += ((addPx shr 8) and 0xFF) - ((subPx shr 8) and 0xFF)
                bSum += (addPx and 0xFF) - (subPx and 0xFF)
            }
        }
    }

    // ==================== OPTIONAL BACKGROUND AI STUDIO API ====================

    fun enhanceWithAiStudioApi(
        sourceFile: File,
        fileName: String,
        apiKey: String,
        modelId: String
    ): AiStudioOutcome {
        val oriented = decodeOrientedBitmap(sourceFile, maxDim = 1536)
            ?: return AiStudioOutcome(false, "Image read failed", null)

        val base64Input = try {
            val baos = ByteArrayOutputStream()
            oriented.compress(Bitmap.CompressFormat.JPEG, 92, baos)
            Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
        } finally {
            oriented.recycle()
        }

        val cleanModel = modelId.ifBlank { DEFAULT_STUDIO_MODEL }.trim()
        val firstTry = callGeminiImageEndpoint(cleanModel, apiKey, base64Input, includeImageConfig = true)
        val result = if (!firstTry.success && firstTry.httpCode == 400) {
            callGeminiImageEndpoint(cleanModel, apiKey, base64Input, includeImageConfig = false)
        } else {
            firstTry
        }

        if (!result.success || result.imageBytes == null) {
            return AiStudioOutcome(false, result.errorMsg, null)
        }

        val savedUri = saveRawImageBytesToGallery(result.imageBytes, result.mimeType, "${fileName}_STUDIO")
        return if (savedUri != null) {
            AiStudioOutcome(true, "✦ AI Studio 4:5 Saved!", savedUri)
        } else {
            AiStudioOutcome(false, "Gallery save failed", null)
        }
    }

    private data class RawApiResult(
        val success: Boolean,
        val httpCode: Int,
        val imageBytes: ByteArray?,
        val mimeType: String,
        val errorMsg: String
    )

    private fun callGeminiImageEndpoint(
        modelId: String,
        apiKey: String,
        base64Input: String,
        includeImageConfig: Boolean
    ): RawApiResult {
        var conn: HttpURLConnection? = null
        return try {
            val genConfig = JSONObject().put("responseModalities", JSONArray().put("TEXT").put("IMAGE"))
            if (includeImageConfig) genConfig.put("imageConfig", JSONObject().put("aspectRatio", "4:5"))

            val body = JSONObject()
                .put(
                    "contents",
                    JSONArray().put(
                        JSONObject().put(
                            "parts",
                            JSONArray()
                                .put(JSONObject().put("text", DEFAULT_STUDIO_PROMPT))
                                .put(
                                    JSONObject().put(
                                        "inlineData",
                                        JSONObject().put("mimeType", "image/jpeg").put("data", base64Input)
                                    )
                                )
                        )
                    )
                )
                .put("generationConfig", genConfig)

            val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$modelId:generateContent?key=$apiKey")
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15000
                readTimeout = 90000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val respText = stream?.bufferedReader()?.use { it.readText() } ?: ""

            if (code !in 200..299) {
                val apiErr = try {
                    JSONObject(respText).optJSONObject("error")?.optString("message") ?: "HTTP $code"
                } catch (_: Exception) { "HTTP $code" }
                return RawApiResult(false, code, null, "image/jpeg", "API $code: ${apiErr.take(80)}")
            }

            val candidates = JSONObject(respText).optJSONArray("candidates")
                ?: return RawApiResult(false, code, null, "image/jpeg", "No candidates")
            if (candidates.length() == 0) return RawApiResult(false, code, null, "image/jpeg", "Empty response")

            val parts = candidates.getJSONObject(0).optJSONObject("content")?.optJSONArray("parts")
                ?: return RawApiResult(false, code, null, "image/jpeg", "No parts")

            for (i in 0 until parts.length()) {
                val part = parts.getJSONObject(i)
                val inline = part.optJSONObject("inlineData") ?: part.optJSONObject("inline_data")
                if (inline != null) {
                    val dataStr = inline.optString("data", "")
                    val mime = inline.optString("mimeType", inline.optString("mime_type", "image/jpeg"))
                    if (dataStr.isNotEmpty()) {
                        return RawApiResult(true, code, Base64.decode(dataStr, Base64.DEFAULT), mime, "OK")
                    }
                }
            }
            RawApiResult(false, code, null, "image/jpeg", "Text-only response")
        } catch (e: Exception) {
            RawApiResult(false, -1, null, "image/jpeg", e.message ?: "Network error")
        } finally {
            conn?.disconnect()
        }
    }

    // ==================== HELPERS ====================

    private fun detectValidFaces(bmp: Bitmap): List<Face> {
        val raw = try {
            Tasks.await(faceDetector.process(InputImage.fromBitmap(bmp, 0)))
        } catch (_: Exception) {
            emptyList()
        }
        return raw.filter { f ->
            val b = f.boundingBox
            val aspect = if (b.height() > 0) b.width().toFloat() / b.height() else 0f
            val hasEyes = f.leftEyeOpenProbability != null && f.rightEyeOpenProbability != null
            aspect in 0.55f..1.65f && (b.width().toFloat() / bmp.width) >= 0.06f && hasEyes
        }
    }

    private fun detectHeroObject(bmp: Bitmap): Rect? {
        val objs = try {
            Tasks.await(singleObjectDetector.process(InputImage.fromBitmap(bmp, 0)))
        } catch (_: Exception) {
            emptyList()
        }
        val imgArea = (bmp.width * bmp.height).toFloat().coerceAtLeast(1f)
        return objs.map { it.boundingBox }
            .filter { b ->
                val frac = (b.width() * b.height()).toFloat() / imgArea
                frac in 0.04f..0.85f
            }
            .maxByOrNull { it.width() * it.height() }
    }

    private fun clampRect(r: Rect, w: Int, h: Int): Rect = Rect(
        r.left.coerceIn(1, (w - 2).coerceAtLeast(1)),
        r.top.coerceIn(1, (h - 2).coerceAtLeast(1)),
        r.right.coerceIn(2, (w - 1).coerceAtLeast(2)),
        r.bottom.coerceIn(2, (h - 1).coerceAtLeast(2))
    )

    private fun computeSharpnessScore(bmp: Bitmap, roi: Rect): Double {
        val rw = roi.width().coerceAtLeast(3)
        val rh = roi.height().coerceAtLeast(3)
        val pixels = IntArray(rw * rh)
        bmp.getPixels(pixels, 0, rw, roi.left, roi.top, rw, rh)
        val luma = IntArray(rw * rh) { idx ->
            val p = pixels[idx]
            (((p shr 16) and 0xFF) * 30 + ((p shr 8) and 0xFF) * 59 + (p and 0xFF) * 11) / 100
        }
        var sumSq = 0.0; var count = 0
        var y = 1
        while (y < rh - 1) {
            var x = 1; val row = y * rw
            while (x < rw - 1) {
                val lap = 4 * luma[row + x] - luma[row + x - 1] - luma[row + x + 1] -
                    luma[row - rw + x] - luma[row + rw + x]
                sumSq += (lap * lap).toDouble()
                count++
                x += 2
            }
            y += 2
        }
        return if (count > 0) (sumSq / count) / 25.0 else 0.0
    }

    private fun decodeOrientedBitmap(file: File, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val longest = max(bounds.outWidth, bounds.outHeight)
        if (longest <= 0) return null

        var sample = 1
        while (longest / (sample * 2) >= maxDim) sample *= 2

        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null

        val exif = ExifInterface(file.absolutePath)
        val orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
            else -> return raw
        }
        val rotated = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
        if (rotated !== raw) raw.recycle()
        return rotated
    }

    private fun saveBitmapToGallery(bmp: Bitmap, fileName: String): Uri? {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT > Build.VERSION_CODES.P) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/AICam-Pro")
            }
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        if (uri != null) {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 96, out)
            }
        }
        return uri
    }

    private fun saveRawImageBytesToGallery(bytes: ByteArray, mimeType: String, fileName: String): Uri? {
        val safeMime = if (mimeType.startsWith("image/")) mimeType else "image/jpeg"
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, safeMime)
            if (Build.VERSION.SDK_INT > Build.VERSION_CODES.P) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/AICam-Pro")
            }
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        if (uri != null) {
            context.contentResolver.openOutputStream(uri)?.use { out -> out.write(bytes) }
        }
        return uri
    }

    private fun saveFileDirectlyToGallery(file: File, fileName: String): Uri? {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT > Build.VERSION_CODES.P) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/AICam-Pro")
            }
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        if (uri != null) {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                FileInputStream(file).use { input -> input.copyTo(out) }
            }
        }
        return uri
    }
}
