package com.github.kusa233.tablet.render2d

import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.g2d.SpriteBatch
import com.badlogic.gdx.graphics.g2d.TextureRegion

/**
 * Programmatic pixel art. Two kinds of textures:
 *  - one furniture/player sheet (beds, monitor, IV pole + pump, player frames),
 *  - per-clothing-color patient textures generated on demand (lying + walking),
 *    so every patient can wear a different random color with crisp pixels.
 *
 * All sprites are drawn at a 2x scale in the scene (Terraria-like chunky
 * pixels) with nearest-neighbour filtering.
 */
object PixelArt {

    // ---- palette (ARGB) ----
    private const val SKIN = 0xfff2c89e.toInt()
    private const val SKIN_D = 0xffd9a87a.toInt()
    private const val HAIR = 0xff3a2a1c.toInt()
    private const val HAIR_D = 0xff59412d.toInt()
    private const val EYE = 0xff212121.toInt()
    private const val BED_FRAME = 0xff6c7d78.toInt()
    private const val BED_FRAME_D = 0xff53615d.toInt()
    private const val MATTRESS = 0xffd8dbd2.toInt()
    private const val MATTRESS_D = 0xffbcc0b5.toInt()
    private const val PILLOW = 0xfff2f3ed.toInt()
    private const val MON_BODY = 0xff2c2f33.toInt()
    private const val MON_BODY_D = 0xff1f2124.toInt()
    private const val SCREEN_BG = 0xff07180d.toInt()
    private const val POLE = 0xff9ba1a6.toInt()
    private const val POLE_D = 0xff7a8085.toInt()
    private const val IV_BAG = 0xffb4d9e0.toInt()
    private const val PUMP = 0xff3c4045.toInt()
    private const val PUMP_D = 0xff2a2d31.toInt()
    private const val WHEEL = 0xff242628.toInt()
    private const val SHOE = 0xff2e2a24.toInt()
    private const val WIRE = 0xffcfd3ca.toInt()
    private const val ELECTRODE = 0xffd44a3a.toInt()
    private const val PROBE = 0xff33363a.toInt()
    private const val PANTS = 0xff4a5a68.toInt()
    private const val SCRUBS = 0xff3c6e8f.toInt()
    private const val SCRUBS_D = 0xff2f5873.toInt()
    private const val CAP = 0xffeef2f4.toInt()

    /** Clothing colors patients are randomly dressed in. */
    val CLOTHES_COLORS = intArrayOf(
        0xffc0504d.toInt(), 0xff4f81bd.toInt(), 0xff9bbb59.toInt(),
        0xff8064a2.toInt(), 0xff4bacc6.toInt(), 0xfff79646.toInt(),
        0xffd9a521.toInt(), 0xff77933c.toInt(), 0xff6b8e9f.toInt(),
        0xff8b6f47.toInt(),
    )

    /** Pick a stable pseudo-random clothing color for a patient id. */
    fun clothingFor(id: java.util.UUID): Int =
        CLOTHES_COLORS[(id.hashCode() and 0x7fffffff) % CLOTHES_COLORS.size]

    // ------------------------------------------------------------------
    // Sheet layout (native pixels)
    // ------------------------------------------------------------------

    private const val SHEET = 256

    // Furniture.
    const val BED_W = 30; const val BED_H = 34
    private const val BED_X = 0; private const val BED_Y = 0

    /** Bedside monitor body only (sits on the equipment rail). */
    const val MON_W = 30; const val MON_H = 26
    private const val MON_X = 66; private const val MON_Y = 0

    /** IV pole: narrow, the column is at native x 4..6. */
    const val POLE_W = 12; const val POLE_H = 82
    private const val POLE_X = 98; private const val POLE_Y = 0

    /** Infusion pump body (sits on the equipment rail). */
    const val PUMP_W = 20; const val PUMP_H = 16
    private const val PUMP_X = 112; private const val PUMP_Y = 0

