package com.github.kusa233.tablet.render2d

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.Input
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.OrthographicCamera
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.g2d.SpriteBatch
import com.github.kusa233.tablet.bridge.PhysiologyBridge
import com.github.kusa233.tablet.core.TabletApplication
import com.github.kusa233.tablet.server.Patient
import kotlin.math.abs

/**
 * Terraria-style side-view resuscitation room, drawn at 1:1 pixel scale.
 *
 * Layout: the scene is always [SCENE_H] pixels tall and exactly as wide as
 * the window, so it fills the screen horizontally; the vertical letterbox
 * bars are left black. Five beds are spread evenly across the full width
 * and are always visible (nothing appears only when moving). Every bed
 * station has a wall monitor (live ECG + vitals), an infusion pump on an IV
 * pole and the infusion/ECG/SpO2 lines running to the patient.
 *
 * The player is a pixel-art nurse walking along the floor with A/D or the
 * arrow keys. Right-clicking a bed opens the full monitor overlay.
 */
class RoomScene(val app: TabletApplication) {

    companion object {
        /** Scene height in pixels; the scene fills the window width. */
        const val SCENE_H = 820f

        // Vertical layout (scene coords, y up).
        const val FLOOR_TOP = 176f      // top surface of the floor
        const val CEIL_Y = 792f         // ceiling strip bottom edge

        /** Pixel-art upscale: 3x keeps the art chunky and readable at 820 px. */
        const val SCALE = 3f
        const val BED_SCALE = SCALE
        const val PATIENT_SCALE = SCALE
        const val EQUIP_SCALE = SCALE

        /** Equipment rail: monitor and pump both rest on it, beside the bed. */
        const val RAIL_Y = 322f
        const val RAIL_H = 7f

        const val PLAYER_SPEED = 380f   // px/s
        const val WALK_IN_SPEED = 110f  // px/s for arriving patients
        private const val CLIMB_SECONDS = 1.1f
        private const val N_BEDS = 5
    }

    /** Window size and the vertical offset of the scene inside it. */
    var windowW = 1600f
        private set
    var windowH = 900f
        private set
    var sceneW = 1600f
        private set
    var offsetY = 40f
        private set

    /** Bed station centres, recomputed from the window width. */
    val bedCenters = FloatArray(N_BEDS)
    val stationW get() = sceneW / N_BEDS

    val camera = OrthographicCamera()

    val monitorOverlay = MonitorOverlay(this)
    val bloodOverlay = BloodResultOverlay(this)
    val medicationOverlay = MedicationOverlay(this)

    // Player.
    /** Player x position (scene coords, 0..sceneW), restored from the level save. */
    var playerX = 0f
        private set

    /** Restore the player position from the level save (called once at startup). */
    fun restorePlayer(x: Double, facingLeft: Boolean) {
        if (x > 0.0) {
            playerX = (x.toFloat() / 1000f * sceneW).coerceIn(20f, sceneW - 20f)
        } else {
            playerX = sceneW * 0.5f
        }
        this.facingLeft = facingLeft
    }

    /** Player state for the level save (x normalised to 0..1000). */
    fun playerSaveX(): Double = if (sceneW > 0f) (playerX / sceneW * 1000.0) else -1.0
    fun playerSaveFacingLeft(): Boolean = facingLeft
    private var facingLeft = false
    private var walkAnim = 0f
    private var idleTimer = 0f

    // Patients.
    private inner class Arrival(val patient: Patient, val bed: Int) {
        var phase = 0                      // 0 walking, 1 climbing
        var x = -60f
        var climb = 0f
        var anim = 0f
    }

    private val arrivals = ArrayList<Arrival>()
    private val inBed = HashMap<java.util.UUID, Int>()   // patient id -> bed

    private val white: Texture = run {
        val pm = Pixmap(1, 1, Pixmap.Format.RGBA8888)
        pm.setColor(1f, 1f, 1f, 1f)
        pm.fill()
        Texture(pm).also { pm.dispose() }
    }

    init {
        layout(1600, 900)
    }

