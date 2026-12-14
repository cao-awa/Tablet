package com.github.kusa233.tablet.render2d

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.g2d.SpriteBatch
import com.github.kusa233.tablet.bridge.PhysiologyBridge
import com.github.kusa233.tablet.server.Patient

/**
 * IV medication computer, opened by pressing I while standing at a bed.
 *
 * Lists every injectable drug (display name + default bolus dose), filters
 * live as the user types (matches the drug name or its short id), navigates
 * with UP/DOWN, injects with ENTER and cancels with ESC.
 *
 * Dark screen style matching the bedside monitor; all text through the 5x7
 * pixel font drawn into the backing pixmap.
 */
class MedicationOverlay(private val scene: RoomScene) {

    companion object {
        const val SRC_W = 300
        const val SRC_H = 200
        const val SCALE = 3f

        /** Rows visible in the list at once. */
        private const val VISIBLE_ROWS = 7
        private const val ROW_STEP = 15

        /**
         * Default bolus dose per drug (mg). Game-scale values tuned for
         * readable dynamics, mirroring typical relative magnitudes.
         */
        private val DEFAULT_DOSE_MG = mapOf(
            "MORPH" to 10.0, "FENT" to 0.1, "OXY" to 10.0, "TRAM" to 100.0,
            "NALOX" to 2.0, "KETOR" to 30.0, "PARA" to 1000.0,
            "DIAZ" to 10.0, "MIDAZ" to 5.0,
            "EPH" to 20.0, "ADR" to 1.0, "DA" to 5.0, "PHENO" to 3.0,
            "ATROP" to 2.0, "NEO" to 2.0,
            "HALOP" to 5.0, "METOC" to 10.0, "FLUCON" to 400.0,
            "CEFA" to 1000.0, "ENOX" to 40.0,
        )
        private const val FALLBACK_DOSE = 10.0

        /** Metabolites are not injectable. */
        private val NON_INJECTABLE = setOf("M6G", "M3G", "OXYM", "NORDIAZ", "M1")

        /** Dose formatting: compact, unit attached. */
        fun doseLabel(mg: Double): String =
            (if (mg >= 1.0) "%.0f".format(mg) else "%.2f".format(mg)) + " MG"
    }

    private val pixmap = Pixmap(SRC_W, SRC_H, Pixmap.Format.RGBA8888)
    private val texture = Texture(pixmap).apply {
        setFilter(Texture.TextureFilter.Nearest, Texture.TextureFilter.Nearest)
    }

    private var open = false
    private var patient: Patient? = null
    private var query = ""
    private var selected = 0
    private var listTop = 0

    /** Transient confirmation message shown after an injection. */
    private var givenMessage = ""
    private var givenTimer = 0f

    // Injectable catalogue, built once: (id, name, doseMg).
    private val catalogue: List<Triple<String, String, Double>> =
        PhysiologyBridge.drugLibrary()
            .filter { !it.isMetabolite && it.id !in NON_INJECTABLE }
            .map { Triple(it.id, it.name, DEFAULT_DOSE_MG[it.id] ?: FALLBACK_DOSE) }
            .sortedBy { it.second }

    /** Drugs matching the current search query. */
    private val filtered: List<Triple<String, String, Double>>
        get() {
            if (query.isBlank()) return catalogue
            return catalogue.filter { (id, name, _) ->
                name.contains(query, ignoreCase = true) || id.contains(query, ignoreCase = true)
            }
        }

    fun isOpen(): Boolean = open

    fun open(p: Patient) {
        patient = p
        query = ""
        selected = 0
        listTop = 0
        givenMessage = ""
        givenTimer = 0f
        open = true
    }

    fun close() {
        open = false
        patient = null
    }

    /** Inject the currently selected drug; shows a confirmation message. */
    fun inject() { injectSelected() }

    private fun injectSelected() {
        val p = patient ?: return
        val entry = filtered.getOrNull(selected) ?: return
        val (id, name, dose) = entry
        // Boluses go over the network; the server applies them next tick.
        scene.app.client.administer(p.id.toString(), id, dose)
        givenMessage = "GIVEN: ${name.uppercase().take(18)} ${doseLabel(dose)}"
        givenTimer = 1.6f
    }

    /** Type a character into the search box. */
    fun typeChar(ch: Char) {
        if (ch == '\b') {
            if (query.isNotEmpty()) query = query.dropLast(1)
            selected = 0; listTop = 0
            return
        }
        if (ch.isLetterOrDigit() || ch == ' ' || ch == '-') {
            query += ch.uppercase()
            selected = 0; listTop = 0
        }
    }

    fun navigate(delta: Int) {
        val size = filtered.size
        if (size == 0) return
        selected = (selected + delta + size) % size
        // Keep the selection inside the visible window.
        if (selected < listTop) listTop = selected
        if (selected >= listTop + VISIBLE_ROWS) listTop = selected - VISIBLE_ROWS + 1
    }