    /** Hanging IV bag. */
    const val BAG_W = 10; const val BAG_H = 14
    private const val BAG_X = 112; private const val BAG_Y = 20

    // Player: 20x40 frames at y=100.
    const val PLAYER_W = 20; const val PLAYER_H = 40
    private const val PLAYER_X = 0; private const val PLAYER_Y = 100

    private var sheet: Texture? = null

    private fun tex(): Texture = sheet ?: build().also { sheet = it }

    private fun build(): Texture {
        val pm = Pixmap(SHEET, SHEET, Pixmap.Format.RGBA8888)
        drawBed(pm)
        drawMonitor(pm)
        drawPole(pm)
        drawBag(pm)
        drawPump(pm)
        drawPlayer(pm)
        val t = Texture(pm)
        sheetPixmap = pm
        t.setFilter(Texture.TextureFilter.Nearest, Texture.TextureFilter.Nearest)
        return t
    }

    private var sheetPixmap: Pixmap? = null

    /** Debug helper: write the generated sprite sheet to a PNG. */
    fun debugDumpSheet(path: String) {
        val pm = sheetPixmap ?: return
        com.badlogic.gdx.graphics.PixmapIO.writePNG(com.badlogic.gdx.Gdx.files.absolute(path), pm)
    }

    private fun px(pm: Pixmap, x: Int, y: Int, color: Int, w: Int = 1, h: Int = 1) {
        // Color is packed as 0xAARRGGBB.
        pm.setColor(
            ((color ushr 16) and 0xff) / 255f,
            ((color ushr 8) and 0xff) / 255f,
            (color and 0xff) / 255f,
            ((color ushr 24) and 0xff) / 255f
        )
        pm.fillRectangle(x, y, w, h)
    }

    // ------------------------------------------------------------------
    // ------------------------------------------------------------------
    // Bed 64x28 - drawn side-on but FACING THE PLAYER: the near-side rail,
    // the mattress front face and the head/foot boards are all visible, so
    // the bed reads as opening toward the viewer.
    // ------------------------------------------------------------------

    // ------------------------------------------------------------------
    // Bed 30x32 - FOOT-END VIEW: the player looks at the foot of the bed,
    // the head end recedes upward with a little perspective. Compact on
    // purpose so five beds fit comfortably.
    // ------------------------------------------------------------------