    // ------------------------------------------------------------------
    // Layout
    // ------------------------------------------------------------------

    /** Recompute the scene size, letterbox offset and bed positions. */
    fun layout(width: Int, height: Int) {
        windowW = width.toFloat()
        windowH = height.toFloat()
        sceneW = width.toFloat()
        offsetY = (height - SCENE_H) / 2f
        recomputeBeds()
        camera.setToOrtho(false, windowW, windowH)
        if (playerX == 0f) playerX = sceneW * 0.5f
    }

    private fun recomputeBeds() {
        val sw = stationW
        for (i in 0 until N_BEDS) bedCenters[i] = sw * (i + 0.5f)
    }

    fun resize(width: Int, height: Int) {
        // Guard against degenerate resize events (width 0 during init).
        if (width <= 40 || height <= 40) return
        val oldW = sceneW
        layout(width, height)
        // Keep the player proportionally in place.
        if (oldW > 0f) playerX = playerX / oldW * sceneW
        playerX = playerX.coerceIn(20f, sceneW - 20f)
    }

    // ------------------------------------------------------------------
    // Scene-space coordinates
    // ------------------------------------------------------------------

    private fun sceneX(x: Float) = x
    private fun sceneY(y: Float) = offsetY + y

    /** Convert window pixel coords (libGDX input) to scene coords. */
    fun screenToScene(px: Float, py: Float): com.badlogic.gdx.math.Vector2 {
        val sx = px * (windowW / Gdx.graphics.width)
        val sy = (Gdx.graphics.height - py) * (windowH / Gdx.graphics.height)
        return com.badlogic.gdx.math.Vector2(sx, sy - offsetY)
    }

    // ------------------------------------------------------------------
    // Update
    // ------------------------------------------------------------------

    // ------------------------------------------------------------------
    // Defibrillation animation (360 J shock)
    // ------------------------------------------------------------------

    /** Seconds remaining of the defib flash; 0 = idle. */
    var defibTimer = 0f
        private set

    /** Trigger the defibrillation flash at the player's current position. */
    fun triggerDefibFlash() {
        defibTimer = 0.6f
    }

    private fun updateDefib(delta: Float) {
        if (defibTimer > 0f) defibTimer = (defibTimer - delta).coerceAtLeast(0f)
    }

    /** Flash overlay: two bright pulses + jagged arcs above the patient. */
    private fun drawDefibFlash(batch: SpriteBatch) {
        if (defibTimer <= 0f) return
        val t = defibTimer / 0.6f
        // Two pulses: bright at the start and again at the second jolt.
        val pulse = if (defibTimer > 0.45f || (defibTimer in 0.20f..0.35f)) 1f else 0.25f
        val flash = pulse * t
        // Whole-scene white flash.
        batch.setColor(1f, 1f, 1f, 0.55f * flash)
        batch.draw(white, 0f, offsetY, sceneW, SCENE_H)
        // Jagged arcs rising from the patient's chest.
        batch.setColor(0.85f, 0.95f, 1f, 0.9f * flash)
        val px = playerX + 8f
        val chestY = offsetY + FLOOR_TOP + 50f
        val rnd = java.util.Random((defibTimer * 1000).toInt().toLong())
        var prevX = px
        var prevY = chestY
        for (seg in 0 until 7) {
            val nx = px + (rnd.nextFloat() - 0.5f) * 44f
            val ny = chestY + seg * 16f + rnd.nextFloat() * 8f
            batch.draw(white, minOf(prevX, nx), ny, (prevX - nx).coerceAtLeast(2f), (prevY - ny).coerceAtLeast(2f))
            prevX = nx; prevY = ny
        }
        batch.setColor(1f, 1f, 1f, 1f)
        PixelFont2d.drawTop(
            batch, "DEFIB 360 J", px - 46f, chestY + 140f, 2.2f,
            Color(1f, 0.95f, 0.5f, 1f)
        )
    }

