package com.github.kusa233.tablet.render2d

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.g2d.SpriteBatch
import com.github.kusa233.tablet.persistence.BloodResultData
import com.github.kusa233.tablet.server.Patient

/**
 * Patient chart overlay, opened by right-clicking a PATIENT (the bed).
 *
 * Layout: a paper sheet with a vertical tab bar on the right edge. Tab 1
 * shows the patient's own information (name, sex, age, weight, temperature),
 * tab 2 shows the blood test results taken once at admission and stored in
 * JSON (an immutable snapshot).
 *
 * All text is drawn through the built-in 5x7 pixel font into the backing
 * pixmap — a single code path, no I18N.
 */
class BloodResultOverlay(private val scene: RoomScene) {

    companion object {
        /** Data area (left of the tab bar). */
        const val SRC_W = 300
        const val SRC_H = 200
        const val TAB_W = 54
        const val SCALE = 3f
        private const val ROWS_PER_PAGE = 8

        /** Chart tabs. */
        private const val TAB_INFO = 0
        private const val TAB_BLOOD = 1
    }

    private val pixmap = Pixmap(SRC_W + TAB_W, SRC_H, Pixmap.Format.RGBA8888)
    private val texture = Texture(pixmap).apply {
        setFilter(Texture.TextureFilter.Nearest, Texture.TextureFilter.Nearest)
    }

    private var open = false
    private var data: BloodResultData? = null
    private var patient: Patient? = null
    private var page = 0
    private var tab = TAB_INFO

    fun isOpen(): Boolean = open

    /** Open on the patient's own information (the first tab). */
    fun open(p: Patient, result: BloodResultData) {
        patient = p
        data = result
        page = 0
        tab = TAB_INFO
        open = true
    }

    fun close() {
        open = false
        patient = null
        data = null
    }

    /** Page forward; wraps tabs and pages as one cycle. */
    fun nextPage() {
        if (tab == TAB_INFO) {
            tab = TAB_BLOOD
            page = 0
            return
        }
        data?.let { d ->
            val pages = (d.rows.size + ROWS_PER_PAGE - 1) / ROWS_PER_PAGE
            val next = page + 1
            if (next >= pages) {
                tab = TAB_INFO
                page = 0
            } else {
                page = next
            }
        } ?: run {
            tab = TAB_INFO
            page = 0
        }
    }

    /** Page backward; mirrors [nextPage] in reverse. */
    fun prevPage() {
        if (tab == TAB_INFO) {
            data?.let { d ->
                tab = TAB_BLOOD
                val pages = (d.rows.size + ROWS_PER_PAGE - 1) / ROWS_PER_PAGE
                page = pages - 1
            }
            return
        }
        if (page > 0) page -= 1 else tab = TAB_INFO
    }

    /** Mouse click on the tab bar (window px, y-down): switch tabs only. */
    fun handleTabClick(wx: Float, wy: Float): Boolean {
        if (!open) return false
        val w = (SRC_W + TAB_W) * SCALE
        val h = SRC_H * SCALE
        val px = (scene.windowW - w) / 2f - TAB_W * SCALE
        val pyTop = (scene.windowH - h) / 2f
        val gx = (wx - px) / SCALE
        val gy = (wy - pyTop) / SCALE
        // Tab buttons live at pixmap x in [SRC_W+3, SRC_W+TAB_W-3).
        if (gx < SRC_W + 3 || gx > SRC_W + TAB_W - 3) return false
        // Buttons at pixmap py 6..28 (INFO) and 34..56 (BLOOD).
        if (gy >= 6 && gy < 28) {
            tab = TAB_INFO
            page = 0
            return true
        }
        if (gy >= 34 && gy < 56) {
            tab = TAB_BLOOD
            page = 0
            return true
        }
        return false
    }