    private fun drawBed(pm: Pixmap) {
        val ox = BED_X
        val oy = BED_Y
        // Headboard at the far end (top).
        px(pm, ox + 5, oy + 0, BED_FRAME, 20, 4)
        px(pm, ox + 5, oy + 0, 0xff8c9a94.toInt(), 20, 1)
        // Pillow behind the patient's head.
        px(pm, ox + 8, oy + 4, PILLOW, 14, 3)
        px(pm, ox + 8, oy + 6, 0xffd7dad0.toInt(), 14, 1)
        // Mattress: a light surface that is WIDER than the patient, so the
        // mattress still reads clearly around the body from the foot end.
        val bands = intArrayOf(4, 4, 3, 3, 3, 2, 2, 2)
        for ((i, inset) in bands.withIndex()) {
            val y = oy + 7 + i * 2
            px(pm, ox + inset, y, 30 - inset * 2, 2, MATTRESS)
            if (i == 0) px(pm, ox + inset, y, 30 - inset * 2, 1, 0xffeef0e9.toInt())
        }
        // Mattress front face below the patient's feet (the visible edge).
        px(pm, ox + 2, oy + 20, MATTRESS, 26, 3)
        px(pm, ox + 2, oy + 20, 0xffeef0e9.toInt(), 26, 1)
        px(pm, ox + 2, oy + 22, MATTRESS_D, 26, 1)
        // Deck / frame under the mattress.
        px(pm, ox + 3, oy + 23, BED_FRAME_D, 24, 4)
        px(pm, ox + 3, oy + 23, BED_FRAME, 24, 1)
        // Side rails in front of the mattress.
        px(pm, ox + 1, oy + 6, BED_FRAME, 2, 18)
        px(pm, ox + 27, oy + 6, BED_FRAME, 2, 18)
        px(pm, ox + 1, oy + 6, BED_FRAME_D, 1, 18)
        px(pm, ox + 28, oy + 6, BED_FRAME_D, 1, 18)
        // Footboard in the foreground (toward the player).
        px(pm, ox + 1, oy + 27, BED_FRAME, 28, 5)
        px(pm, ox + 1, oy + 27, 0xff8c9a94.toInt(), 28, 1)
        px(pm, ox + 1, oy + 31, BED_FRAME_D, 28, 1)
        // Legs + casters.
        px(pm, ox + 3, oy + 32, BED_FRAME_D, 3, 2)
        px(pm, ox + 24, oy + 32, BED_FRAME_D, 3, 2)
    }
    private fun drawMonitor(pm: Pixmap) {
        val ox = MON_X
        val oy = MON_Y
        px(pm, ox, oy, MON_BODY, MON_W, MON_H)
        px(pm, ox, oy, MON_BODY_D, MON_W, 2)
        px(pm, ox, oy + MON_H - 2, MON_BODY_D, MON_W, 2)
        // Screen inset (live content drawn by the scene).
        px(pm, ox + 4, oy + 4, SCREEN_BG, MON_W - 8, 16)
        // Button row.
        px(pm, ox + 6, oy + 22, MON_BODY_D, 2, 2)
        px(pm, ox + 11, oy + 22, MON_BODY_D, 2, 2)
        px(pm, ox + 16, oy + 22, MON_BODY_D, 2, 2)
        // Mounting foot resting on the rail.
        px(pm, ox + 10, oy + MON_H, MON_BODY_D, 10, 2)
    }

    // ------------------------------------------------------------------
    // IV pole 12x82 (column at native x 4..6) and hanging bag 10x14
    // ------------------------------------------------------------------

    private fun drawPole(pm: Pixmap) {
        val ox = POLE_X
        val oy = POLE_Y
        // Column running from the base up past the equipment rail.
        px(pm, ox + 4, oy + 2, POLE, 2, 78)
        px(pm, ox + 4, oy + 2, POLE_D, 1, 78)
        // Base + casters.
        px(pm, ox + 1, oy + 76, POLE, 10, 2)
        px(pm, ox, oy + 78, WHEEL, 3, 3)
        px(pm, ox + 9, oy + 78, WHEEL, 3, 3)
        // Top cross arm.
        px(pm, ox, oy, POLE, 12, 2)
    }

    private fun drawBag(pm: Pixmap) {
        val ox = BAG_X
        val oy = BAG_Y
        // Hanger loop.
        px(pm, ox + 4, oy, WIRE, 2, 2)
        // Bag body (translucent-looking blue).
        px(pm, ox + 1, oy + 2, IV_BAG, 8, 10)
        px(pm, ox + 2, oy + 4, 0xffe6f6fa.toInt(), 1, 6)
        px(pm, ox + 1, oy + 12, IV_BAG, 8, 1)
        // Drip outlet.
        px(pm, ox + 4, oy + 13, WIRE, 2, 1)
    }

    // ------------------------------------------------------------------
    // Infusion pump 20x16 (body only - it sits on the equipment rail)
    // ------------------------------------------------------------------

    private fun drawPump(pm: Pixmap) {
        val ox = PUMP_X
        val oy = PUMP_Y
        px(pm, ox, oy, PUMP, PUMP_W, PUMP_H)
        px(pm, ox, oy, PUMP_D, PUMP_W, 1)
        px(pm, ox, oy + PUMP_H - 1, PUMP_D, PUMP_W, 1)
        // Screen (live drug code drawn by the scene).
        px(pm, ox + 2, oy + 2, SCREEN_BG, 9, 7)
        // Keypad.
        for (k in 0 until 4) px(pm, ox + 12 + (k % 2) * 3, oy + 3 + (k / 2) * 4, PUMP_D, 2, 2)
        // Infusion line clamp + mounting foot.
        px(pm, ox + 2, oy + PUMP_H, PUMP_D, 4, 1)
        px(pm, ox + 13, oy + PUMP_H, PUMP_D, 4, 1)
    }