    fun update(delta: Float) {
        updateDefib(delta)
        // Player movement. Frozen while a report overlay is on screen.
        var dir = 0
        if (!monitorOverlay.isOpen() && !bloodOverlay.isOpen() && !medicationOverlay.isOpen()) {
            if (Gdx.input.isKeyPressed(Input.Keys.A) || Gdx.input.isKeyPressed(Input.Keys.LEFT)) dir -= 1
            if (Gdx.input.isKeyPressed(Input.Keys.D) || Gdx.input.isKeyPressed(Input.Keys.RIGHT)) dir += 1
        }
        if (dir != 0) {
            playerX += dir * PLAYER_SPEED * delta
            facingLeft = dir < 0
            walkAnim += delta
            idleTimer = 0f
        } else {
            walkAnim = 0f
            idleTimer += delta
        }
        playerX = playerX.coerceIn(20f, sceneW - 20f)

        // Arrivals: walk in, then climb onto the bed.
        val iter = arrivals.iterator()
        while (iter.hasNext()) {
            val a = iter.next()
            if (a.phase == 0) {
                a.x += WALK_IN_SPEED * delta
                a.anim += delta
                if (a.x >= bedLeft(a.bed) + 6f) a.phase = 1
            } else {
                a.climb += delta / CLIMB_SECONDS
                if (a.climb >= 1f) {
                    inBed[a.patient.id] = a.bed
                    iter.remove()
                }
            }
        }
    }

    private fun bedLeft(bed: Int) = bedCenters[bed] - PixelArt.BED_W * BED_SCALE / 2f
    private fun bedTop(bed: Int) = FLOOR_TOP + PixelArt.BED_H * BED_SCALE

    /** Top of the mattress in scene coords. */
    private fun mattressTop(bed: Int) = FLOOR_TOP + (PixelArt.BED_H - 20) * BED_SCALE

    // ------------------------------------------------------------------
    // Roster sync
    // ------------------------------------------------------------------

    /**
     * Sync the roster. Patients whose id is in [alreadyAdmitted] (restored
     * from disk at startup) are placed straight into bed; everyone else
     * walks in from the left and climbs on.
     */
    fun syncPatients(patients: List<Patient>, alreadyAdmitted: Set<java.util.UUID>) {
        val live = patients.map { it.id }.toHashSet()
        // Forget patients that left the roster.
        inBed.entries.removeIf { it.key !in live }
        arrivals.removeIf { it.patient.id !in live }

        val occupied = (inBed.values + arrivals.map { it.bed }).toHashSet()
        for (p in patients) {
            if (inBed.containsKey(p.id) || arrivals.any { it.patient.id == p.id }) continue
            val free = (0 until N_BEDS).firstOrNull { it !in occupied } ?: break
            // Mark the bed taken immediately so the next patient gets another.
            occupied.add(free)
            if (p.id in alreadyAdmitted) {
                // Restored patient: already lying in bed, no walk-in.
                inBed[p.id] = free
            } else {
                arrivals.add(Arrival(p, free))
            }
        }
    }

    // ------------------------------------------------------------------
    // Rendering
    // ------------------------------------------------------------------

    fun render(batch: SpriteBatch) {
        camera.update()
        batch.projectionMatrix = camera.combined

        drawRoom(batch)
        drawRail(batch)
        for (bed in 0 until N_BEDS) drawStation(batch, bed)
        for (a in arrivals) if (a.phase == 0) drawWalkingArrival(batch, a)
        for (a in arrivals) if (a.phase == 1) drawClimbingArrival(batch, a)

        drawPlayer(batch)
        drawDefibFlash(batch)
    }

    // ---- room shell ----

