package com.example.photopro

import android.content.Context
import android.graphics.Bitmap
import org.opencv.android.Utils
import org.opencv.core.*
import org.opencv.imgproc.Imgproc
import org.opencv.objdetect.CascadeClassifier
import org.opencv.photo.Photo
import java.io.File
import kotlin.math.exp

object PhotoPipeline {

    enum class Preset { AUTO, PORTRAIT, LANDSCAPE, NIGHT, BW }

    data class Stats(
        val meanL: Double,
        val p10: Double,
        val p90: Double,
        val meanS: Double,
        val noise: Double,
        val faceRect: Rect?
    )

    private var faceCascade: CascadeClassifier? = null

    fun init(context: Context) {
        if (faceCascade != null) return
        val f = File(context.filesDir, "haarcascade_frontalface_default.xml")
        if (!f.exists()) {
            context.assets.open("haarcascade_frontalface_default.xml").use { inp ->
                f.outputStream().use { out -> inp.copyTo(out) }
            }
        }
        val c = CascadeClassifier(f.absolutePath)
        if (!c.empty()) faceCascade = c
    }

    fun process(src: Bitmap, preset: Preset): Bitmap {
        val rgba = Mat(); Utils.bitmapToMat(src, rgba)
        Imgproc.cvtColor(rgba, rgba, Imgproc.COLOR_RGBA2BGR)
        var img = rgba

        val stats = analyze(img)
        img = autoWhiteBalance(img, if (stats.meanS < 40) 1.2 else 1.0)
        img = adaptiveExposure(img, stats)
        img = adaptiveCurve(img, stats, preset)
        img = adaptiveVibrance(img, stats, preset)
        if (stats.noise > 6.0 || preset == Preset.NIGHT) img = adaptiveDenoise(img, stats.noise)
        if (stats.faceRect != null && (preset == Preset.PORTRAIT || preset == Preset.AUTO)) {
            img = localFaceAdjust(img, stats.faceRect, stats)
        }
        img = adaptiveSharpen(img, stats)

        if (preset == Preset.BW) img = toBW(img)

        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        Imgproc.cvtColor(img, img, Imgproc.COLOR_BGR2RGBA)
        Utils.matToBitmap(img, out)
        return out
    }

    private fun analyze(img: Mat): Stats {
        val lab = Mat(); Imgproc.cvtColor(img, lab, Imgproc.COLOR_BGR2Lab)
        val ch = ArrayList<Mat>(); Core.split(lab, ch)
        val l = ch[0]
        val meanL = Core.mean(l).`val`[0]
        val hist = Mat(); Imgproc.calcHist(listOf(l), MatOfInt(0), Mat(), hist, MatOfInt(256), MatOfFloat(0f, 256f))
        val cdf = DoubleArray(256); var acc = 0.0
        for (i in 0 until 256) { acc += hist.get(i, 0)[0]; cdf[i] = acc }
        val total = cdf[255]
        fun pct(p: Double): Double {
            val target = total * p
            for (i in 0 until 256) if (cdf[i] >= target) return i.toDouble()
            return 255.0
        }
        val p10 = pct(0.10); val p90 = pct(0.90)

        val hsv = Mat(); Imgproc.cvtColor(img, hsv, Imgproc.COLOR_BGR2HSV)
        val sch = ArrayList<Mat>(); Core.split(hsv, sch)
        val meanS = Core.mean(sch[1]).`val`[0]

        val gray = Mat(); Imgproc.cvtColor(img, gray, Imgproc.COLOR_BGR2GRAY)
        val lap = Mat(); Imgproc.Laplacian(gray, lap, CvType.CV_64F)
        val noise = Core.mean(lap.mul(lap)).`val`[0]

        var face: Rect? = null
        faceCascade?.let { c ->
            val faces = MatOfRect()
            val minSize = Size(img.cols() * 0.08, img.rows() * 0.08)
            c.detectMultiScale(gray, faces, 1.1, 4, 0, minSize)
            face = faces.toArray().maxByOrNull { it.area() }
        }
        return Stats(meanL, p10, p90, meanS, noise, face)
    }

    private fun autoWhiteBalance(img: Mat, strength: Double): Mat {
        val lab = Mat(); Imgproc.cvtColor(img, lab, Imgproc.COLOR_BGR2Lab)
        val ch = ArrayList<Mat>(); Core.split(lab, ch)
        val lf = Mat(); ch[0].convertTo(lf, CvType.CV_32F, 1.0/255.0)
        val aF = Mat(); ch[1].convertTo(aF, CvType.CV_32F)
        val bF = Mat(); ch[2].convertTo(bF, CvType.CV_32F)
        val tmp = Mat()
        Core.multiply(lf, Scalar((Core.mean(ch[1]).`val`[0] - 128) * strength), tmp); Core.subtract(aF, tmp, aF)
        Core.multiply(lf, Scalar((Core.mean(ch[2]).`val`[0] - 128) * strength), tmp); Core.subtract(bF, tmp, bF)
        aF.convertTo(ch[1], CvType.CV_8U); bF.convertTo(ch[2], CvType.CV_8U)
        Core.merge(ch, lab); val out = Mat(); Imgproc.cvtColor(lab, out, Imgproc.COLOR_Lab2BGR); return out
    }