    // ------------------------------------------------------------------
    // Player 20x40, three frames (idle, walk A, walk B), facing right
    // ------------------------------------------------------------------

    private fun drawPlayer(pm: Pixmap) {
        for (f in 0 until 3) drawPlayerFrame(pm, PLAYER_X + f * (PLAYER_W + 2), PLAYER_Y, f)
    }

    private fun drawPlayerFrame(pm: Pixmap, ox: Int, oy: Int, frame: Int) {
        // Head + cap.
        px(pm, ox + 6, oy + 2, SKIN, 9, 8)
        px(pm, ox + 5, oy + 0, CAP, 10, 3)
        px(pm, ox + 5, oy + 3, CAP, 1, 2)
        px(pm, ox + 6, oy + 4, HAIR, 2, 3)
        px(pm, ox + 10, oy + 5, EYE, 1, 1)
        px(pm, ox + 12, oy + 5, EYE, 1, 1)
        // Torso (scrubs) + badge.
        px(pm, ox + 5, oy + 10, SCRUBS, 11, 13)
        px(pm, ox + 5, oy + 10, SCRUBS_D, 11, 1)
        px(pm, ox + 6, oy + 12, 0xfff2f3ed.toInt(), 2, 3)
        // Arms + legs per frame.
        when (frame) {
            0 -> {
                px(pm, ox + 3, oy + 11, SKIN, 2, 9)
                px(pm, ox + 16, oy + 11, SKIN, 2, 9)
                px(pm, ox + 6, oy + 23, SCRUBS_D, 4, 13)
                px(pm, ox + 11, oy + 23, SCRUBS_D, 4, 13)
                px(pm, ox + 5, oy + 36, SHOE, 5, 4)
                px(pm, ox + 11, oy + 36, SHOE, 5, 4)
            }
            1 -> {
                px(pm, ox + 3, oy + 11, SKIN, 2, 8)
                px(pm, ox + 16, oy + 12, SKIN, 2, 8)
                px(pm, ox + 5, oy + 23, SCRUBS_D, 4, 12)
                px(pm, ox + 11, oy + 24, SCRUBS_D, 4, 11)
                px(pm, ox + 4, oy + 34, SHOE, 5, 4)
                px(pm, ox + 12, oy + 35, SHOE, 5, 4)
            }
            else -> {
                px(pm, ox + 3, oy + 12, SKIN, 2, 8)
                px(pm, ox + 16, oy + 11, SKIN, 2, 8)
                px(pm, ox + 6, oy + 24, SCRUBS_D, 4, 11)
                px(pm, ox + 11, oy + 23, SCRUBS_D, 4, 12)
                px(pm, ox + 5, oy + 35, SHOE, 5, 4)
                px(pm, ox + 11, oy + 34, SHOE, 5, 4)
            }
        }
    }

    // ------------------------------------------------------------------
    // Patients (per clothing color)
    // ------------------------------------------------------------------

    /** Lying patient 56x30, wearing a shirt in [color], head at the RIGHT. */
    fun patientLying(color: Int): Texture =
        patientCache.getOrPut(color) { buildPatientLying(color) }

    private val patientCache = HashMap<Int, Texture>()

