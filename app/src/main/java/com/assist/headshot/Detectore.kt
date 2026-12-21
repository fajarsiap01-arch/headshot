package com.assist.headshot

import android.content.Context
import android.graphics.Bitmap
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.gpu.CompatibilityList
import org.tensorflow.lite.gpu.GpuDelegate
import org.tensorflow.lite.support.common.FileUtil
import org.tensorflow.lite.support.common.ops.NormalizeOp
import org.tensorflow.lite.support.image.ImageProcessor
import org.tensorflow.lite.support.image.TensorImage
import org.tensorflow.lite.support.image.ops.ResizeOp

data class Detection(
    val x: Float, val y: Float, val w: Float, val h: Float, val conf: Float
)

class Detector(context: Context) {
    private val interpreter: Interpreter
    private val inputSize = 320

    private val imageProcessor = ImageProcessor.Builder()
        .add(ResizeOp(inputSize, inputSize, ResizeOp.ResizeMethod.BILINEAR))
        .add(NormalizeOp(0f, 255f))
        .build()

    init {
        val model = FileUtil.loadMappedFile(context, "head_detector.tflite")
        val opts = Interpreter.Options().apply {
            setNumThreads(4)
            val compat = CompatibilityList()
            if (compat.isDelegateSupportedOnThisDevice) {
                addDelegate(GpuDelegate(compat.bestOptionsForThisDevice))
            }
        }
        interpreter = Interpreter(model, opts)
    }

    /** Output shape: [1, 5, 8400] — satu class "head". */
    fun detect(src: Bitmap): List<Detection> {
        val ti = imageProcessor.process(TensorImage.fromBitmap(src))
        val out = Array(1) { Array(5) { FloatArray(8400) } }
        interpreter.run(ti.buffer, out)

        val confThr = 0.45f
        val res = ArrayList<Detection>()
        for (i in 0 until 8400) {
            val c = out[0][4][i]
            if (c < confThr) continue
            val cx = out[0][0][i] / inputSize
            val cy = out[0][1][i] / inputSize
            val w  = out[0][2][i] / inputSize
            val h  = out[0][3][i] / inputSize
            res.add(Detection(cx - w/2, cy - h/2, w, h, c))
        }
        return nms(res, 0.45f)
    }

    private fun nms(list: List<Detection>, thr: Float): List<Detection> {
        val s = list.sortedByDescending { it.conf }.toMutableList()
        val keep = ArrayList<Detection>()
        while (s.isNotEmpty()) {
            val b = s.removeAt(0)
            keep.add(b)
            s.removeAll { iou(b, it) > thr }
        }
        return keep
    }

    private fun iou(a: Detection, b: Detection): Float {
        val x1 = maxOf(a.x, b.x); val y1 = maxOf(a.y, b.y)
        val x2 = minOf(a.x + a.w, b.x + b.w); val y2 = minOf(a.y + a.h, b.y + b.h)
        val inter = maxOf(0f, x2 - x1) * maxOf(0f, y2 - y1)
        val uni = a.w * a.h + b.w * b.h - inter
        return if (uni <= 0f) 0f else inter / uni
    }
}