    private fun drawRoom(batch: SpriteBatch) {
        val y = offsetY

        // Wall behind the beds.
        batch.setColor(0.60f, 0.68f, 0.66f, 1f)
        batch.draw(white, 0f, y + FLOOR_TOP, sceneW, CEIL_Y - FLOOR_TOP)
        // Upper wall lighter band.
        batch.setColor(0.72f, 0.78f, 0.75f, 1f)
        batch.draw(white, 0f, y + 470f, sceneW, CEIL_Y - 470f)
        // Wall panel seams.
        batch.setColor(0.55f, 0.63f, 0.61f, 1f)
        var sx = 0f
        while (sx < sceneW) {
            batch.draw(white, sx, y + FLOOR_TOP, 2f, CEIL_Y - FLOOR_TOP)
            sx += 96f
        }
        // Wainscot band + rail.
        batch.setColor(0.48f, 0.58f, 0.56f, 1f)
        batch.draw(white, 0f, y + FLOOR_TOP, sceneW, 116f)
        batch.setColor(0.38f, 0.47f, 0.45f, 1f)
        batch.draw(white, 0f, y + FLOOR_TOP + 116f, sceneW, 4f)

        // Ceiling.
        batch.setColor(0.90f, 0.92f, 0.90f, 1f)
        batch.draw(white, 0f, y + CEIL_Y, sceneW, SCENE_H - CEIL_Y)
        batch.setColor(0.78f, 0.81f, 0.79f, 1f)
        batch.draw(white, 0f, y + CEIL_Y, sceneW, 4f)

        // Ceiling light panels (emissive white), spread along the width.
        val lampCount = (sceneW / 320f).toInt().coerceAtLeast(1)
        val lampGap = sceneW / lampCount
        batch.setColor(1f, 1f, 0.94f, 1f)
        for (i in 0 until lampCount) {
            val lx = lampGap * (i + 0.5f) - 40f
            batch.draw(white, lx, y + CEIL_Y - 8f, 80f, 8f)
        }
        batch.setColor(0.85f, 0.87f, 0.85f, 1f)
        for (i in 0 until lampCount) {
            val lx = lampGap * (i + 0.5f) - 44f
            batch.draw(white, lx, y + CEIL_Y - 10f, 88f, 2f)
        }

        // Floor slab: blocky terraria-ish tiles.
        batch.setColor(0.34f, 0.38f, 0.39f, 1f)
        batch.draw(white, 0f, y, sceneW, FLOOR_TOP)
        val tile = 32f
        var tx = 0f
        var row = 0
        while (tx < sceneW) {
            val shade = if (((tx / tile).toInt() + row) % 2 == 0) 0.42f else 0.38f
            batch.setColor(shade, shade + 0.04f, shade + 0.03f, 1f)
            batch.draw(white, tx, y, tile - 2f, FLOOR_TOP - 6f)
            tx += tile
        }
        // Floor top edge highlight + grout lines.
        batch.setColor(0.62f, 0.68f, 0.66f, 1f)
        batch.draw(white, 0f, y + FLOOR_TOP - 6f, sceneW, 6f)
        batch.setColor(0.30f, 0.34f, 0.35f, 1f)
        var gy = y + 24f
        while (gy < y + FLOOR_TOP - 6f) {
            batch.draw(white, 0f, gy, sceneW, 2f)
            gy += 32f
        }
        batch.setColor(1f, 1f, 1f, 1f)
    }

    // ---- one bed station: equipment + patient + lines ----

