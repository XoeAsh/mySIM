package top.isld.mysim

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.icu.text.UnicodeSet
import android.icu.text.BreakIterator
import android.net.Uri
import android.util.Base64
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.LuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import java.io.ByteArrayOutputStream
import java.util.Locale

object Images {
    private const val SIDE = 96

    fun read(c: Context, uri: Uri): ByteArray = c.contentResolver.openInputStream(uri)!!.use { input ->
        val out = ByteArrayOutputStream(); val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buffer); if (n < 0) break
            out.write(buffer, 0, n); require(out.size() <= Backup.MAX) { tr("文件超过 16 MiB") }
        }
        out.toByteArray()
    }

    private fun decode(bytes: ByteArray, limit: Int): Bitmap {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        val side = maxOf(opts.outWidth, opts.outHeight)
        require(side in 1..16384) { tr("无法读取这张图片") }
        opts.inJustDecodeBounds = false; opts.inSampleSize = 1
        while (side / opts.inSampleSize > limit) opts.inSampleSize *= 2
        return requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)) { tr("无法读取这张图片") }
    }

    /** 完整显示、不裁切的 96×96 缩略图。 */
    fun thumbnail(bytes: ByteArray): String {
        val src = decode(bytes, 1024)
        val scale = SIDE.toFloat() / maxOf(src.width, src.height)
        val w = src.width * scale; val h = src.height * scale
        val out = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(src, Rect(0, 0, src.width, src.height), RectF((SIDE - w) / 2, (SIDE - h) / 2, (SIDE + w) / 2, (SIDE + h) / 2), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        val data = ByteArrayOutputStream().also { out.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        return Base64.encodeToString(data, Base64.NO_WRAP)
    }

    private val logos = object : android.util.LruCache<String, Bitmap>(4 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount + key.length * 2
    }
    fun logo(data: String): Bitmap? = if (data.isEmpty()) null else logos.get(data) ?: runCatching {
        decode(Base64.decode(data, Base64.NO_WRAP), 512).also { logos.put(data, it) }
    }.getOrNull()

    fun qr(text: String): Bitmap {
        val bits = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 768, 768)
        val px = IntArray(bits.width * bits.height) { if (bits.get(it % bits.width, it / bits.width)) 0xff000000.toInt() else -1 }
        return Bitmap.createBitmap(px, bits.width, bits.height, Bitmap.Config.ARGB_8888)
    }

    fun scan(source: LuminanceSource): String? = runCatching { QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source))).text }.getOrNull()

    fun imei(source: LuminanceSource): String? {
        val hints = mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.CODE_128,
            BarcodeFormat.CODE_39, BarcodeFormat.ITF, BarcodeFormat.QR_CODE, BarcodeFormat.DATA_MATRIX),
            DecodeHintType.TRY_HARDER to true)
        val text = runCatching { MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(source)), hints).text }.getOrNull()
        return text?.let(::parseImei)
    }

    fun imei(bytes: ByteArray): String {
        val img = decode(bytes, 3072)
        try {
            val px = IntArray(img.width * img.height).also { img.getPixels(it, 0, img.width, 0, 0, img.width, img.height) }
            return requireNotNull(imei(RGBLuminanceSource(img.width, img.height, px))) { tr("未识别到有效 IMEI") }
        } finally { img.recycle() }
    }

    fun activationList(bytes: ByteArray): List<Activation> {
        val image = decode(bytes, 2560)
        return try {
            val w=image.width
            val h=image.height
            val pixels=IntArray(w*h)
            image.getPixels(pixels,0,w,0,0,w,h)
            val source=RGBLuminanceSource(w,h,pixels)
            val input=BinaryBitmap(HybridBinarizer(source))
            val codes=runCatching { com.google.zxing.multi.qrcode.QRCodeMultiReader().decodeMultiple(input,
                mapOf(DecodeHintType.TRY_HARDER to true)).map { it.text } }.getOrDefault(emptyList())
            (codes+listOfNotNull(scan(source))).mapNotNull { runCatching { Activation.parse(it) }.getOrNull() }.distinct()
        } finally { image.recycle() }
    }

    fun activation(bytes: ByteArray): Activation {
        val img = decode(bytes, 2048)
        try {
            val px = IntArray(img.width * img.height).also { img.getPixels(it, 0, img.width, 0, 0, img.width, img.height) }
            val text = scan(RGBLuminanceSource(img.width, img.height, px))
            return Activation.parse(requireNotNull(text) { tr("没有识别到二维码，请换一张清晰的图片") })
        } finally { img.recycle() }
    }

    private val emoji by lazy { UnicodeSet("[:Emoji:]").freeze() }

    fun isEmoji(s: String): Boolean {
        if (s.isEmpty()) return true
        if (s.length > 64) return false
        val it = BreakIterator.getCharacterInstance(Locale.ROOT).apply { setText(s); first() }
        if (it.next() != s.length) return false
        val first = s.codePointAt(0)
        return when {
            first < 128 -> s.endsWith("\u20e3")
            first in 0x1f1e6..0x1f1ff -> s.codePointCount(0, s.length) == 2
            else -> emoji.contains(first)
        }
    }
}