    private fun adaptiveExposure(img: Mat, s: Stats): Mat {
        val lab = Mat(); Imgproc.cvtColor(img, lab, Imgproc.COLOR_BGR2Lab)
        val ch = ArrayList<Mat>(); Core.split(lab, ch)
        val dark = s.meanL < 90
        val bright = s.meanL > 170
        val clip = when { dark -> 3.0; bright -> 1.2; else -> 2.0 }
        val clahe = Imgproc.createCLAHE(clip, Size(8.0, 8.0))
        clahe.apply(ch[0], ch[0])
        Core.merge(ch, lab)
        val out = Mat(); Imgproc.cvtColor(lab, out, Imgproc.COLOR_Lab2BGR)
        return if (dark) brightenShadows(out, 0.15) else out
    }

    private fun brightenShadows(img: Mat, gamma: Double): Mat {
        val lut = Mat(1, 256, CvType.CV_8U)
        for (i in 0 until 256) lut.put(0, i, 255.0 * Math.pow(i/255.0, 1.0 - gamma))
        val out = Mat(); Core.LUT(img, lut, out); return out
    }

    private fun adaptiveCurve(img: Mat, s: Stats, preset: Preset): Mat {
        val strength = when {
            preset == Preset.NIGHT -> 0.12
            preset == Preset.LANDSCAPE -> 0.20
            s.meanL < 70 -> 0.14
            s.meanL > 180 -> 0.10
            else -> 0.17
        }
        val lut = Mat(1, 256, CvType.CV_8U)
        for (i in 0 until 256) {
            val y = 1.0 / (1.0 + exp(-(i/255.0 - 0.5)/strength))
            lut.put(0, i, (y*255.0).coerceIn(0.0, 255.0))
        }
        val out = Mat(); Core.LUT(img, lut, out); return out
    }

    private fun adaptiveVibrance(img: Mat, s: Stats, preset: Preset): Mat {
        val amt = when {
            preset == Preset.PORTRAIT -> 0.06
            preset == Preset.LANDSCAPE -> 0.25
            preset == Preset.NIGHT -> 0.08
            s.meanS < 30 -> 0.20
            s.meanS > 120 -> 0.05
            else -> 0.12
        }
        val hsv = Mat(); Imgproc.cvtColor(img, hsv, Imgproc.COLOR_BGR2HSV)
        val ch = ArrayList<Mat>(); Core.split(hsv, ch)
        val sf = Mat(); ch[1].convertTo(sf, CvType.CV_32F)
        Core.multiply(sf, Scalar(1.0+amt), sf); Core.min(sf, Scalar(255.0), sf)
        sf.convertTo(ch[1], CvType.CV_8U); Core.merge(ch, hsv)
        val out = Mat(); Imgproc.cvtColor(hsv, out, Imgproc.COLOR_HSV2BGR); return out
    }

    private fun adaptiveDenoise(img: Mat, noise: Double): Mat {
        val h = (noise / 10.0).coerceIn(3.0, 10.0).toFloat()
        val out = Mat(); Photo.fastNlMeansDenoisingColored(img, out, h, h, 7, 21); return out
    }

    private fun localFaceAdjust(img: Mat, face: Rect, s: Stats): Mat {
        val out = img.clone()
        val pad = Rect(
            (face.x - face.width * 0.15).toInt().coerceAtLeast(0),
            (face.y - face.height * 0.20).toInt().coerceAtLeast(0),
            (face.width * 1.30).toInt().coerceAtMost(img.cols() - face.x),
            (face.height * 1.40).toInt().coerceAtMost(img.rows() - face.y)
        )
        val roi = out.submat(pad)
        val lab = Mat(); Imgproc.cvtColor(roi, lab, Imgproc.COLOR_BGR2Lab)
        val ch = ArrayList<Mat>(); Core.split(lab, ch)
        val meanFaceL = Core.mean(ch[0]).`val`[0]
        val target = 145.0
        if (meanFaceL < target - 10) {
            val gain = (target / meanFaceL).coerceIn(1.0, 1.6)
            ch[0].convertTo(ch[0], CvType.CV_8U, gain, 0.0)
        } else if (meanFaceL > 190) {
            val gain = (190.0 / meanFaceL).coerceIn(0.7, 1.0)
            ch[0].convertTo(ch[0], CvType.CV_8U, gain, 0.0)
        }
        Core.merge(ch, lab)
        Imgproc.cvtColor(lab, roi, Imgproc.COLOR_Lab2BGR)
        val smooth = Mat(); Imgproc.bilateralFilter(out, smooth, 7, 60.0, 60.0)
        val mixed = Mat(); Core.addWeighted(out, 0.55, smooth, 0.45, 0.0, mixed)
        return mixed
    }

    private fun adaptiveSharpen(img: Mat, s: Stats): Mat {
        val amt = when {
            s.noise > 10.0 -> 0.4
            s.meanL < 60 -> 0.6
            else -> 0.8
        }
        val blur = Mat(); Imgproc.GaussianBlur(img, blur, Size(0.0, 0.0), 1.4)
        val out = Mat(); Core.addWeighted(img, 1.0 + amt, blur, -amt, 0.0, out); return out
    }

    private fun toBW(img: Mat): Mat {
        val g = Mat(); Imgproc.cvtColor(img, g, Imgproc.COLOR_BGR2GRAY)
        val out = Mat(); Imgproc.cvtColor(g, out, Imgproc.COLOR_GRAY2BGR); return out
    }
}