    private fun buildPatientLying(color: Int): Texture {
        // Foot-end view, foreshortened to fit the mattress surface: the head
        // is at the far end (top) and the feet are nearest to the player.
        val pm = Pixmap(22, 16, Pixmap.Format.RGBA8888)
        // Head (far end) with hair.
        px(pm, 8, 0, SKIN, 7, 4)
        px(pm, 8, 0, HAIR, 7, 1)
        px(pm, 8, 0, HAIR, 1, 3)
        px(pm, 10, 2, EYE, 1, 1)
        px(pm, 12, 2, EYE, 1, 1)
        // Shoulders / torso in the patient's clothing color.
        px(pm, 5, 4, color, 13, 5)
        px(pm, 5, 4, darken(color), 13, 1)
        // Arms along the sides.
        px(pm, 3, 5, SKIN, 2, 4)
        px(pm, 18, 5, SKIN, 2, 4)
        // ECG electrodes on the chest.
        px(pm, 8, 6, ELECTRODE, 1, 1)
        px(pm, 10, 6, ELECTRODE, 1, 1)
        px(pm, 12, 6, ELECTRODE, 1, 1)
        // SpO2 probe on the right hand, IV hub on the left forearm.
        px(pm, 18, 8, PROBE, 2, 2)
        px(pm, 3, 7, 0xffffffff.toInt(), 2, 1)
        // Legs toward the viewer.
        px(pm, 7, 9, PANTS, 3, 4)
        px(pm, 12, 9, PANTS, 3, 4)
        // Feet nearest to the player.
        px(pm, 6, 13, SHOE, 4, 3)
        px(pm, 12, 13, SHOE, 4, 3)
        val t = Texture(pm)
        pm.dispose()
        t.setFilter(Texture.TextureFilter.Nearest, Texture.TextureFilter.Nearest)
        return t
    }

    fun patientWalking(frame: Int, color: Int): Texture =
        walkCache.getOrPut(color * 10 + frame) { buildPatientWalking(color, frame) }

    private val walkCache = HashMap<Int, Texture>()

    private fun buildPatientWalking(color: Int, frame: Int): Texture {
        val pm = Pixmap(18, 40, Pixmap.Format.RGBA8888)
        // Head + hair + eyes.
        px(pm, 7, 0, SKIN, 8, 9)
        px(pm, 7, 0, HAIR, 8, 2)
        px(pm, 7, 0, HAIR, 1, 4)
        px(pm, 11, 3, EYE, 1, 1)
        px(pm, 13, 3, EYE, 1, 1)
        // Shirt.
        px(pm, 5, 9, color, 10, 13)
        // Arm.
        if (frame == 0) {
            px(pm, 3, 10, color, 3, 7)
            px(pm, 3, 17, SKIN, 3, 3)
        } else {
            px(pm, 3, 11, color, 3, 6)
            px(pm, 3, 16, SKIN, 3, 3)
        }
        // Legs + shoes.
        if (frame == 0) {
            px(pm, 6, 22, PANTS, 3, 13)
            px(pm, 10, 22, PANTS, 3, 10)
            px(pm, 5, 34, SHOE, 4, 4)
            px(pm, 10, 31, SHOE, 4, 4)
        } else {
            px(pm, 6, 22, PANTS, 3, 10)
            px(pm, 10, 22, PANTS, 3, 13)
            px(pm, 5, 31, SHOE, 4, 4)
            px(pm, 10, 34, SHOE, 4, 4)
        }
        val t = Texture(pm)
        pm.dispose()
        t.setFilter(Texture.TextureFilter.Nearest, Texture.TextureFilter.Nearest)
        return t
    }

    private fun darken(c: Int): Int {
        val r = ((c ushr 16) and 0xff) * 0.82f
        val g = ((c ushr 8) and 0xff) * 0.82f
        val b = (c and 0xff) * 0.82f
        return (0xff shl 24) or (r.toInt() shl 16) or (g.toInt() shl 8) or b.toInt()
    }

    // ------------------------------------------------------------------
    // Furniture draw helpers (TextureRegion based)
    // ------------------------------------------------------------------