    fun render(batch: SpriteBatch) {
        if (!open) return
        val d = data ?: return
        redraw(d)

        val w = (SRC_W + TAB_W) * SCALE
        val h = SRC_H * SCALE
        val x = (scene.windowW - w) / 2f - TAB_W * SCALE
        val y = (scene.windowH - h) / 2f

        // Dim the room behind the chart.
        batch.setColor(0f, 0f, 0f, 0.62f)
        batch.draw(whiteTex, 0f, 0f, scene.windowW, scene.windowH)
        // Paper bezel.
        batch.setColor(0.30f, 0.34f, 0.36f, 1f)
        batch.draw(whiteTex, x - 10f, y - 10f, w + 20f, h + 20f)
        batch.setColor(0.94f, 0.95f, 0.92f, 1f)
        batch.draw(whiteTex, x - 4f, y - 4f, w + 8f, h + 8f)
        // Sheet.
        batch.setColor(1f, 1f, 1f, 1f)
        batch.draw(texture, x, y, w, h)
        // Caption.
        PixelFont2d.drawTop(
            batch, "ESC OR RIGHT-CLICK TO CLOSE", x + 4f, y - 46f, 3f,
            Color(0.62f, 0.70f, 0.64f, 1f)
        )
    }

    private val whiteTex: Texture = run {
        val pm = Pixmap(1, 1, Pixmap.Format.RGBA8888)
        pm.setColor(1f, 1f, 1f, 1f)
        pm.fill()
        Texture(pm).also { pm.dispose() }
    }

    private fun redraw(d: BloodResultData) {
        val c = Color()
        val black = Color(0.07f, 0.09f, 0.08f, 1f)
        val gray = Color(0.45f, 0.48f, 0.46f, 1f)
        val dark = Color(0.28f, 0.32f, 0.30f, 1f)
        val red = Color(0.78f, 0.18f, 0.12f, 1f)

        // Paper background for the data area.
        c.set(0.96f, 0.97f, 0.94f, 1f)
        pixmap.setColor(c)
        pixmap.fillRectangle(0, 0, SRC_W, SRC_H)

        // Tab bar on the right.
        c.set(0.82f, 0.86f, 0.80f, 1f)
        pixmap.setColor(c)
        pixmap.fillRectangle(SRC_W, 0, TAB_W, SRC_H)
        pixmap.setColor(0.60f, 0.65f, 0.58f, 1f)
        pixmap.drawLine(SRC_W, 0, SRC_W, SRC_H)

        // Tab buttons (labels drawn below as text).
        for ((index, ty) in listOf(TAB_INFO to 6, TAB_BLOOD to 34)) {
            val selected = tab == index
            c.set(if (selected) Color(0.30f, 0.55f, 0.38f, 1f) else Color(0.90f, 0.92f, 0.88f, 1f))
            pixmap.setColor(c)
            pixmap.fillRectangle(SRC_W + 3, ty, TAB_W - 6, 22)
        }

        val p = patient
        if (tab == TAB_INFO) drawPatientInfo(d, p, black, gray, dark, red)
        else drawBloodResults(d, p, black, gray, dark, red)

        texture.draw(pixmap, 0, 0)
    }

    /** Tab 1: the patient's own information (name, sex, age, weight, temp). */
    private fun drawPatientInfo(d: BloodResultData, p: Patient?, black: Color, gray: Color, dark: Color, red: Color) {
        // Header band.
        val c = Color(0.88f, 0.91f, 0.87f, 1f)
        pixmap.setColor(c)
        pixmap.fillRectangle(0, 0, SRC_W, 22)
        PixelFont5x7.draw(pixmap, "PATIENT INFO", 8, 9, 1, dark)
        PixelFont5x7.drawRight(pixmap, d.patientName.uppercase().take(16), SRC_W - 8, 8, 1, dark)

        // Tab bar labels.
        PixelFont5x7.draw(pixmap, "INFO", SRC_W + 8, 14, 1, if (tab == TAB_INFO) Color.WHITE else dark)
        PixelFont5x7.draw(pixmap, "BLOOD", SRC_W + 8, 44, 1, if (tab == TAB_BLOOD) Color.WHITE else dark)
        PixelFont5x7.draw(pixmap, "CLICK", SRC_W + 8, 76, 1, gray)
        PixelFont5x7.draw(pixmap, "TABS", SRC_W + 8, 88, 1, gray)
        PixelFont5x7.draw(pixmap, "ARROWS", SRC_W + 8, 108, 1, gray)
        PixelFont5x7.draw(pixmap, "PAGE", SRC_W + 8, 120, 1, gray)

        if (p == null) return
        val params = p.params

        // Key/value rows: only the essentials a chart carries.
        val rows = listOf(
            "NAME" to p.name.take(14),
            "SEX" to params.sex(),
            "AGE" to "${params.ageYears()} Y",
            "WEIGHT" to "%.0f KG".format(params.weightKg()),
            "TEMP" to "%.1f C".format(p.bloodGas.temperature),
        )
        var y = 36
        for ((label, value) in rows) {
            PixelFont5x7.draw(pixmap, label, 8, y, 1, gray)
            PixelFont5x7.drawRight(pixmap, value.uppercase(), SRC_W - 8, y, 1, black)
            y += 18
        }
    }

