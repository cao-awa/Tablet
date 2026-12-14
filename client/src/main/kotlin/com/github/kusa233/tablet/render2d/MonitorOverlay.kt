package com.github.kusa233.tablet.render2d

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.g2d.SpriteBatch
import com.github.kusa233.tablet.server.Patient
import com.github.kusa233.tablet.bridge.PhysiologyBridge
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.PI

/**
 * Bedside patient monitor overlay, opened by right-clicking a patient.
 *
 * Shows only what a real ECG/anaesthesia monitor shows here: the sweeping
 * ECG trace, heart rate, respiratory rate, SpO2 and a non-invasive blood
 * pressure that is re-measured once a minute.
 *
 * The trace is drawn into a scrolling buffer: every column is generated
 * once (with a little per-column noise) and then only shifts, so the QRS
 * amplitude never changes after a sample has been emitted.
 *
 * All text is drawn through the built-in 5x7 pixel font into the backing
 * pixmap — a single code path, no I18N.
 */
class MonitorOverlay(private val scene: RoomScene) {

    companion object {
        /** Source pixmap size; the overlay is blitted at [SCALE]. */
        const val SRC_W = 280
        const val SRC_H = 170
        const val SCALE = 3f

        /** Constant paper speed in pixels per second (real-monitor time axis). */
        private const val PAPER_SPEED_PX = 70f

        /** How often the NIBP cuff re-measures (seconds). */
        private const val NIBP_PERIOD = 60f

        /** One cardiac cycle as a sum of gaussians; returns about -0.35..1.0. */
        private fun ecg(t: Float): Float {
            fun g(mu: Float, s: Float): Float {
                val d = t - mu
                return exp(-(d * d) / (2f * s * s))
            }
            var v = 0.16f * g(0.20f, 0.028f)     // P wave
            v -= 0.12f * g(0.300f, 0.009f)       // Q
            v += 1.00f * g(0.320f, 0.011f)       // R
            v -= 0.22f * g(0.340f, 0.009f)       // S
            v += 0.26f * g(0.520f, 0.048f)       // T
            return v
        }
    }

    // Trace geometry inside the source pixmap.
    private val traceX = 96
    private val traceTop = 30
    private val traceW = 176
    private val traceH = 118

    private val pixmap = Pixmap(SRC_W, SRC_H, Pixmap.Format.RGBA8888)
    private val texture = Texture(pixmap).apply {
        setFilter(Texture.TextureFilter.Nearest, Texture.TextureFilter.Nearest)
    }

    private var open = false
    private var patient: Patient? = null

    // --- scrolling trace buffer ---
    private val colY = IntArray(traceW)
    private var pxAccum = 0f
    private var beatPhase = 0f
    private val rnd = java.util.Random()

    // --- cached NIBP (only measured once a minute) ---
    private var nibpSys = 0
    private var nibpDia = 0
    private var nibpTimer = NIBP_PERIOD
    private var nibpValid = false

    fun isOpen(): Boolean = open
    fun currentPatient(): Patient? = patient

    fun open(p: Patient) {
        patient = p
        open = true
        primeTrace(p.bloodGas.heartRate.toFloat().coerceIn(20f, 220f))
        nibpTimer = NIBP_PERIOD
        nibpValid = false
    }

    fun close() {
        open = false
        patient = null
    }

    /** Fill the trace buffer so the waveform is complete the instant it opens. */
    private fun primeTrace(hrPrime: Float) {
        pxAccum = 0f
        beatPhase = 0f
        for (i in 0 until traceW) {
            // Prime backwards in time: older columns are further to the left.
            val beatAtI = beatPhase - (traceW - 1 - i) * (hrPrime / 60f / PAPER_SPEED_PX)
            colY[i] = waveformY(beatAtI % 1f)
        }
    }

    /** How many trace columns have been generated since the overlay opened. */
    private var emittedColumns = 0L

    /**
     * Height of one trace column; generated once, never changes afterwards.
     * Arrhythmia-aware: the grade (from the Scala model) distorts the cycle
     * with PVCs, torsades undulation or VF chaos.
     */
    private fun waveformY(phase: Float): Int {
        val p = patient
        val telemetry = if (p != null) {
            PhysiologyBridge.muscleTelemetry(p.bloodGas, p.params)
        } else null
        val grade = telemetry?.arrhythmiaGrade ?: 0
        val noise = (rnd.nextFloat() - 0.5f) * 0.035f
        val beatIndex = (emittedColumns / (traceW / 3f)).toInt()
        var v = ecg(phase) + noise

        when (grade) {
            1 -> if (beatIndex % 4 == 2 && phase in 0.60f..0.75f) {
                // Premature ventricular contraction: a wide, inverted beat.
                v -= 0.35f * exp(-((phase - 0.66f) * (phase - 0.66f)) / (2f * 0.03f * 0.03f))
            }
            2 -> {
                // Torsades: the whole complex twists around the baseline.
                val twist = (sin(phase * 2.0 * PI) * 0.5).toFloat()
                v += twist * 0.45f
                if (beatIndex % 3 == 1 && phase in 0.58f..0.72f) {
                    v -= 0.30f * exp(-((phase - 0.64f) * (phase - 0.64f)) / (2f * 0.025f * 0.025f))
                }
            }
            3 -> {
                // Ventricular fibrillation: chaotic low-amplitude noise,
                // no recognizable complexes.
                v = 0.10f * sin(phase * 40f) + (rnd.nextFloat() - 0.5f) * 0.25f
            }
        }
        val y = traceH * 0.80f - v * traceH * 0.62f
        return y.toInt().coerceIn(0, traceH - 1)
    }

