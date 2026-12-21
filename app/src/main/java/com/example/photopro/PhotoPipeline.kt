package com.example.photopro
import android.graphics.Bitmap
import org.opencv.android.Utils
import org.opencv.core.*
import org.opencv.imgproc.Imgproc
import org.opencv.photo.Photo
import kotlin.math.exp

object PhotoPipeline {
    enum class Preset { AUTO, PORTRAIT, LANDSCAPE, NIGHT, BW }
    fun process(src: Bitmap, preset: Preset): Bitmap {
        val rgba = Mat(); Utils.bitmapToMat(src, rgba)
        Imgproc.cvtColor(rgba, rgba, Imgproc.COLOR_RGBA2BGR)
        var img = rgba
        img = autoWhiteBalance(img); img = autoExposure(img); img = sCurve(img, 0.16)
        img = when (preset) {
            Preset.AUTO -> unsharp(vibrance(img, 0.12), 0.8, 1.5)
            Preset.PORTRAIT -> unsharp(vibrance(softSkin(img), 0.08), 0.5, 1.2)
            Preset.LANDSCAPE -> unsharp(vibrance(img, 0.22), 1.0, 2.0)
            Preset.NIGHT -> unsharp(vibrance(denoise(img), 0.10), 0.6, 1.0)
            Preset.BW -> unsharp(toBW(img), 1.0, 2.0)
        }
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        Imgproc.cvtColor(img, img, Imgproc.COLOR_BGR2RGBA); Utils.matToBitmap(img, out)
        return out
    }
    private fun autoWhiteBalance(img: Mat): Mat {
        val lab = Mat(); Imgproc.cvtColor(img, lab, Imgproc.COLOR_BGR2Lab)
        val ch = ArrayList<Mat>(); Core.split(lab, ch)
        val lf = Mat(); ch[0].convertTo(lf, CvType.CV_32F, 1.0/255.0)
        val aF = Mat(); ch[1].convertTo(aF, CvType.CV_32F)
        val bF = Mat(); ch[2].convertTo(bF, CvType.CV_32F)
        val tmp = Mat()
        Core.multiply(lf, Scalar(Core.mean(ch[1]).`val`[0] - 128), tmp); Core.subtract(aF, tmp, aF)
        Core.multiply(lf, Scalar(Core.mean(ch[2]).`val`[0] - 128), tmp); Core.subtract(bF, tmp, bF)
        aF.convertTo(ch[1], CvType.CV_8U); bF.convertTo(ch[2], CvType.CV_8U)
        Core.merge(ch, lab); val out = Mat(); Imgproc.cvtColor(lab, out, Imgproc.COLOR_Lab2BGR); return out
    }
    private fun autoExposure(img: Mat): Mat {
        val lab = Mat(); Imgproc.cvtColor(img, lab, Imgproc.COLOR_BGR2Lab)
        val ch = ArrayList<Mat>(); Core.split(lab, ch)
        val clahe = Imgproc.createCLAHE(2.0, Size(8.0, 8.0)); clahe.apply(ch[0], ch[0])
        Core.merge(ch, lab); val out = Mat(); Imgproc.cvtColor(lab, out, Imgproc.COLOR_Lab2BGR); return out
    }
    private fun sCurve(img: Mat, s: Double): Mat {
        val lut = Mat(1, 256, CvType.CV_8U)
        for (i in 0 until 256) {
            val y = 1.0 / (1.0 + exp(-(i/255.0 - 0.5)/s))
            lut.put(0, i, (y*255.0).coerceIn(0.0, 255.0))
        }
        val out = Mat(); Core.LUT(img, lut, out); return out
    }
    private fun vibrance(img: Mat, a: Double): Mat {
        val hsv = Mat(); Imgproc.cvtColor(img, hsv, Imgproc.COLOR_BGR2HSV)
        val ch = ArrayList<Mat>(); Core.split(hsv, ch)
        val sf = Mat(); ch[1].convertTo(sf, CvType.CV_32F)
        Core.multiply(sf, Scalar(1.0+a), sf); Core.min(sf, Scalar(255.0), sf)
        sf.convertTo(ch[1], CvType.CV_8U); Core.merge(ch, hsv)
        val out = Mat(); Imgproc.cvtColor(hsv, out, Imgproc.COLOR_HSV2BGR); return out
    }
    private fun unsharp(img: Mat, amt: Double, sig: Double): Mat {
        val blur = Mat(); Imgproc.GaussianBlur(img, blur, Size(0.0,0.0), sig)
        val out = Mat(); Core.addWeighted(img, 1.0+amt, blur, -amt, 0.0, out); return out
    }
    private fun softSkin(img: Mat): Mat {
        val out = Mat(); Imgproc.bilateralFilter(img, out, 9, 75.0, 75.0)
        val mix = Mat(); Core.addWeighted(img, 0.4, out, 0.6, 0.0, mix); return mix
    }
    private fun denoise(img: Mat): Mat {
        val out = Mat(); Photo.fastNlMeansDenoisingColored(img, out, 7.0f, 7.0f, 7, 21); return out
    }
    private fun toBW(img: Mat): Mat {
        val g = Mat(); Imgproc.cvtColor(img, g, Imgproc.COLOR_BGR2GRAY)
        val out = Mat(); Imgproc.cvtColor(g, out, Imgproc.COLOR_GRAY2BGR); return out
    }
}
