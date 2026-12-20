package com.recon.dash.camera

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint

private const val CAMERA_PX = 50

/** Round camera icon, for the phone and dash maps: a traffic light, or a lens for speed only. */
fun cameraIcon(light: Boolean): Bitmap {
    val c = CAMERA_PX / 2f
    fun fill(rgb: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = rgb }
    val dark = fill(Color.rgb(0x16, 0x18, 0x1C))
    val white = fill(Color.WHITE)
    val bmp = Bitmap.createBitmap(CAMERA_PX, CAMERA_PX, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    canvas.drawCircle(c, c, c, dark)
    canvas.drawCircle(c, c, c - 3f, white)
    if (light) {
        canvas.drawRoundRect(c - 8f, c - 17f, c + 8f, c + 17f, 5f, 5f, dark)
        canvas.drawCircle(c, c - 10f, 4.5f, fill(Color.rgb(0xFF, 0x45, 0x3A)))
        canvas.drawCircle(c, c, 4.5f, fill(Color.rgb(0xFF, 0xB0, 0x20)))
        canvas.drawCircle(c, c + 10f, 4.5f, fill(Color.rgb(0x30, 0xD1, 0x58)))
    } else {
        canvas.drawRoundRect(c - 16f, c - 10f, c + 16f, c + 12f, 4f, 4f, dark)
        canvas.drawRect(c - 6f, c - 14f, c + 6f, c - 8f, dark)
        canvas.drawCircle(c, c + 1f, 7.5f, white)
        canvas.drawCircle(c, c + 1f, 4.5f, dark)
    }
    return bmp
}
