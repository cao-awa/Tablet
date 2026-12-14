package com.github.kusa233.tablet.ui

import com.badlogic.gdx.ApplicationListener
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Window
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3WindowListener
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.g2d.Batch
import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.graphics.g2d.SpriteBatch
import com.badlogic.gdx.graphics.glutils.ShapeRenderer
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.InputEvent
import com.badlogic.gdx.scenes.scene2d.Stage
import com.badlogic.gdx.scenes.scene2d.ui.Label
import com.badlogic.gdx.scenes.scene2d.ui.Skin
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.badlogic.gdx.scenes.scene2d.ui.TextButton
import com.badlogic.gdx.scenes.scene2d.utils.ClickListener
import com.badlogic.gdx.utils.Scaling
import com.badlogic.gdx.utils.viewport.ScalingViewport
import com.github.kusa233.tablet.bridge.PhysiologyBridge
import com.github.kusa233.tablet.core.TabletApplication
import com.github.kusa233.tablet.server.Patient
import kotlin.math.max
import kotlin.math.min

/**
 * Dev monitor window. Pages of parameters (blood gas / cardiovascular /
 * pharmacology) navigated with page buttons, plus:
 *  - "Add patient" button (the game starts with no patients),
 *  - a drug administration row,
 *  - trend lines of recent history.
 *
 * Built on scene2d Stage + ScalingViewport: the virtual UI is a fixed
 * 560x720 design, so fonts scale up/down with the window size.
 */
class DevWindow(private val app: TabletApplication) : ApplicationListener {

    // ---- palette ----
    private val normalColor = Color(0.75f, 0.85f, 0.75f, 1f)
    private val alarmColor = Color(1f, 0.45f, 0.35f, 1f)
    private val headerColor = Color(0.55f, 0.75f, 1f, 1f)
    private val dimColor = Color(0.5f, 0.55f, 0.6f, 1f)

    // ---- trend series colors ----
    private val phColor = Color(0.55f, 0.75f, 1f, 1f)
    private val potassiumColor = Color(1f, 0.45f, 0.35f, 1f)
    private val bicarbonateColor = Color(0.6f, 1f, 0.6f, 1f)
    private val paO2Color = Color(1f, 1f, 0.5f, 1f)
    private val coHbColor = Color(0.85f, 0.6f, 0.95f, 1f)
    private val lactateColor = Color(1f, 0.65f, 0.3f, 1f)
    private val mapColor = Color(0.95f, 0.55f, 0.55f, 1f)
    private val hrColor = Color(0.7f, 0.95f, 0.7f, 1f)

    // ---- design size the UI is laid out against ----
    private val designWidth = 560f
    private val designHeight = 720f

    private lateinit var stage: Stage
    private lateinit var skin: Skin
    private lateinit var font: BitmapFont
    private lateinit var shapes: ShapeRenderer

    private lateinit var statusLabel: Label
    private lateinit var patientNameLabel: Label
    private lateinit var pageLabel: Label
    private lateinit var drugNameLabel: Label
    private val valueLabels = ArrayList<Label>()
    private val valueRangeKeys = ArrayList<String?>()
    private val rowLabels = ArrayList<Label>()
    private val rows = ArrayList<RowDef>()
    private var trendChart: TrendChart? = null

    /** Current parameter page (0 = blood gas, 1 = cardiovascular, 2 = drugs). */
    private var page = 0
    private val pageCount = 3

    /** Index into the patient roster currently displayed. */
    private var selectedIndex = 0

    /** Index into the drug library for the administer row. */
    private var drugIndex = 0
    private val drugLibrary: List<PhysiologyBridge.DrugInfo> by lazy { PhysiologyBridge.drugLibrary() }

    /** Input processor is set lazily (see note in render()). */
    private var inputProcessorSet = false

    /** Simple display row definition: label, formatter, range key. */
    private data class RowDef(
        val label: String,
        val format: (PhysiologyBridge.BloodGas, PhysiologyBridge.Derived) -> String,
        val value: (PhysiologyBridge.BloodGas, PhysiologyBridge.Derived) -> Double,
        val rangeKey: String?,
    )

    // ---------------------------------------------------------------------
    // Lifecycle
    // ---------------------------------------------------------------------

    override fun create() {
        font = BitmapFont()
        skin = createSkin()
        shapes = ShapeRenderer()
        // ScalingViewport: virtual design size, fonts scale with the window.
        stage = Stage(ScalingViewport(Scaling.fit, designWidth, designHeight))
        buildUi()
    }

    override fun resize(width: Int, height: Int) {
        stage.viewport.update(width, height, true)
    }