    /** Advance the animation; called every frame while the overlay is open. */
    fun update(delta: Float) {
        if (!open) return
        val p = patient ?: run { close(); return }
        if (scene.app.patients.get(p.id) == null) {
            close()
            return
        }
        val hr = p.bloodGas.heartRate.toFloat().coerceIn(20f, 220f)

        // Real-monitor model: the paper speed is CONSTANT, so a faster heart
        // shows up as MORE (and narrower) complexes across the window. The
        // scroll rate is time-based (pixels per second), and each new column
        // samples the waveform at the current beat phase, which advances
        // with real time (hr/60 cycles per second).
        val pxPerSecond = PAPER_SPEED_PX
        pxAccum += pxPerSecond * delta.coerceAtMost(0.1f)
        var guard = 0
        while (pxAccum >= 1f && guard++ < traceW) {
            pxAccum -= 1f
            for (i in 0 until traceW - 1) colY[i] = colY[i + 1]
            colY[traceW - 1] = waveformY(beatPhase)
            beatPhase = (beatPhase + hr / 60f / pxPerSecond) % 1f
        }

        // NIBP: a fresh cuff measurement once a minute.
        nibpTimer += delta
        if (!nibpValid || nibpTimer >= NIBP_PERIOD) {
            measureNibp(p)
            nibpTimer = 0f
        }
    }

    private fun measureNibp(p: Patient) {
        val map = p.bloodGas.map.coerceIn(20.0, 200.0)
        nibpSys = Math.round(map + map / 3.0).toInt()
        nibpDia = Math.round(map * 2.0 / 3.0).toInt()
        nibpValid = true
    }

    // ------------------------------------------------------------------
    // Drawing
    // ------------------------------------------------------------------

    fun render(batch: SpriteBatch) {
        if (!open) return
        redraw()
        val p = patient ?: return

        val w = SRC_W * SCALE
        val h = SRC_H * SCALE
        val x = (scene.windowW - w) / 2f
        val y = (scene.windowH - h) / 2f

        // Dim the room behind the monitor.
        batch.setColor(0f, 0f, 0f, 0.62f)
        batch.draw(whiteTex, 0f, 0f, scene.windowW, scene.windowH)
        // Bezel.
        batch.setColor(0.42f, 0.48f, 0.45f, 1f)
        batch.draw(whiteTex, x - 10f, y - 10f, w + 20f, h + 20f)
        batch.setColor(0.10f, 0.12f, 0.11f, 1f)
        batch.draw(whiteTex, x - 4f, y - 4f, w + 8f, h + 8f)
        // Screen.
        batch.setColor(1f, 1f, 1f, 1f)
        batch.draw(texture, x, y, w, h)
        // Caption under the screen.
        PixelFont2d.drawTop(
            batch, "ESC OR RIGHT-CLICK TO CLOSE", x + 4f, y - 40f, 3f,
            Color(0.62f, 0.70f, 0.64f, 1f)
        )
    }

    private val whiteTex: Texture = run {
        val pm = Pixmap(1, 1, Pixmap.Format.RGBA8888)
        pm.setColor(1f, 1f, 1f, 1f)
        pm.fill()
        Texture(pm).also { pm.dispose() }
    }