    private var bedRegion: TextureRegion? = null
    private var monRegion: TextureRegion? = null
    private var poleRegion: TextureRegion? = null
    private var bagRegion: TextureRegion? = null
    private var pumpRegion: TextureRegion? = null
    private var playerRegions: Array<TextureRegion>? = null

    private fun bedReg() = bedRegion ?: TextureRegion(tex(), BED_X, BED_Y, BED_W, BED_H).also { bedRegion = it }
    private fun monReg() = monRegion ?: TextureRegion(tex(), MON_X, MON_Y, MON_W, MON_H).also { monRegion = it }
    private fun poleReg() = poleRegion ?: TextureRegion(tex(), POLE_X, POLE_Y, POLE_W, POLE_H).also { poleRegion = it }
    private fun bagReg() = bagRegion ?: TextureRegion(tex(), BAG_X, BAG_Y, BAG_W, BAG_H).also { bagRegion = it }
    private fun pumpReg() = pumpRegion ?: TextureRegion(tex(), PUMP_X, PUMP_Y, PUMP_W, PUMP_H).also { pumpRegion = it }

    private fun playerRegs(): Array<TextureRegion> = playerRegions ?: Array(3) { f ->
        TextureRegion(tex(), PLAYER_X + f * (PLAYER_W + 2), PLAYER_Y, PLAYER_W, PLAYER_H)
    }.also { playerRegions = it }

    fun drawBed(batch: SpriteBatch, x: Float, y: Float, s: Float) {
        resetColor(batch)
        batch.draw(bedReg(), x, y, BED_W * s, BED_H * s)
    }

    fun drawMonitor(batch: SpriteBatch, x: Float, y: Float, s: Float) {
        resetColor(batch)
        batch.draw(monReg(), x, y, MON_W * s, MON_H * s)
    }

    fun drawPole(batch: SpriteBatch, x: Float, y: Float, s: Float) {
        resetColor(batch)
        batch.draw(poleReg(), x, y, POLE_W * s, POLE_H * s)
    }

    fun drawBag(batch: SpriteBatch, x: Float, y: Float, s: Float) {
        resetColor(batch)
        batch.draw(bagReg(), x, y, BAG_W * s, BAG_H * s)
    }

    fun drawPump(batch: SpriteBatch, x: Float, y: Float, s: Float) {
        resetColor(batch)
        batch.draw(pumpReg(), x, y, PUMP_W * s, PUMP_H * s)
    }

    /** Sprites carry their own colors, so they are always drawn untinted. */
    private fun resetColor(batch: SpriteBatch) {
        batch.setColor(1f, 1f, 1f, 1f)
    }

    fun drawPlayer(
        batch: SpriteBatch, x: Float, y: Float, s: Float,
        frame: Int, faceLeft: Boolean,
    ) {
        resetColor(batch)
        val region = playerRegs()[frame.coerceIn(0, 2)]
        val w = PLAYER_W * s
        val h = PLAYER_H * s
        if (faceLeft) {
            // Negative width mirrors the quad, flipping the sprite.
            batch.draw(region, x + w, y, -w, h)
        } else {
            batch.draw(region, x, y, w, h)
        }
    }

    fun drawLyingPatient(batch: SpriteBatch, tex: Texture, x: Float, y: Float, s: Float) {
        resetColor(batch)
        batch.draw(tex, x, y, 22f * s, 16f * s)
    }

    fun drawWalkingPatient(batch: SpriteBatch, tex: Texture, x: Float, y: Float, s: Float) {
        resetColor(batch)
        batch.draw(tex, x, y, 18f * s, 40f * s)
    }

    fun dispose() {
        sheet?.dispose()
        sheet = null
        bedRegion = null
        monRegion = null
        poleRegion = null
        bagRegion = null
        pumpRegion = null
        playerRegions = null
        patientCache.values.forEach { it.dispose() }
        patientCache.clear()
        walkCache.values.forEach { it.dispose() }
        walkCache.clear()
    }
}
