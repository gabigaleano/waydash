package com.recon.dash.dash.map

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import androidx.compose.ui.graphics.toArgb
import com.recon.dash.R
import com.recon.dash.camera.RoadCamera
import com.recon.dash.camera.cameraIcon
import com.recon.dash.dash.NavSessionManager
import com.recon.dash.dash.nav.GeoPoint
import com.recon.dash.ui.theme.color
import com.recon.dash.weather.Hazard

/**
 * Draws the navigation frame for the Tripper Dash (526 × 300).
 *
 * Layers: OSM tiles (already dark-filtered by TileProvider) → road route polyline
 * → destination pin → rider marker → top banner (name + remaining) → maneuver chip.
 * Optional heading-up rotation. Paint/Path/Rect objects are reused across frames
 * to avoid per-frame allocation churn.
 */
class MapRenderer(private val tiles: TileProvider) {

    data class Frame(
        val centerLat: Double,
        val centerLng: Double,
        val zoom: Int,
        val panX: Float = 0f,
        val panY: Float = 0f,
        val headingUp: Boolean = false,
        val heading: Float = 0f,           // travel bearing, degrees
        val riderLat: Double? = null,
        val riderLng: Double? = null,
        val destLat: Double? = null,
        val destLng: Double? = null,
        val destName: String? = null,
        val route: List<GeoPoint> = emptyList(),          // route AHEAD of the rider (blue)
        val travelledRoute: List<GeoPoint> = emptyList(), // route already ridden (grey, behind)
        val maneuverText: String? = null,  // e.g. "Turn left · 400 m"
        val remainingText: String? = null, // e.g. "186 km"
        val tilt3d: Boolean = false,       // perspective 3D view (nav heading-up only)
        val etaPrimary: String? = null,    // big glance value, e.g. "24 min" (nav only)
        val etaSecondary: String? = null,  // smaller line, e.g. "18 km · 13:32"
        val gpsWeak: Boolean = false,
        val gpsLost: Boolean = false,
        val rerouting: Boolean = false,    // top pill "Rerouting…" (GPS pills take precedence)
        val fuelPill: String? = null,      // same pill, only when none of the above needs it
        val speedSign: NavSessionManager.SpeedSign? = null, // round limit sign, right edge
        val cameras: List<RoadCamera> = emptyList(),        // red-light and speed cameras on the route
        val cameraAlert: NavSessionManager.CameraAlert? = null, // camera close ahead: amber pill on top
        val weather: NavSessionManager.WeatherBadge? = null, // rain and the like ahead, under the limit sign
    )

    private val bgColor   = Color.rgb(229, 227, 223) // Google Maps land colour, behind missing tiles
    private val routeBlue = Color.rgb(66, 133, 244)  // Google Maps directions blue (#4285F4)
    private val googleRed = Color.rgb(234, 67, 53)   // Google destination pin red (#EA4335)