    private fun drawStation(batch: SpriteBatch, bed: Int) {
        val cx = bedCenters[bed]
        val left = bedLeft(bed)

        // Devices all rest ON the equipment rail (same height, beside the bed).
        val devY = RAIL_Y + RAIL_H
        val monScale = EQUIP_SCALE
        val monW = PixelArt.MON_W * monScale
        val monX = cx + 52f                 // on the rail, right of the bed
        val pumpScale = EQUIP_SCALE
        val pumpW = PixelArt.PUMP_W * pumpScale
        val pumpX = cx - 52f - PixelArt.PUMP_W * pumpScale  // on the rail, left of the bed

        // --- IV pole standing behind the pump, bag hanging at the top ---
        val poleScale = EQUIP_SCALE
        val poleColX = pumpX + 6f
        val poleX = poleColX - 15f
        PixelArt.drawPole(batch, poleX, offsetY + FLOOR_TOP, poleScale)
        val bagScale = EQUIP_SCALE
        val bagTop = FLOOR_TOP + PixelArt.POLE_H * poleScale - 44f
        PixelArt.drawBag(batch, poleColX - 15f, offsetY + bagTop, bagScale)

        // --- Pump + monitor, both sitting on the rail ---
        PixelArt.drawPump(batch, pumpX, offsetY + devY, pumpScale)
        drawPumpScreen(batch, pumpX, devY, pumpScale, bed)
        PixelArt.drawMonitor(batch, monX, offsetY + devY, monScale)
        drawMonitorScreen(batch, monX, devY, monScale, bed)
        // Cable from bag down to the pump inlet.
        drawCable(
            batch, poleColX, bagTop + 4f, pumpX + pumpW * 0.30f, devY + PixelArt.PUMP_H * pumpScale,
            0.80f, 0.88f, 0.84f
        )

        // --- Bed (facing the player) ---
        PixelArt.drawBed(batch, left, offsetY + FLOOR_TOP, BED_SCALE)

        // --- Patient lying on the bed ---
        val patient = patientInBed(bed)
        if (patient != null) {
            val color = PixelArt.clothingFor(patient.id)
            val tex = PixelArt.patientLying(color)
            val lyingW = 22f * PATIENT_SCALE
            val lyingH = 16f * PATIENT_SCALE
            val px = cx - lyingW / 2f
            val py = mattressTop(bed)
            // Dead patients render ghosted (35% opacity) until transported.
            val dead = PhysiologyBridge.isDead(patient.bloodGas, patient.params)
            if (dead) batch.setColor(1f, 1f, 1f, 0.35f)
            PixelArt.drawLyingPatient(batch, tex, px, offsetY + py, PATIENT_SCALE)
            batch.setColor(1f, 1f, 1f, 1f)

            // ECG leads: chest -> monitor bottom.
            drawCable(
                batch,
                px + lyingW * 0.52f, py + lyingH * 0.58f,
                monX + monW * 0.45f, devY - 2f,
                0.90f, 0.32f, 0.28f
            )
            // SpO2 cable: hand -> monitor.
            drawCable(
                batch,
                px + lyingW * 0.80f, py + lyingH * 0.40f,
                monX + monW * 0.70f, devY - 2f,
                0.82f, 0.85f, 0.80f
            )
            // IV line: forearm cannula -> pump outlet.
            drawCable(
                batch,
                px + lyingW * 0.56f, py + lyingH * 0.28f,
                pumpX + pumpW * 0.30f, devY + 4f,
                0.86f, 0.90f, 0.86f
            )
        }

        // --- Bed number label on the floor in front of the bed ---
        // Brighter + a hint line when the player is in range of this bed.
        val near = playerNearBed(bed)
        PixelFont2d.draw(
            batch, "${bed + 1}",
            cx - 4f, offsetY + FLOOR_TOP - 24f,
            2f, if (near) Color(1f, 0.98f, 0.8f, 0.95f) else Color(0.90f, 0.94f, 0.90f, 0.65f)
        )
        if (near) {
            PixelFont2d.draw(
                batch, "RMB",
                cx - 12f, offsetY + FLOOR_TOP - 44f,
                1.6f, Color(0.5f, 1f, 0.6f, 0.55f)
            )
        }
    }

    /** Wall equipment rail every station's monitor and pump rest on. */
    private fun drawRail(batch: SpriteBatch) {
        val y = offsetY + RAIL_Y
        // Rail bar.
        batch.setColor(0.22f, 0.26f, 0.27f, 1f)
        batch.draw(white, 0f, y, sceneW, RAIL_H)
        batch.setColor(0.35f, 0.40f, 0.41f, 1f)
        batch.draw(white, 0f, y + RAIL_H - 2f, sceneW, 2f)
        // Brackets.
        var bx = 0f
        while (bx < sceneW) {
            batch.setColor(0.18f, 0.21f, 0.22f, 1f)
            batch.draw(white, bx + 20f, y - 10f, 4f, 10f)
            bx += 96f
        }
        batch.setColor(1f, 1f, 1f, 1f)
    }

    private fun patientInBed(bed: Int): Patient? {
        val id = inBed.entries.firstOrNull { it.value == bed }?.key ?: return null
        return app.patients.get(id)
    }