    private fun redraw() {
        val p = patient
        val bg = p?.bloodGas
        val d = p?.derived
        val c = Color()

        val green = Color(0.25f, 1f, 0.42f, 1f)
        val cyan = Color(0.45f, 0.95f, 1f, 1f)
        val yellow = Color(1f, 0.92f, 0.38f, 1f)
        val white = Color(0.92f, 0.95f, 0.92f, 1f)
        val red = Color(1f, 0.42f, 0.34f, 1f)
        val dim = Color(0.50f, 0.62f, 0.52f, 1f)

        // Background + grid.
        c.set(0.02f, 0.06f, 0.04f, 1f)
        pixmap.setColor(c)
        pixmap.fill()
        c.set(0.06f, 0.17f, 0.10f, 1f)
        pixmap.setColor(c)
        for (gx in traceX..(traceX + traceW) step 8) pixmap.drawLine(gx, traceTop, gx, traceTop + traceH)
        for (gy in traceTop..(traceTop + traceH) step 8) pixmap.drawLine(traceX, gy, traceX + traceW, gy)
        c.set(0.10f, 0.26f, 0.15f, 1f)
        pixmap.setColor(c)
        for (gx in traceX..(traceX + traceW) step 32) pixmap.drawLine(gx, traceTop, gx, traceTop + traceH)
        for (gy in traceTop..(traceTop + traceH) step 32) pixmap.drawLine(traceX, gy, traceX + traceW, gy)
        pixmap.drawRectangle(traceX, traceTop, traceW, traceH)

        // Header band.
        c.set(0.07f, 0.20f, 0.11f, 1f)
        pixmap.setColor(c)
        pixmap.fillRectangle(0, 0, SRC_W, 20)

        // Header: bed number + patient name.
        val bed = if (p != null) scene.bedIndexFor(p).coerceAtLeast(0) + 1 else 0
        PixelFont5x7.draw(pixmap, "BED $bed", 8, 5, 1, green)
        if (p != null) {
            PixelFont5x7.drawRight(pixmap, p.name.uppercase().take(18), SRC_W - 8, 5, 1, white)
        } else {
            PixelFont5x7.drawRight(pixmap, "IDLE", SRC_W - 8, 5, 1, dim)
        }

        // Vitals, left column. Values are larger; labels sit right above.
        if (p == null) {
            PixelFont5x7.draw(pixmap, "IDLE", 8, 60, 2, dim)
            texture.draw(pixmap, 0, 0)
            return
        }

        val hr = Math.round(bg!!.heartRate).toInt()
        val hrColor = if (hr in 50..110) green else red
        PixelFont5x7.draw(pixmap, "HR", 8, 24, 1, green)
        // During ventricular fibrillation the pulseless heart has no
        // measurable rate: the value reads N/A. A dead patient reads N/A on
        // every vital sign.
        val tel = PhysiologyBridge.muscleTelemetry(bg, p.params)
        val vfib = tel.arrhythmiaGrade == 3
        val dead = PhysiologyBridge.isDead(bg, p.params) || bg.vfTicks() > 450
        if (dead) {
            PixelFont5x7.draw(pixmap, "N/A", 8, 34, 3, red)
            PixelFont5x7.draw(pixmap, "N/A", 8, 76, 2, red)
            PixelFont5x7.draw(pixmap, "N/A", 8, 112, 2, red)
            PixelFont5x7.draw(pixmap, "N/A", 8, 142, 2, red)
            // DEATH banner over the flat trace.
            PixelFont5x7.draw(pixmap, "DEATH", traceX + traceW / 2 - 30, traceTop + 3, 3, red)
            // Flat line trace: asystole.
            c.set(0.25f, 1f, 0.42f, 1f)
            pixmap.setColor(c)
            val midY = traceTop + traceH / 2
            pixmap.drawLine(traceX, midY, traceX + traceW, midY)
            texture.draw(pixmap, 0, 0)
            return
        }
        if (vfib) {
            PixelFont5x7.draw(pixmap, "N/A", 8, 34, 3, red)
        } else {
            PixelFont5x7.draw(pixmap, hr.toString(), 8, 34, 3, hrColor)
        }

        val spo2 = Math.round(d!!.sO2).toInt()
        val spo2Color = if (spo2 >= 94) cyan else red
        PixelFont5x7.draw(pixmap, "SPO2", 8, 66, 1, cyan)
        PixelFont5x7.draw(pixmap, spo2.toString(), 8, 76, 2, spo2Color)

        val rr = Math.round(d.respRateMeasured).toInt()
        PixelFont5x7.draw(pixmap, "RR", 8, 102, 1, white)
        PixelFont5x7.draw(pixmap, rr.toString(), 8, 112, 2, white)

        PixelFont5x7.draw(pixmap, "NIBP", 8, 132, 1, yellow)
        if (nibpValid) {
            PixelFont5x7.draw(pixmap, "$nibpSys/$nibpDia", 8, 142, 2, yellow)
        } else {
            PixelFont5x7.draw(pixmap, "MEASURING", 8, 142, 2, dim)
        }

        // Stimulant-overload alarms: arrhythmia grade shown over the trace.
        when (tel.arrhythmiaGrade) {
            1 -> PixelFont5x7.draw(pixmap, "PVC", traceX + 4, traceTop + 3, 1, yellow)
            2 -> PixelFont5x7.draw(pixmap, "TORSADES", traceX + 4, traceTop + 3, 1, red)
            3 -> PixelFont5x7.draw(pixmap, "V-FIB", traceX + 4, traceTop + 3, 1, red)
        }

        // ECG sweep trace. Drawn with a light 3/4-width line: the source
        // pixmap is 1 px per column, so a step of 4 columns per dot keeps the
        // stroke 25% thinner while staying continuous at the blit scale.
        c.set(0.25f, 1f, 0.42f, 1f)
        pixmap.setColor(c)
        val dotEvery = 4
        for (i in 1 until traceW) {
            if (i % dotEvery == 0) {
                pixmap.drawPixel(traceX + i, traceTop + colY[i])
            } else {
                pixmap.drawLine(
                    traceX + i - 1, traceTop + colY[i - 1],
                    traceX + i, traceTop + colY[i]
                )
            }
        }

        texture.draw(pixmap, 0, 0)
    }

    fun dispose() {
        pixmap.dispose()
        texture.dispose()
        whiteTex.dispose()
    }
}