    private val tilePaint  = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        // Google tiles already carry the right colours/contrast — only a gentle
        // saturation nudge to help against the dash TFT's daylight wash-out. No
        // brightness/contrast tricks (those flattened or clipped the map before).
        colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(1.2f) })
    }
    private val routeCasing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; style = Paint.Style.STROKE
        strokeWidth = 11f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val routePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = routeBlue; style = Paint.Style.STROKE
        strokeWidth = 6f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    // Route already ridden — muted grey, drawn beneath the blue ahead line so the path
    // "consumes" behind the rider (matches Google/Organic Maps).
    private val travelledPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(154, 160, 166); style = Paint.Style.STROKE
        strokeWidth = 6f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val dotPaint     = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint    = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 22f; isFakeBoldText = true }
    private val subTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = routeBlue; textSize = 19f; isFakeBoldText = true }
    private val bannerPaint  = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(215, 13, 15, 17) }
    private val standbyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(60, 64, 67); textSize = 22f; isFakeBoldText = true }

    // ETA pill (drawn in screen space, bottom-centre, inside the round safe zone)
    private val etaBgPaint     = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(232, 20, 22, 26) }
    private val etaBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(46, 255, 255, 255); style = Paint.Style.STROKE; strokeWidth = 1.5f }
    private val etaBigPaint    = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(126, 217, 87); textSize = 17f; isFakeBoldText = true; textAlign = Paint.Align.CENTER }   // Google-nav green
    private val etaSmallPaint  = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(196, 201, 208); textSize = 14f; textAlign = Paint.Align.CENTER }
    private val gpsPillText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 13f
        isFakeBoldText = true
        textAlign = Paint.Align.CENTER
    }

    // Speed-limit sign: white disc, red ring, like the road sign and the phone's sign.
    private val signRingPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val signDiscPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val signHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(150, 255, 69, 58) }
    private val signShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(90, 0, 0, 0) }
    private val signTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK; isFakeBoldText = true; textAlign = Paint.Align.CENTER
    }

    // Camera warning: solid amber with dark text, to stand out from the dark pills at a glance.
    private val cameraPillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(251, 188, 5) }
    private val cameraTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(20, 22, 26); textSize = 21f; isFakeBoldText = true
    }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val lightIcon by lazy { cameraIcon(light = true) }
    private val lensIcon by lazy { cameraIcon(light = false) }

    private val weatherPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val weatherText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 15f; isFakeBoldText = true; textAlign = Paint.Align.CENTER
    }
    private val weatherPath = Path()

    // Street names: dark grey with a white halo so they read on any part of the map.
    private val nameText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(60, 64, 67); textSize = 15f; isFakeBoldText = true; textAlign = Paint.Align.CENTER
    }
    private val nameHalo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 15f; isFakeBoldText = true; textAlign = Paint.Align.CENTER
        style = Paint.Style.STROKE; strokeWidth = 4f; strokeJoin = Paint.Join.ROUND
    }
    private val placedBoxes = ArrayList<RectF>()

    // Reused across frames
    private val routePath = Path()
    private val riderPath = Path()
    private val tmpRect = RectF()
    private val pillRect = RectF()
    private val textBounds = Rect()
    private val tiltMatrix = Matrix()
    private val tiltSrc = FloatArray(8)
    private val tiltDst = FloatArray(8)

    fun draw(canvas: Canvas, f: Frame) {
        val w = canvas.width
        val h = canvas.height
        canvas.drawColor(bgColor)

        val rotate = f.headingUp
        val tilt = rotate && f.tilt3d
        // Nav view: bias the rider toward the lower third so the road AHEAD fills the
        // screen (like Google Maps navigation). 3D pushes it lower still. North-up
        // view keeps the rider centred.
        val pivotY = if (rotate) (if (tilt) h * 0.74f else h * 0.66f) else h / 2f

        val ts = Mercator.TILE_SIZE
        val cx = Mercator.lngToTileX(f.centerLng, f.zoom) * ts + f.panX
        val cy = Mercator.latToTileY(f.centerLat, f.zoom) * ts + f.panY
        val left = cx - w / 2.0
        val top  = cy - pivotY

        fun sx(lng: Double) = (Mercator.lngToTileX(lng, f.zoom) * ts - left).toFloat()
        fun sy(lat: Double) = (Mercator.latToTileY(lat, f.zoom) * ts - top).toFloat()

        if (rotate) {
            canvas.save()
            if (tilt) {
                // Perspective tilt: warp the flat frame into a trapezoid that converges
                // toward the top, so the road ahead recedes into the distance (the
                // Google-Maps 3D look). Near things (rider, bottom) stay ~undistorted;
                // far things (dest, route ahead) shrink, which is exactly right.
                val inset = w * 0.18f
                tiltSrc[0] = 0f;          tiltSrc[1] = 0f
                tiltSrc[2] = w.toFloat(); tiltSrc[3] = 0f
                tiltSrc[4] = w.toFloat(); tiltSrc[5] = h.toFloat()
                tiltSrc[6] = 0f;          tiltSrc[7] = h.toFloat()
                tiltDst[0] = inset;          tiltDst[1] = 0f
                tiltDst[2] = w - inset;      tiltDst[3] = 0f
                tiltDst[4] = w.toFloat();    tiltDst[5] = h.toFloat()
                tiltDst[6] = 0f;             tiltDst[7] = h.toFloat()
                tiltMatrix.setPolyToPoly(tiltSrc, 0, tiltDst, 0, 4)
                canvas.concat(tiltMatrix)
            }
            canvas.rotate(-f.heading, w / 2f, pivotY)
        }

        // ── Tiles (padded when rotating so corners are covered) ──
        val pad = if (rotate) (maxOf(w, h) * 0.45).toInt() else 0
        val txMin = Math.floorDiv((left - pad).toInt(), ts)
        val tyMin = Math.floorDiv((top - pad).toInt(), ts)
        val txMax = Math.floorDiv((left + w + pad).toInt(), ts)
        val tyMax = Math.floorDiv((top + h + pad).toInt(), ts)
        for (tx in txMin..txMax) for (ty in tyMin..tyMax) {
            val bmp = tiles.get(f.zoom, tx, ty) ?: continue
            val dstL = (tx * ts - left).toFloat()
            val dstT = (ty * ts - top).toFloat()
            tmpRect.set(dstL, dstT, dstL + ts, dstT + ts)
            canvas.drawBitmap(bmp, null, tmpRect, tilePaint)
        }

        // ── Travelled route (grey, behind the rider) — drawn first so blue ahead sits on top ──
        if (f.travelledRoute.size >= 2) {
            routePath.reset()
            routePath.moveTo(sx(f.travelledRoute[0].lng), sy(f.travelledRoute[0].lat))
            for (i in 1 until f.travelledRoute.size) routePath.lineTo(sx(f.travelledRoute[i].lng), sy(f.travelledRoute[i].lat))
            canvas.drawPath(routePath, travelledPaint)
        }

        // ── Road route ahead (blue) ──
        if (f.route.size >= 2) {
            routePath.reset()
            routePath.moveTo(sx(f.route[0].lng), sy(f.route[0].lat))
            for (i in 1 until f.route.size) routePath.lineTo(sx(f.route[i].lng), sy(f.route[i].lat))
            canvas.drawPath(routePath, routeCasing)
            canvas.drawPath(routePath, routePaint)
        }

        // ── Cameras on the route, upright whatever the heading ──
        if (f.zoom >= NEARBY_ZOOM) for (cam in f.cameras) {
            val x = sx(cam.location.lng); val y = sy(cam.location.lat)
            if (Math.abs(x - w / 2f) > w || Math.abs(y - pivotY) > w) continue
            if (rotate) { canvas.save(); canvas.rotate(f.heading, x, y) }
            drawIcon(canvas, if (cam.red) lightIcon else lensIcon, x, y, CAMERA_PIN_R)
            if (rotate) canvas.restore()
        }

        // ── Destination pin ──
        if (f.destLat != null && f.destLng != null) {
            val dx = sx(f.destLng); val dy = sy(f.destLat)
            // Google-style red destination pin (white ring + red fill).
            dotPaint.color = Color.WHITE; canvas.drawCircle(dx, dy, 12f, dotPaint)
            dotPaint.color = googleRed; canvas.drawCircle(dx, dy, 9f, dotPaint)
            dotPaint.color = Color.WHITE; canvas.drawCircle(dx, dy, 3.5f, dotPaint)
        }

        // ── Rider marker (Google blue) ──
        if (f.riderLat != null && f.riderLng != null) {
            val rx = sx(f.riderLng); val ry = sy(f.riderLat)
            val markerColor = when {
                f.gpsLost -> Color.rgb(150, 154, 160)
                f.gpsWeak -> Color.rgb(251, 188, 5)
                else -> routeBlue
            }
            dotPaint.color = Color.argb(
                60,
                Color.red(markerColor),
                Color.green(markerColor),
                Color.blue(markerColor),
            )
            canvas.drawCircle(rx, ry, 17f, dotPaint)
            if (rotate) {
                // Heading-up: blue chevron pointing up (travel direction)
                riderPath.reset()
                riderPath.moveTo(rx, ry - 11f)
                riderPath.lineTo(rx - 7f, ry + 7f)
                riderPath.lineTo(rx + 7f, ry + 7f)
                riderPath.close()
                canvas.save(); canvas.rotate(f.heading, rx, ry)
                dotPaint.color = Color.WHITE; canvas.drawCircle(rx, ry, 9f, dotPaint)
                dotPaint.color = markerColor; canvas.drawPath(riderPath, dotPaint)
                canvas.restore()
            } else {
                dotPaint.color = Color.WHITE; canvas.drawCircle(rx, ry, 8f, dotPaint)
                dotPaint.color = markerColor; canvas.drawCircle(rx, ry, 5.5f, dotPaint)
            }
        }

        if (rotate) canvas.restore()

        // ── Street names, upright whatever the heading (tilted view: skipped) ──
        if (!tilt && f.zoom >= NEARBY_ZOOM && f.riderLat != null && f.riderLng != null) {
            drawStreetNames(canvas, f, w, h, left, top, pivotY)
        }

        // ── ETA pill (screen-space so it stays upright; bottom-centre safe zone) ──
        // The dash is round, so it's kept narrow and centred. Shows ETA only (time +
        // arrival clock) — distance lives on the dash's own widget.
        f.etaPrimary?.let { primary ->
            val secondary = f.etaSecondary
            val padH = 16f; val padV = 5f; val gap = 0f
            val bigFm = etaBigPaint.fontMetrics
            val smallFm = etaSmallPaint.fontMetrics
            val bigH = bigFm.descent - bigFm.ascent
            val smallH = if (secondary != null) smallFm.descent - smallFm.ascent else 0f
            val contentW = maxOf(etaBigPaint.measureText(primary), secondary?.let { etaSmallPaint.measureText(it) } ?: 0f)
            val pillW = (contentW + padH * 2).coerceAtMost(w * 0.6f)
            val pillH = padV * 2 + bigH + (if (secondary != null) gap + smallH else 0f)
            val cxp = w / 2f
            val bottom = h - 16f
            val top = bottom - pillH
            pillRect.set(cxp - pillW / 2f, top, cxp + pillW / 2f, bottom)
            val r = pillH / 2f
            canvas.drawRoundRect(pillRect, r, r, etaBgPaint)
            canvas.drawRoundRect(pillRect, r, r, etaBorderPaint)
            var baseline = top + padV - bigFm.ascent
            canvas.drawText(primary, cxp, baseline, etaBigPaint)
            if (secondary != null) {
                baseline += bigFm.descent + gap - smallFm.ascent
                canvas.drawText(secondary, cxp, baseline, etaSmallPaint)
            }
        }

        if (f.cameraAlert != null && !f.gpsLost && !f.gpsWeak && !f.rerouting) {
            drawCameraPill(canvas, f.cameraAlert, w)
        } else if (f.gpsLost || f.gpsWeak || f.rerouting || f.fuelPill != null) {
            val label = when {
                f.gpsLost -> tiles.text(R.string.dashmap_gps_lost)
                f.gpsWeak -> tiles.text(R.string.dashmap_gps_weak)
                f.rerouting -> tiles.text(R.string.dashmap_rerouting)
                else -> f.fuelPill.orEmpty()
            }
            gpsPillText.color = when {
                f.gpsLost -> googleRed
                f.gpsWeak -> Color.rgb(251, 188, 5)
                f.rerouting -> Color.WHITE
                else -> Color.rgb(251, 188, 5)
            }
            val font = gpsPillText.fontMetrics
            val textHeight = font.descent - font.ascent
            val pillWidth = gpsPillText.measureText(label) + 28f
            val center = w / 2f
            val top = 14f
            val bottom = top + 12f + textHeight
            pillRect.set(center - pillWidth / 2f, top, center + pillWidth / 2f, bottom)
            val radius = (bottom - top) / 2f
            canvas.drawRoundRect(pillRect, radius, radius, etaBgPaint)
            canvas.drawRoundRect(pillRect, radius, radius, etaBorderPaint)
            canvas.drawText(label, center, top + 6f - font.ascent, gpsPillText)
        }

        f.speedSign?.let { drawSpeedSign(canvas, it, w, h) }
        f.weather?.let { drawWeather(canvas, it, w) }

        // No other on-map text overlays — the dash's own widgets show name/turn, and the
        // round bezel clips anything near the top edge.

        // ── Standby when nothing to show (dark text on the light map bg) ──
        if (f.riderLat == null && f.destLat == null) {
            val msg = tiles.text(R.string.dashmap_waiting_gps)
            standbyPaint.getTextBounds(msg, 0, msg.length, textBounds)
            canvas.drawText(msg, (w - textBounds.width()) / 2f, h / 2f, standbyPaint)
        }
    }

    private fun drawIcon(canvas: Canvas, icon: android.graphics.Bitmap, cx: Float, cy: Float, r: Float) {
        tmpRect.set(cx - r, cy - r, cx + r, cy + r)
        canvas.drawBitmap(icon, null, tmpRect, iconPaint)
    }

    /** Top centre, in place of the fuel pill while the camera is close: its icon(s) and the distance. */
    private fun drawCameraPill(canvas: Canvas, alert: NavSessionManager.CameraAlert, w: Int) {
        val r = 14f
        val icons = listOfNotNull(lightIcon.takeIf { alert.red }, lensIcon.takeIf { alert.speed })
        val iconsW = icons.size * (r * 2 + 4f)
        val width = 5f + iconsW + 4f + cameraTextPaint.measureText(alert.text) + 14f
        val top = CAMERA_PILL_TOP; val bottom = top + r * 2 + 10f
        val cy = (top + bottom) / 2f
        pillRect.set(w / 2f - width / 2f, top, w / 2f + width / 2f, bottom)
        canvas.drawRoundRect(pillRect, cy - top, cy - top, cameraPillPaint)
        var x = pillRect.left + 5f
        for (icon in icons) { drawIcon(canvas, icon, x + r, cy, r); x += r * 2 + 4f }
        val fm = cameraTextPaint.fontMetrics
        canvas.drawText(alert.text, x + 4f, cy - (fm.ascent + fm.descent) / 2f, cameraTextPaint)
    }

    /**
     * Right edge, a little above the middle: the dash draws its own turn arrows on the left,
     * and the round bezel clips the corners. Estimated limits get a lighter ring, as on the
     * phone; over the limit a red halo surrounds the sign.
     */
    private fun drawSpeedSign(canvas: Canvas, sign: NavSessionManager.SpeedSign, w: Int, h: Int) {
        val r = SIGN_R
        val cx = w - SIGN_EDGE - r
        val cy = h * 0.42f
        if (sign.over) canvas.drawCircle(cx, cy, r + 7f, signHaloPaint)
        canvas.drawCircle(cx, cy + 2f, r, signShadowPaint)
        signRingPaint.color = if (sign.limit.estimated) Color.rgb(229, 115, 115) else Color.rgb(211, 47, 47)
        canvas.drawCircle(cx, cy, r, signRingPaint)
        canvas.drawCircle(cx, cy, r - 6f, signDiscPaint)
        val text = sign.limit.kmh.toString()
        signTextPaint.textSize = if (text.length >= 3) 22f else 26f
        val fm = signTextPaint.fontMetrics
        canvas.drawText(text, cx, cy - (fm.ascent + fm.descent) / 2f, signTextPaint)
    }

    private fun weatherBox(badge: NavSessionManager.WeatherBadge, w: Int): RectF {
        val width = maxOf(56f, weatherText.measureText(badge.text) + 16f)
        // Centred under the speed sign: at this height the round screen is wider than up there.
        val cx = w - SIGN_EDGE - SIGN_R
        return RectF(cx - width / 2f, WEATHER_TOP, cx + width / 2f, WEATHER_TOP + 50f)
    }

    private fun drawWeather(canvas: Canvas, badge: NavSessionManager.WeatherBadge, w: Int) {
        val box = weatherBox(badge, w)
        canvas.drawRoundRect(box, 14f, 14f, etaBgPaint)
        canvas.drawRoundRect(box, 14f, 14f, etaBorderPaint)
        drawHazard(canvas, badge.hazard, box.centerX(), box.top + 17f)
        canvas.drawText(badge.text, box.centerX(), box.bottom - 8f, weatherText)
    }

    /** About 24 px wide, in the colour the phone gives the same hazard. */
    private fun drawHazard(canvas: Canvas, hazard: Hazard, x: Float, y: Float) {
        val p = weatherPaint
        p.color = hazard.color.toArgb()
        p.strokeWidth = 2.5f
        fun line(x0: Float, y0: Float, x1: Float, y1: Float) = canvas.drawLine(x + x0, y + y0, x + x1, y + y1, p)
        fun shape(style: Paint.Style, build: Path.() -> Unit) {
            weatherPath.rewind()
            weatherPath.build()
            weatherPath.offset(x, y)
            p.style = style
            canvas.drawPath(weatherPath, p)
        }
        when (hazard) {
            Hazard.RAIN -> shape(Paint.Style.FILL) {
                moveTo(0f, -12f); cubicTo(4f, -6f, 8f, -2f, 8f, 3f)
                cubicTo(8f, 13f, -8f, 13f, -8f, 3f); cubicTo(-8f, -2f, -4f, -6f, 0f, -12f); close()
            }
            Hazard.STORM -> shape(Paint.Style.FILL) {
                moveTo(3f, -12f); lineTo(-8f, 2f); lineTo(-1f, 2f); lineTo(-3f, 12f); lineTo(8f, -3f); lineTo(1f, -3f); close()
            }
            Hazard.SNOW, Hazard.FREEZING_RAIN -> for (i in 0 until 3) {
                canvas.save()
                canvas.rotate(60f * i, x, y)
                line(0f, -11f, 0f, 11f)
                line(0f, -7f, -3.5f, -10.5f); line(0f, -7f, 3.5f, -10.5f)
                line(0f, 7f, -3.5f, 10.5f); line(0f, 7f, 3.5f, 10.5f)
                canvas.restore()
            }
            Hazard.WIND -> shape(Paint.Style.STROKE) {
                moveTo(-12f, -3f); lineTo(3f, -3f); cubicTo(10f, -3f, 9f, -12f, 2f, -10f)
                moveTo(-9f, 2f); lineTo(8f, 2f); cubicTo(14f, 2f, 13f, 11f, 6f, 9f)
                moveTo(-12f, 7f); lineTo(-1f, 7f)
            }
            Hazard.FOG -> {
                line(-8f, -8f, 8f, -8f); line(-12f, -2.5f, 6f, -2.5f); line(-6f, 3f, 12f, 3f); line(-9f, 8.5f, 7f, 8.5f)
            }
        }
    }

    /** A straight on-screen stretch of a named street, from (x0, y0) to (x1, y1). */
    private class NameSpot(val text: String, val rank: Int, val len: Float,
                           val x0: Float, val y0: Float, val x1: Float, val y1: Float, val angle: Float)

    /**
     * Labels the streets around the rider, placed along the longest straight stretch of each
     * street that is on screen, turned to follow it but never upside down. Bigger roads first;
     * a name is skipped when it doesn't fit its stretch or would cover the route, the rider,
     * the speed sign, the weather badge, a camera, the top pill or another name. The edges are kept clear for the bezel.
     */
    private fun drawStreetNames(canvas: Canvas, f: Frame, w: Int, h: Int, left: Double, top: Double, pivotY: Float) {
        val roads = tiles.roadNames(f.riderLat ?: return, f.riderLng ?: return)
        if (roads.isEmpty()) return
        val world = Mercator.TILE_SIZE * Math.pow(2.0, f.zoom.toDouble())
        val rad = Math.toRadians(if (f.headingUp) -f.heading.toDouble() else 0.0)
        val cosA = Math.cos(rad).toFloat(); val sinA = Math.sin(rad).toFloat()
        val cxs = w / 2f
        fun scrX(fx: Double, fy: Double): Float {
            val x = (fx * world - left).toFloat() - cxs; val y = (fy * world - top).toFloat() - pivotY
            return cxs + x * cosA - y * sinA
        }
        fun scrY(fx: Double, fy: Double): Float {
            val x = (fx * world - left).toFloat() - cxs; val y = (fy * world - top).toFloat() - pivotY
            return pivotY + x * sinA + y * cosA
        }
        val margin = 26f
        val safe = RectF(margin, margin, w - margin, h - margin)

        // Best straight stretch per name: consecutive segments within ~10° of each other.
        val best = HashMap<String, NameSpot>()
        for (road in roads) {
            val p = road.points
            val n = p.size / 2
            if (n < 2) continue
            val xs = FloatArray(n) { scrX(p[it * 2], p[it * 2 + 1]) }
            val ys = FloatArray(n) { scrY(p[it * 2], p[it * 2 + 1]) }
            val text = shortName(road.name)
            // Clip each segment to the safe area and join consecutive pieces that keep the
            // same direction (within ~10°) into one straight stretch.
            var runX0 = 0f; var runY0 = 0f; var runX1 = 0f; var runY1 = 0f
            var runAngle = 0.0; var inRun = false
            fun finish() {
                if (!inRun) return
                inRun = false
                val dx = runX1 - runX0; val dy = runY1 - runY0
                val len = Math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
                val prev = best[text]
                if (prev == null || len > prev.len) {
                    var ang = Math.toDegrees(Math.atan2(dy.toDouble(), dx.toDouble())).toFloat()
                    if (ang > 90f) ang -= 180f else if (ang < -90f) ang += 180f
                    best[text] = NameSpot(text, road.rank, len, runX0, runY0, runX1, runY1, ang)
                }
            }
            for (k in 0 until n - 1) {
                val c = clip(xs[k], ys[k], xs[k + 1], ys[k + 1], safe)
                if (c == null) { finish(); continue }
                val ang = Math.atan2((ys[k + 1] - ys[k]).toDouble(), (xs[k + 1] - xs[k]).toDouble())
                var d = Math.abs(ang - runAngle); if (d > Math.PI) d = 2 * Math.PI - d
                val joins = inRun && d <= Math.toRadians(10.0) &&
                    Math.abs(c[0] - runX1) < 1f && Math.abs(c[1] - runY1) < 1f
                if (!joins) { finish(); runX0 = c[0]; runY0 = c[1]; runAngle = ang; inRun = true }
                runX1 = c[2]; runY1 = c[3]
            }
            finish()
        }
        if (best.isEmpty()) return

        // Things a name must not cover: the rider, the route ahead, the sign, the top and bottom pills.
        placedBoxes.clear()
        val obstacles = ArrayList<RectF>()
        obstacles.add(RectF(cxs - 22f, pivotY - 22f, cxs + 22f, pivotY + 22f))
        obstacles.add(RectF(w - SIGN_EDGE - 68f, h * 0.42f - 38f, w - SIGN_EDGE + 8f, h * 0.42f + 38f))
        obstacles.add(RectF(w * 0.25f, 0f, w * 0.75f, 52f))
        if (f.etaPrimary != null) obstacles.add(RectF(cxs - 60f, h - 70f, cxs + 60f, h - 14f))
        f.weather?.let { obstacles.add(weatherBox(it, w)) }
        for (cam in f.cameras) {
            val x = scrX(lngToFrac(cam.location.lng), latToFrac(cam.location.lat))
            val y = scrY(lngToFrac(cam.location.lng), latToFrac(cam.location.lat))
            if (safe.contains(x, y)) obstacles.add(RectF(x - CAMERA_PIN_R, y - CAMERA_PIN_R, x + CAMERA_PIN_R, y + CAMERA_PIN_R))
        }

        val font = nameText.fontMetrics
        val textH = font.descent - font.ascent
        var placed = 0
        for (spot in best.values.sortedWith(compareBy<NameSpot>({ it.rank }, { -it.len }))) {
            if (placed >= 7) break
            val tw = nameText.measureText(spot.text)
            if (tw + 16f > spot.len) continue
            // Axis-aligned box around the turned label.
            val a = Math.toRadians(spot.angle.toDouble())
            val hw = (Math.abs(Math.cos(a)) * tw / 2 + Math.abs(Math.sin(a)) * textH / 2).toFloat() + 3f
            val hh = (Math.abs(Math.sin(a)) * tw / 2 + Math.abs(Math.cos(a)) * textH / 2).toFloat() + 3f
            // Middle of the stretch first, then further out, so a cross street still gets its
            // name beside the route instead of on top of it.
            val room = (tw / 2f + 6f) / spot.len
            var box: RectF? = null
            var bx = 0f; var by = 0f
            for (t in floatArrayOf(0.5f, 0.32f, 0.68f, 0.18f, 0.82f)) {
                if (t < room || t > 1f - room) continue
                val x = spot.x0 + (spot.x1 - spot.x0) * t; val y = spot.y0 + (spot.y1 - spot.y0) * t
                val b = RectF(x - hw, y - hh, x + hw, y + hh)
                if (obstacles.any { RectF.intersects(it, b) } || placedBoxes.any { RectF.intersects(it, b) }) continue
                if (routeCrosses(f, b, ::scrX, ::scrY)) continue
                box = b; bx = x; by = y; break
            }
            if (box == null) continue
            canvas.save()
            canvas.translate(bx, by)
            canvas.rotate(spot.angle)
            val base = -(font.ascent + font.descent) / 2f
            canvas.drawText(spot.text, 0f, base, nameHalo)
            canvas.drawText(spot.text, 0f, base, nameText)
            canvas.restore()
            placedBoxes.add(box)
            placed++
        }
    }

    /** True when the route ahead passes through [box] (checked every few pixels). */
    private fun routeCrosses(f: Frame, box: RectF, scrX: (Double, Double) -> Float, scrY: (Double, Double) -> Float): Boolean {
        val r = f.route
        if (r.size < 2) return false
        var px = scrX(lngToFrac(r[0].lng), latToFrac(r[0].lat)); var py = scrY(lngToFrac(r[0].lng), latToFrac(r[0].lat))
        for (k in 1 until r.size) {
            val qx = scrX(lngToFrac(r[k].lng), latToFrac(r[k].lat)); val qy = scrY(lngToFrac(r[k].lng), latToFrac(r[k].lat))
            val steps = (Math.hypot((qx - px).toDouble(), (qy - py).toDouble()) / 6).toInt().coerceIn(1, 400)
            for (s in 0..steps) {
                val t = s / steps.toFloat()
                if (box.contains(px + (qx - px) * t, py + (qy - py) * t)) return true
            }
            px = qx; py = qy
        }
        return false
    }

    /** Segment clipped to [r] (Liang–Barsky): x0, y0, x1, y1, or null when it misses. */
    private fun clip(x0: Float, y0: Float, x1: Float, y1: Float, r: RectF): FloatArray? {
        val dx = x1 - x0; val dy = y1 - y0
        var t0 = 0f; var t1 = 1f
        val p = floatArrayOf(-dx, dx, -dy, dy)
        val q = floatArrayOf(x0 - r.left, r.right - x0, y0 - r.top, r.bottom - y0)
        for (i in 0..3) {
            if (p[i] == 0f) { if (q[i] < 0f) return null; continue }
            val t = q[i] / p[i]
            if (p[i] < 0f) { if (t > t1) return null; if (t > t0) t0 = t }
            else { if (t < t0) return null; if (t < t1) t1 = t }
        }
        return floatArrayOf(x0 + t0 * dx, y0 + t0 * dy, x0 + t1 * dx, y0 + t1 * dy)
    }

    private fun lngToFrac(lng: Double) = Mercator.lngToTileX(lng, 0)
    private fun latToFrac(lat: Double) = Mercator.latToTileY(lat, 0)

    /** Common Spanish street-name words shortened so names fit the small screen. */
    private fun shortName(name: String): String = name
        .replace(Regex("^Avenida "), "Av. ")
        .replace(Regex("\\bDoctor "), "Dr. ")
        .replace(Regex("\\bGeneral "), "Gral. ")
        .replace(Regex("\\bPresidente "), "Pres. ")
        .replace(Regex("\\bIngeniero "), "Ing. ")
        .replace(Regex("^Autopista "), "Au. ")
}

/** Gap (px) between the speed sign and the right edge, clear of the round bezel. */
private const val SIGN_EDGE = 58f
private const val SIGN_R = 30f

/** Top (px) of the weather badge, just below the speed sign and its halo. */
private const val WEATHER_TOP = 170f

/** Radius (px) of the camera icons on the map. */
private const val CAMERA_PIN_R = 15f

/** Zoomed further out than this, street names and camera pins would pile up over the route. */
private const val NEARBY_ZOOM = 15
// Below the top of the round bezel, where the pill sat too high (ride of 2026-12-20).
private const val CAMERA_PILL_TOP = 24f