    /** Live monitor content: HR number + scrolling ECG trace. */
    private fun drawMonitorScreen(batch: SpriteBatch, monX: Float, monY: Float, s: Float, bed: Int) {
        // Screen inset in sprite-native coords: x 4..MON_W-4, y 4..20.
        val sx = monX + 4f * s
        val sy = monY + (PixelArt.MON_H - 20f) * s
        val sw = (PixelArt.MON_W - 8) * s
        val sh = 16f * s
        val patient = patientInBed(bed)

        // Screen background.
        batch.setColor(0.03f, 0.10f, 0.06f, 1f)
        batch.draw(white, sx, offsetY + sy, sw, sh)

        if (patient == null) {
            PixelFont2d.draw(batch, "IDLE", sx + 3f, offsetY + sy + sh * 0.35f, 1.4f, Color(0.30f, 0.55f, 0.36f, 1f))
            batch.setColor(1f, 1f, 1f, 1f)
            return
        }

        val hr = patient.bloodGas.heartRate.toFloat().coerceIn(20f, 220f)
        val spo2 = patient.derived.sO2.toFloat()

        // ECG trace: the morphology (QRS width, T wave, QT) comes from the
        // Scala ECG model, so electrolytes and drugs change what is displayed.
        val phase = ((monitorPhase + bed * 0.13f) % 1f).toDouble()
        val steps = 28
        val samples = PhysiologyBridge.ecgSamples(
            patient.bloodGas, patient.params, steps + 1, phase, 1.0 / steps
        )
        batch.setColor(0.15f, 0.95f, 0.35f, 1f)
        for (i in samples.indices) {
            val yy = offsetY + sy + sh * (0.72f - samples[i] * 0.42f)
            val xx = sx + sw * i / steps
            if (i > 0) batch.draw(white, xx - 1f, yy, 2f, 2f)
        }
        // HR + SpO2 numbers.
        val hrColor = if (hr in 60f..100f) Color(0.25f, 1f, 0.4f, 1f) else Color(1f, 0.45f, 0.35f, 1f)
        PixelFont2d.draw(batch, hr.toInt().toString(), sx + 2f, offsetY + sy + sh - 12f, 1.6f, hrColor)
        PixelFont2d.draw(batch, spo2.toInt().toString(), sx + sw - 16f, offsetY + sy + sh - 12f, 1.4f, Color(0.4f, 0.95f, 1f, 1f))
        batch.setColor(1f, 1f, 1f, 1f)
    }

    /** Live pump content: drug short name. */
    private fun drawPumpScreen(batch: SpriteBatch, pumpX: Float, pumpY: Float, s: Float, bed: Int) {
        val patient = patientInBed(bed) ?: return
        val drug = patient.bloodGas.drugConcentrations.maxByOrNull { it.value }?.key ?: return
        // Pump screen inset in sprite-native coords: x 2..11, y 2..9.
        val sx = pumpX + 2f * s
        val sy = pumpY + (PixelArt.PUMP_H - 9f) * s
        val sw = 9f * s
        val sh = 7f * s
        batch.setColor(0.05f, 0.22f, 0.10f, 1f)
        batch.draw(white, sx, offsetY + sy, sw, sh)
        // Short drug code.
        val code = drug.take(3).uppercase()
        PixelFont2d.draw(batch, code, sx + 1f, offsetY + sy + 3f, 1.1f, Color(0.45f, 1f, 0.55f, 1f))
        batch.setColor(1f, 1f, 1f, 1f)
    }

    /** Thin cable between two scene points, drawn as 2 px segments. */
    private fun drawCable(
        batch: SpriteBatch,
        x1: Float, y1: Float, x2: Float, y2: Float,
        r: Float, g: Float, b: Float,
    ) {
        batch.setColor(r, g, b, 1f)
        val segs = 14
        for (i in 0 until segs) {
            val t0 = i.toFloat() / segs
            val t1 = (i + 1).toFloat() / segs
            val xa = x1 + (x2 - x1) * t0
            val ya = y1 + (y2 - y1) * t0
            val xb = x1 + (x2 - x1) * t1
            val yb = y1 + (y2 - y1) * t1
            val stepsIn = 3
            for (k in 0 until stepsIn) {
                val tt = k.toFloat() / stepsIn
                val xx = xa + (xb - xa) * tt
                val yy = ya + (yb - ya) * tt
                batch.draw(white, xx, offsetY + yy, 2f, 2f)
            }
        }
        batch.setColor(1f, 1f, 1f, 1f)
    }