    /** Tab 2: the immutable blood test snapshot. */
    private fun drawBloodResults(d: BloodResultData, p: Patient?, black: Color, gray: Color, dark: Color, red: Color) {
        // Header band.
        val c = Color(0.88f, 0.91f, 0.87f, 1f)
        pixmap.setColor(c)
        pixmap.fillRectangle(0, 0, SRC_W, 22)
        PixelFont5x7.draw(pixmap, "BLOOD TEST", 8, 9, 1, dark)
        PixelFont5x7.drawRight(pixmap, d.patientName.uppercase().take(16), SRC_W - 8, 8, 1, dark)

        // Tab bar labels.
        PixelFont5x7.draw(pixmap, "INFO", SRC_W + 8, 14, 1, if (tab == TAB_INFO) Color.WHITE else dark)
        PixelFont5x7.draw(pixmap, "BLOOD", SRC_W + 8, 44, 1, if (tab == TAB_BLOOD) Color.WHITE else dark)
        PixelFont5x7.draw(pixmap, "CLICK", SRC_W + 8, 76, 1, gray)
        PixelFont5x7.draw(pixmap, "TABS", SRC_W + 8, 88, 1, gray)
        PixelFont5x7.draw(pixmap, "ARROWS", SRC_W + 8, 108, 1, gray)
        PixelFont5x7.draw(pixmap, "PAGE", SRC_W + 8, 120, 1, gray)

        // Sub-header: taken once, immutable.
        PixelFont5x7.draw(pixmap, "TICK ${d.takenAtTick}  SNAPSHOT", 8, 28, 1, gray)

        // Column headers.
        val colX = 8
        val colUnit = 120
        val colVal = 172
        val colRef = 216
        PixelFont5x7.draw(pixmap, "ITEM", colX, 42, 1, gray)
        PixelFont5x7.draw(pixmap, "UNIT", colUnit, 42, 1, gray)
        PixelFont5x7.draw(pixmap, "VALUE", colVal, 42, 1, gray)
        PixelFont5x7.draw(pixmap, "REF", colRef, 42, 1, gray)
        pixmap.setColor(0.75f, 0.78f, 0.74f, 1f)
        pixmap.drawLine(8, 56, SRC_W - 8, 56)

        // Rows, one page at a time.
        val start = page * ROWS_PER_PAGE
        val end = (start + ROWS_PER_PAGE).coerceAtMost(d.rows.size)
        var y = 64
        for (i in start until end) {
            val row = d.rows[i]
            val abnormal = row.value < row.low || row.value > row.high
            val color = if (abnormal) red else black
            PixelFont5x7.draw(pixmap, row.name.take(13), colX, y + 2, 1, color)
            PixelFont5x7.draw(pixmap, row.unit.take(6), colUnit, y + 3, 1, gray)
            val text = if (row.value >= 100.0) "%.0f".format(row.value) else "%.1f".format(row.value)
            PixelFont5x7.draw(pixmap, text, colVal, y + 2, 1, color)
            PixelFont5x7.draw(pixmap, row.reference, colRef, y + 3, 1, gray)
            y += 14
        }

        // Page indicator.
        val pages = (d.rows.size + ROWS_PER_PAGE - 1) / ROWS_PER_PAGE
        if (pages > 1) {
            PixelFont5x7.draw(pixmap, "PAGE ${page + 1}/$pages", 8, SRC_H - 14, 1, gray)
        }
    }

    fun dispose() {
        pixmap.dispose()
        texture.dispose()
        whiteTex.dispose()
    }
}