    /** Advance transient state; auto-closes shortly after an injection. */
    fun update(delta: Float) {
        if (!open) return
        val p = patient
        if (p == null || scene.app.patients.get(p.id) == null) {
            close(); return
        }
        if (givenTimer > 0f) {
            givenTimer -= delta
            if (givenTimer <= 0f) close()
        }
    }

    fun render(batch: SpriteBatch) {
        if (!open) return
        redraw()
        val w = SRC_W * SCALE
        val h = SRC_H * SCALE
        val x = (scene.windowW - w) / 2f
        val y = (scene.windowH - h) / 2f

        // Dim the room behind the medication computer.
        batch.setColor(0f, 0f, 0f, 0.62f)
        batch.draw(whiteTex, 0f, 0f, scene.windowW, scene.windowH)
        // Bezel.
        batch.setColor(0.36f, 0.40f, 0.42f, 1f)
        batch.draw(whiteTex, x - 8f, y - 8f, w + 16f, h + 16f)
        batch.setColor(0.09f, 0.11f, 0.10f, 1f)
        batch.draw(whiteTex, x - 3f, y - 3f, w + 6f, h + 6f)
        // Screen.
        batch.setColor(1f, 1f, 1f, 1f)
        batch.draw(texture, x, y, w, h)
    }

    private val whiteTex: Texture = run {
        val pm = Pixmap(1, 1, Pixmap.Format.RGBA8888)
        pm.setColor(1f, 1f, 1f, 1f)
        pm.fill()
        Texture(pm).also { pm.dispose() }
    }

    private fun redraw() {
        val p = patient
        val c = Color()

        val green = Color(0.25f, 1f, 0.42f, 1f)
        val cyan = Color(0.45f, 0.95f, 1f, 1f)
        val yellow = Color(1f, 0.92f, 0.38f, 1f)
        val white = Color(0.92f, 0.95f, 0.92f, 1f)
        val gray = Color(0.50f, 0.62f, 0.52f, 1f)
        val dim = Color(0.30f, 0.40f, 0.32f, 1f)

        // Background.
        c.set(0.02f, 0.06f, 0.04f, 1f)
        pixmap.setColor(c)
        pixmap.fill()

        // Header band: title + patient name.
        c.set(0.07f, 0.20f, 0.11f, 1f)
        pixmap.setColor(c)
        pixmap.fillRectangle(0, 0, SRC_W, 22)
        PixelFont5x7.draw(pixmap, "IV MEDICATIONS", 8, 8, 2, green)
        if (p != null) {
            PixelFont5x7.drawRight(pixmap, p.name.uppercase().take(16), SRC_W - 8, 9, 1, white)
        }

        // Search line.
        PixelFont5x7.draw(pixmap, "SEARCH", 8, 28, 1, gray)
        PixelFont5x7.draw(pixmap, query.ifEmpty { "-" }, 52, 28, 1, cyan)
        // Cursor underscore while the query is being typed.
        val qw = PixelFont5x7.width(query.ifEmpty { "-" }, 1)
        pixmap.setColor(cyan)
        pixmap.fillRectangle(52 + qw + 2, 33, 5, 1)

        // List: filtered rows in the visible window.
        val rows = filtered
        var y = 46
        for (i in listTop until minOf(listTop + VISIBLE_ROWS, rows.size)) {
            val (id, name, dose) = rows[i]
            val isSelected = i == selected
            if (isSelected) {
                c.set(0.10f, 0.30f, 0.16f, 1f)
                pixmap.setColor(c)
                pixmap.fillRectangle(6, y - 3, SRC_W - 12, ROW_STEP)
            }
            val nameColor = if (isSelected) white else cyan
            PixelFont5x7.draw(pixmap, name.take(20), 12, y, 1, nameColor)
            // Short id between name and dose.
            PixelFont5x7.draw(pixmap, id.take(7), 170, y + 1, 1, dim)
            PixelFont5x7.drawRight(pixmap, doseLabel(dose), SRC_W - 12, y, 1, if (isSelected) green else gray)
            y += ROW_STEP
        }
        if (rows.isEmpty()) {
            PixelFont5x7.draw(pixmap, "NO MATCH", 12, 60, 2, dim)
        }

        // Footer: hint or the confirmation message.
        if (givenTimer > 0f) {
            PixelFont5x7.draw(pixmap, givenMessage.take(38), 8, 186, 1, green)
        } else {
            PixelFont5x7.draw(pixmap, "ENTER GIVE - ESC CANCEL", 8, 186, 1, gray)
            val count = rows.size
            PixelFont5x7.drawRight(pixmap, "${selected + 1}/$count", SRC_W - 8, 186, 1, dim)
        }

        texture.draw(pixmap, 0, 0)
    }

    fun dispose() {
        pixmap.dispose()
        texture.dispose()
        whiteTex.dispose()
    }
}