    // ---- arriving patients ----

    private fun drawWalkingArrival(batch: SpriteBatch, a: Arrival) {
        val color = PixelArt.clothingFor(a.patient.id)
        val frame = ((a.anim * 6f).toInt() % 2)
        val tex = PixelArt.patientWalking(frame, color)
        PixelArt.drawWalkingPatient(batch, tex, a.x, offsetY + FLOOR_TOP, SCALE)
    }

    private fun drawClimbingArrival(batch: SpriteBatch, a: Arrival) {
        val color = PixelArt.clothingFor(a.patient.id)
        val lying = PixelArt.patientLying(color)
        val walking = PixelArt.patientWalking(0, color)
        val t = a.climb
        // Fade from standing beside the bed into lying on it.
        if (t < 0.5f) {
            val tt = t / 0.5f
            val y = FLOOR_TOP - 40f * SCALE * (1f - tt * 0.35f)
            PixelArt.drawWalkingPatient(batch, walking, a.x, offsetY + y, SCALE)
        } else {
            val tt = (t - 0.5f) / 0.5f
            val lyingW = 22f * PATIENT_SCALE
            val x = a.x + (bedCenters[a.bed] - lyingW / 2f - a.x) * tt
            val y = FLOOR_TOP + (mattressTop(a.bed) - FLOOR_TOP) * tt
            PixelArt.drawLyingPatient(batch, lying, x, offsetY + y, PATIENT_SCALE)
        }
    }

    // ---- player ----

    private fun drawPlayer(batch: SpriteBatch) {
        val frame = if (walkAnim > 0f) 1 + ((walkAnim * 7f).toInt() % 2) else 0
        // Small idle bob so the player never looks frozen.
        val bob = if (walkAnim == 0f) (kotlin.math.sin(idleTimer * 2.2f) * 1.2f) else 0f
        PixelArt.drawPlayer(
            batch, playerX, offsetY + FLOOR_TOP + bob, SCALE, frame, facingLeft
        )
        // Interaction hint above the player.
        PixelFont2d.draw(
            batch, "RMB = MONITOR",
            playerX - 40f, offsetY + FLOOR_TOP + 40f * SCALE + 14f,
            1.6f, Color(0.85f, 0.9f, 0.85f, 0.5f)
        )
    }

    // ------------------------------------------------------------------
    // ECG waveform + animation clock
    // ------------------------------------------------------------------

    private var monitorPhase = 0f


    fun advanceScreens(delta: Float) {
        monitorPhase = (monitorPhase + delta * 0.55f) % 1f
    }

    // ------------------------------------------------------------------
    // Input
    // ------------------------------------------------------------------

    /**
     * Right-click routing: on a monitor body -> the vital-signs overlay for
     * that bed; on the patient/bed -> the (immutable) blood test results.
     *
     * The player must STAND NEXT TO the bed (within one station width)
     * before either report opens — you cannot read a monitor from across
     * the room.
     */
    fun handleRightClick(screenX: Float, screenY: Float) {
        val p = screenToScene(screenX, screenY)
        // 1) Monitor bodies sit on the rail: right-click opens the monitor.
        for (bed in 0 until N_BEDS) {
            val monX = bedCenters[bed] + 52f
            if (p.x >= monX && p.x <= monX + PixelArt.MON_W * EQUIP_SCALE &&
                p.y >= RAIL_Y && p.y <= RAIL_Y + RAIL_H + PixelArt.MON_H * EQUIP_SCALE
            ) {
                if (!playerNearBed(bed)) return
                val patient = patientInBed(bed) ?: return
                monitorOverlay.open(patient)
                return
            }
        }
        // 2) The patient/bed area: right-click opens the blood test report.
        for (bed in 0 until N_BEDS) {
            val left = bedLeft(bed) - 30f
            val right = left + PixelArt.BED_W * BED_SCALE + 60f
            val bottom = FLOOR_TOP - 20f
            val top = mattressTop(bed) + 90f
            if (p.x in left..right && p.y in bottom..top) {
                if (!playerNearBed(bed)) return
                val patient = patientInBed(bed) ?: return
                onBloodTestRequested?.invoke(patient)
                return
            }
        }
    }