    override fun render() {
        Gdx.gl.glClearColor(0.05f, 0.06f, 0.08f, 1f)
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT)

        if (!inputProcessorSet) {
            Gdx.input.inputProcessor = stage
            inputProcessorSet = true
        }

        refreshContent()

        stage.act(Gdx.graphics.deltaTime)
        stage.draw()
    }

    override fun pause() {}
    override fun resume() {}

    override fun dispose() {
        stage.dispose()
        shapes.dispose()
        font.dispose()
        skin.dispose()
    }

    // ---------------------------------------------------------------------
    // UI construction
    // ---------------------------------------------------------------------

    private fun buildUi() {
        val root = Table().apply {
            setFillParent(true)
            pad(10f)
            top()
        }
        stage.addActor(root)

        // Header + tick status.
        statusLabel = Label("", labelStyle(headerColor))
        root.add(Label("=== Tablet Dev Monitor ===", labelStyle(headerColor))).left().row()
        root.add(statusLabel).left().padBottom(6f).row()

        // Patient selector: add / prev / name / next.
        val selector = Table()
        val add = TextButton("+ Patient", skin)
        val prev = TextButton("<", skin)
        val next = TextButton(">", skin)
        patientNameLabel = Label("", labelStyle(headerColor))
        add.addListener(object : ClickListener() {
            override fun clicked(event: InputEvent, x: Float, y: Float) {
                app.spawnPatient("Patient ${app.nextPatientNumber()}", PhysiologyBridge.adultParams())
            }
        })
        prev.addListener(object : ClickListener() {
            override fun clicked(event: InputEvent, x: Float, y: Float) = cyclePatient(-1).let {}
        })
        next.addListener(object : ClickListener() {
            override fun clicked(event: InputEvent, x: Float, y: Float) = cyclePatient(+1).let {}
        })
        selector.add(add).left().padRight(8f)
        selector.add(prev).left()
        selector.add(patientNameLabel).expandX().left().padLeft(6f).padRight(6f)
        selector.add(next).right()
        root.add(selector).fillX().padBottom(6f).row()

        // Page selector: prev page / page title / next page.
        val pager = Table()
        val prevPage = TextButton("<< Page", skin)
        val nextPage = TextButton("Page >>", skin)
        pageLabel = Label("", labelStyle(headerColor))
        prevPage.addListener(object : ClickListener() {
            override fun clicked(event: InputEvent, x: Float, y: Float) { page = (page - 1 + pageCount) % pageCount }
        })
        nextPage.addListener(object : ClickListener() {
            override fun clicked(event: InputEvent, x: Float, y: Float) { page = (page + 1) % pageCount }
        })
        pager.add(prevPage).left()
        pager.add(pageLabel).expandX().center().padLeft(6f).padRight(6f)
        pager.add(nextPage).right()
        root.add(pager).fillX().padBottom(4f).row()

        // Drug administration row: cycle drug + give IV bolus.
        val admin = Table()
        val drugPrev = TextButton("<", skin)
        val drugNext = TextButton(">", skin)
        drugNameLabel = Label("", labelStyle(normalColor))
        val bolus = TextButton("IV Bolus", skin)
        drugPrev.addListener(object : ClickListener() {
            override fun clicked(event: InputEvent, x: Float, y: Float) { cycleDrug(-1) }
        })
        drugNext.addListener(object : ClickListener() {
            override fun clicked(event: InputEvent, x: Float, y: Float) { cycleDrug(+1) }
        })
        bolus.addListener(object : ClickListener() {
            override fun clicked(event: InputEvent, x: Float, y: Float) { giveBolus() }
        })
        admin.add(drugPrev)
        admin.add(drugNameLabel).expandX().left().padLeft(6f).padRight(6f)
        admin.add(drugNext).padRight(10f)
        admin.add(bolus)
        root.add(admin).fillX().padBottom(6f).row()

        // Value table: label + live value per row. The row set is fixed and
        // rebuilt on page change; texts update every frame.
        val values = Table()
        for (i in 0 until MAX_ROWS) {
            val nameLabel = Label("", labelStyle(dimColor))
            val value = Label("", labelStyle(normalColor))
            values.add(nameLabel).left().pad(1f)
            values.add(value).left().padLeft(12f).row()
            rowLabels.add(nameLabel)
            valueLabels.add(value)
            valueRangeKeys.add(null)
        }
        root.add(values).left().top().grow().row()

        // Trend chart anchored to the bottom, spanning the window width.
        trendChart = TrendChart()
        root.add(trendChart).fillX().height(150f).padTop(6f).row()

        // Legend under the chart.
        val legend = Table()
        fun legendLabel(text: String, color: Color) =
            legend.add(Label(text, labelStyle(color)).also { it.setFontScale(0.8f) }).padRight(10f)
        legendLabel("pH", phColor)
        legendLabel("K+", potassiumColor)
        legendLabel("HCO3-", bicarbonateColor)
        legendLabel("PaO2", paO2Color)
        legendLabel("COHb", coHbColor)
        legendLabel("Lac", lactateColor)
        legendLabel("MAP", mapColor)
        legendLabel("HR", hrColor)
        root.add(legend).left().padTop(4f).row()
    }

    private fun labelStyle(color: Color): Label.LabelStyle = Label.LabelStyle(font, color)

    private fun createSkin(): Skin {
        val skin = Skin()
        skin.add("default-font", font, BitmapFont::class.java)
        skin.add("default", Label.LabelStyle(font, Color.WHITE), Label.LabelStyle::class.java)
        val buttonStyle = TextButton.TextButtonStyle(null, null, null, font).apply {
            fontColor = Color.WHITE
            overFontColor = Color.LIGHT_GRAY
            downFontColor = headerColor
        }
        skin.add("default", buttonStyle, TextButton.TextButtonStyle::class.java)
        return skin
    }

    // ---------------------------------------------------------------------
    // Page definitions
    // ---------------------------------------------------------------------

    private fun bloodGasRows(): List<RowDef> = listOf(
        RowDef("pH (calc)", { _, d -> "%.3f".format(d.ph) }, { _, d -> d.ph }, "pH"),
        RowDef("Na+", { b, _ -> "%.1f mmol/L".format(b.sodium) }, { b, _ -> b.sodium }, "sodium"),
        RowDef("Cl-", { b, _ -> "%.1f mmol/L".format(b.chloride) }, { b, _ -> b.chloride }, "chloride"),
        RowDef("K+", { b, _ -> "%.2f mmol/L".format(b.potassium) }, { b, _ -> b.potassium }, "potassium"),
        RowDef("Ca (total)", { b, _ -> "%.1f mg/dL".format(b.calcium) }, { b, _ -> b.calcium }, "calcium"),
        RowDef("Mg", { b, _ -> "%.1f mg/dL".format(b.magnesium) }, { b, _ -> b.magnesium }, "magnesium"),
        RowDef("HCO3-", { b, _ -> "%.1f mmol/L".format(b.bicarbonate) }, { b, _ -> b.bicarbonate }, "bicarbonate"),
        RowDef("Lactate", { b, _ -> "%.2f mmol/L".format(b.lactate) }, { b, _ -> b.lactate }, "lactate"),
        RowDef("PaCO2", { b, _ -> "%.1f mmHg".format(b.paCO2) }, { b, _ -> b.paCO2 }, "paCO2"),
        RowDef("PaO2", { b, _ -> "%.1f mmHg".format(b.paO2) }, { b, _ -> b.paO2 }, "paO2"),
        RowDef("SO2 (calc)", { _, d -> "%.1f %%".format(d.sO2) }, { _, d -> d.sO2 }, "sO2"),
        RowDef("COHb", { b, _ -> "%.1f %%".format(b.carboxyHb) }, { b, _ -> b.carboxyHb }, "carboxyHb"),
        RowDef("MetHb", { b, _ -> "%.1f %%".format(b.methemoglobin) }, { b, _ -> b.methemoglobin }, "methemoglobin"),
        RowDef("Anion gap", { _, d -> "%.1f mEq/L".format(d.anionGap) }, { _, d -> d.anionGap }, "anionGap"),
        RowDef("Base excess", { _, d -> "%+.1f mEq/L".format(d.baseExcess) }, { _, d -> d.baseExcess }, "baseExcess"),
        RowDef("A-a gradient", { _, d -> "%.1f mmHg".format(d.aAGradient) }, { _, d -> d.aAGradient }, null),
        RowDef("Winter PaCO2", { _, d -> "%.1f mmHg".format(d.expectedPaCO2) }, { _, d -> d.expectedPaCO2 }, null),
        RowDef("Resp rate (meas)", { _, d -> "%.1f /min".format(d.respRateMeasured) }, { _, d -> d.respRateMeasured }, "respRateMeasured"),
        RowDef("Temperature", { b, _ -> "%.1f C".format(b.temperature) }, { b, _ -> b.temperature }, "temperature"),
        RowDef("FiO2", { b, _ -> "%.2f".format(b.fio2) }, { b, _ -> b.fio2 }, null),
    )

    private fun cardioRows(): List<RowDef> = listOf(
        RowDef("Heart rate", { b, _ -> "%.0f /min".format(b.heartRate) }, { b, _ -> b.heartRate }, "heartRate"),
        RowDef("MAP", { b, _ -> "%.0f mmHg".format(b.map) }, { b, _ -> b.map }, "map"),
        RowDef("Cardiac output", { b, _ -> "%.1f L/min".format(b.cardiacOutput) }, { b, _ -> b.cardiacOutput }, "cardiacOutput"),
        RowDef("SVR", { b, _ -> "%.0f dyn·s/cm5".format(b.svr) }, { b, _ -> b.svr }, "svr"),
        RowDef("Urine output", { b, _ -> "%.0f mL/h".format(b.urineOutput) }, { b, _ -> b.urineOutput }, "urineOutput"),
        RowDef("Blood volume", { b, _ -> "%.2f L".format(b.bloodVolume) }, { b, _ -> b.bloodVolume }, "bloodVolume"),
        RowDef("Tidal volume", { b, _ -> "%.0f mL".format(b.tidalVolume) }, { b, _ -> b.tidalVolume }, null),
        RowDef("Fluid removal", { b, _ -> "%.2f L/h".format(b.fluidRemovalRate) }, { b, _ -> b.fluidRemovalRate }, null),
        // Renal / lung function context from patient params.
        RowDef("Renal function", { _, _ -> "%.0f %%".format(currentPatientParams().renalFunction() * 100) }, { _, _ -> currentPatientParams().renalFunction() }, null),
        RowDef("Lung health", { _, _ -> "%.0f %%".format(currentPatientParams().lungHealth() * 100) }, { _, _ -> currentPatientParams().lungHealth() }, null),
    )

    private fun drugRows(): List<RowDef> {
        val out = ArrayList<RowDef>()
        val state = currentPatient()?.bloodGas
        // Drug concentrations, sorted for stable display.
        state?.drugConcentrations?.toSortedMap()?.forEach { (id, conc) ->
            val name = PhysiologyBridge.drugDisplayName(id)
            out.add(
                RowDef(
                    name,
                    { _, _ -> "%.1f ng/mL".format(conc) },
                    { _, _ -> conc },
                    null,
                )
            )
        }
        if (state == null || state.drugConcentrations.isEmpty()) {
            out.add(RowDef("(no drugs on board)", { _, _ -> "-" }, { _, _ -> 0.0 }, null))
        }
        // Receptor effects (net agonism/antagonism).
        state?.receptorEffects?.toSortedMap()?.forEach { (name, effect) ->
            out.add(
                RowDef(
                    "R: $name",
                    { _, _ -> "%+.2f".format(effect) },
                    { _, _ -> effect },
                    null,
                )
            )
        }
        // Enzyme inhibition levels.
        state?.enzymeInhibition?.toSortedMap()?.forEach { (name, level) ->
            out.add(
                RowDef(
                    "E: $name",
                    { _, _ -> "%.0f %% inhibited".format(level * 100) },
                    { _, _ -> level },
                    null,
                )
            )
        }
        return out
    }

    private fun currentPatient(): Patient? = app.patients.all().getOrNull(selectedIndex)

    private fun currentPatientParams(): PhysiologyBridge.PatientParams =
        currentPatient()?.params ?: PhysiologyBridge.adultParams()

    private fun rowsForPage(): List<RowDef> = when (page) {
        0 -> bloodGasRows()
        1 -> cardioRows()
        else -> drugRows()
    }

    // ---------------------------------------------------------------------
    // Content refresh
    // ---------------------------------------------------------------------

    private fun cyclePatient(delta: Int) {
        if (!app.clientReady) return
        val count = app.patients.size
        if (count == 0) return
        selectedIndex = ((selectedIndex + delta) % count + count) % count
    }

    private fun cycleDrug(delta: Int) {
        if (drugLibrary.isEmpty()) return
        drugIndex = ((drugIndex + delta) % drugLibrary.size + drugLibrary.size) % drugLibrary.size
    }

    private fun giveBolus() {
        val patient = currentPatient() ?: return
        val drug = drugLibrary.getOrNull(drugIndex) ?: return
        // Game-scale bolus: 10 mg of the selected drug, over the network.
        runCatching { app.client.administer(patient.id.toString(), drug.id, 10.0) }
    }

    private fun refreshContent() {
        // No run active (main menu): the network client does not exist yet.
        if (!app.clientReady) {
            statusLabel.setText("no run - start a game to connect")
            return
        }
        val tick = app.client.latestTick
        val patients = app.patients.all()
        if (selectedIndex >= patients.size) selectedIndex = max(0, patients.size - 1)

        statusLabel.setText(
            "tick: $tick   patients: ${patients.size}   server: ${app.client.ready}"
        )

        val patient = patients.getOrNull(selectedIndex)
        patientNameLabel.setText(
            if (patient == null) "no patients - press + Patient"
            else "#${selectedIndex + 1}/${patients.size}  ${patient.name}"
        )

        val pageTitle = when (page) {
            0 -> "Blood Gas (1/$pageCount)"
            1 -> "Cardiovascular (2/$pageCount)"
            else -> "Pharmacology (3/$pageCount)"
        }
        pageLabel.setText(pageTitle)

        // Drug admin row: show the selected drug of the library.
        val drug = drugLibrary.getOrNull(drugIndex)
        drugNameLabel.setText(
            if (drug == null) "no drugs in library"
            else "${drug.name} (${drug.receptorName}${if (drug.agonist) " ago" else " ant"}) 10mg"
        )

        // Rebuild the row set when the page or patient drug set changed.
        val newRows = rowsForPage()
        if (newRows.map { it.label } != rows.map { it.label }) {
            rows.clear()
            rows.addAll(newRows)
        } else {
            rows.clear()
            rows.addAll(newRows)
        }

        // Hide unused rows.
        for (i in 0 until MAX_ROWS) {
            val visible = i < rows.size
            rowLabels[i].isVisible = visible
            valueLabels[i].isVisible = visible
        }

        if (patient == null) return

        val bg = patient.bloodGas
        val d = patient.derived
        for (i in rows.indices) {
            val def = rows[i]
            rowLabels[i].setText(def.label)
            valueLabels[i].setText(def.format(bg, d))
            val key = def.rangeKey
            val v = def.value(bg, d)
            val inRange = key == null || (PhysiologyBridge.ranges()[key]?.contains(v) ?: true)
            valueLabels[i].setColor(if (inRange) normalColor else alarmColor)
        }
    }

    // ---------------------------------------------------------------------
    // Trend chart (scene2d actor drawing with ShapeRenderer)
    // ---------------------------------------------------------------------

    /**
     * Draws normalized trend lines of the selected patient's history inside
     * its actor bounds, using the stage camera's combined matrix so it stays
     * anchored to the window on resize.
     */
    private inner class TrendChart : Actor() {

        override fun draw(batch: Batch, parentAlpha: Float) {
            val patient = app.patients.all().getOrNull(selectedIndex) ?: return
            val history = patient.history()
            if (history.size < 2) return

            batch.end()
            try {
                shapes.projectionMatrix = stage.camera.combined
                shapes.begin(ShapeRenderer.ShapeType.Line)

                val x = this.x
                val y = this.y
                val w = this.width
                val h = this.height

                shapes.color = dimColor
                shapes.rect(x, y, w, h)

                fun plot(values: List<Double>, color: Color) {
                    val minV = values.minOrNull() ?: return
                    val maxV = values.maxOrNull() ?: return
                    val span = (maxV - minV).takeIf { it > 1e-9 } ?: 1.0
                    shapes.color = color
                    var prevX = 0f
                    var prevY = 0f
                    values.forEachIndexed { i, v ->
                        val px = x + w * i / (values.size - 1).coerceAtLeast(1)
                        val py = y + h * (((v - minV) / span).toFloat().coerceIn(0f, 1f))
                        if (i > 0) shapes.line(prevX, prevY, px, py)
                        prevX = px
                        prevY = py
                    }
                }

                plot(history.map { it.ph }, phColor)
                plot(history.map { it.potassium }, potassiumColor)
                plot(history.map { it.bicarbonate }, bicarbonateColor)
                plot(history.map { it.paO2 }, paO2Color)
                plot(history.map { it.carboxyHb }, coHbColor)
                plot(history.map { it.lactate }, lactateColor)
                plot(history.map { it.map }, mapColor)
                plot(history.map { it.heartRate }, hrColor)
            } finally {
                shapes.end()
                batch.begin()
            }
        }
    }

    companion object {
        /** Maximum simultaneous visible rows (drugs page can grow). */
        const val MAX_ROWS = 24
    }
}

/** Window listener for the dev window: closing it only closes itself. */
class DevWindowListener : Lwjgl3WindowListener {
    override fun created(window: Lwjgl3Window) {}
    override fun iconified(isIconified: Boolean) {}
    override fun maximized(isMaximized: Boolean) {}
    override fun focusLost() {}
    override fun focusGained() {}
    override fun filesDropped(files: Array<String>) {}
    override fun refreshRequested() {}
    override fun closeRequested(): Boolean = true // close only this window
}
