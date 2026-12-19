package com.example.engine.proxy

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Decodes QR code images selected via Android's zero-permission Photo Picker
 * (ActivityResultContracts.PickVisualMedia). Avoids CAMERA and broad storage permissions.
 */
object QrCodeDecoder {

  private const val MAX_DIMENSION_PX = 1024

  suspend fun decodeFromUri(context: Context, uri: Uri): Result<String> = withContext(Dispatchers.IO) {
    runCatching {
      val bitmap = decodeSampledBitmap(context, uri)
        ?: throw IllegalArgumentException("Unable to read the selected image.")
      try {
        decodeBitmap(bitmap).getOrThrow()
      } finally {
        bitmap.recycle()
      }
    }
  }

  fun decodeBitmap(bitmap: Bitmap): Result<String> = runCatching {
    val width = bitmap.width
    val height = bitmap.height
    if (width <= 0 || height <= 0) throw IllegalArgumentException("Image dimensions are invalid.")
    val pixels = IntArray(width * height)
    bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
    val source = RGBLuminanceSource(width, height, pixels)
    val binary = BinaryBitmap(HybridBinarizer(source))
    val result = MultiFormatReader().decode(binary)
    val text = result.text?.trim().orEmpty()
    if (text.isEmpty()) throw IllegalArgumentException("QR code did not contain text.")
    text
  }

  private fun decodeSampledBitmap(context: Context, uri: Uri): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { stream ->
      BitmapFactory.decodeStream(stream, null, bounds)
    } ?: return null

    var sample = 1
    while (bounds.outWidth / sample > MAX_DIMENSION_PX || bounds.outHeight / sample > MAX_DIMENSION_PX) {
      sample *= 2
    }

    val options = BitmapFactory.Options().apply {
      inSampleSize = sample
      inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    return context.contentResolver.openInputStream(uri)?.use { stream ->
      BitmapFactory.decodeStream(stream, null, options)
    }
  }
}