    /** True when the player stands within this bed's station. */
    private fun playerNearBed(bed: Int): Boolean {
        val stationW = sceneW / N_BEDS
        val center = bedCenters[bed]
        return playerX > center - stationW / 2f && playerX < center + stationW / 2f
    }

    /** Hook set by the application: fetch and show the blood report. */
    var onBloodTestRequested: ((Patient) -> Unit)? = null

    /** Bed index whose footprint contains a scene point, or -1. */
    fun bedAt(x: Float, y: Float): Int {
        for (bed in 0 until N_BEDS) {
            val left = bedLeft(bed) - 30f
            val right = left + PixelArt.BED_W * BED_SCALE + 60f
            if (x in left..right && y in (FLOOR_TOP - 20f)..(CEIL_Y)) return bed
        }
        return -1
    }

    fun bedIndexFor(p: Patient): Int = inBed[p.id] ?: -1

    /** Debug: roster/bed state as a compact string. */
    fun debugState(): String = "inBed=${inBed.values.sorted()} arrivals=${arrivals.size}"

    /** Hook set by the application: open the IV medication computer. */
    var onMedicationRequested: ((Patient) -> Unit)? = null

    /**
     * Press I at a bed: open the medication computer for that patient.
     * Returns true when the computer was opened.
     */
    fun tryOpenMedication(): Boolean {
        for (bed in 0 until N_BEDS) {
            if (!playerNearBed(bed)) continue
            val patient = patientInBed(bed) ?: continue
            onMedicationRequested?.invoke(patient)
            return true
        }
        return false
    }

    /** The patient the player currently stands beside, or null. */
    fun patientAtPlayer(): Patient? {
        for (bed in 0 until N_BEDS) {
            if (playerNearBed(bed)) return patientInBed(bed)
        }
        return null
    }

    /** Bed index of a DEAD patient the player stands beside, or -1. */
    fun deadBedAtPlayer(): Int {
        for (bed in 0 until N_BEDS) {
            if (!playerNearBed(bed)) continue
            val patient = patientInBed(bed) ?: continue
            if (patient.bloodGas.myocyteInjury >= 0.0 && isPatientDead(patient)) return bed
        }
        return -1
    }

    private fun isPatientDead(patient: Patient): Boolean =
        PhysiologyBridge.isDead(patient.bloodGas, patient.params)

    /**
     * Transport a dead patient out of the room: they despawn from the bed
     * immediately (orderlies wheel them out behind the scenes) and the
     * server roster drops them right away, freeing the bed.
     */
    fun transportDead(patient: Patient) {
        val bed = inBed[patient.id] ?: return
        inBed.remove(patient.id)
        // Kill any pending walk-in/climb for them too (edge case safety).
        arrivals.removeIf { it.patient.id == patient.id }
        onTransportComplete?.invoke(patient)
    }

    /**
     * Press T at a bed: transport the DEAD patient out. Only dead patients
     * qualify; returns true when a transport started.
     */
    fun transportDeadAtPlayer(): Boolean {
        for (bed in 0 until N_BEDS) {
            if (!playerNearBed(bed)) continue
            val patient = patientInBed(bed) ?: continue
            if (!isPatientDead(patient)) continue
            transportDead(patient)
            return true
        }
        return false
    }

    /** Hook set by the application: drops the patient from the server roster. */
    var onTransportComplete: ((Patient) -> Unit)? = null

    fun dispose() {
        white.dispose()
        monitorOverlay.dispose()
        bloodOverlay.dispose()
        medicationOverlay.dispose()
        PixelArt.dispose()
    }
}