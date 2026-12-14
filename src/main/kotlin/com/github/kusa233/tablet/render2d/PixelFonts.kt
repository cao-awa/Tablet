package com.github.kusa233.tablet.render2d

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.g2d.SpriteBatch

/**
 * Tiny 3x5 pixel font, two flavours:
 *  - [PixelFontPixmap] draws into a [Pixmap] (overlay screens, pixmap y-down),
 *  - [PixelFont2d] draws quads through a [SpriteBatch] in window pixel space
 *    (HUD, in-scene labels).
 */
object PixelFontPixmap {

    val GLYPHS: Map<Char, String> = mapOf(
        '0' to "111101101101111", '1' to "010110010010111",
        '2' to "111001111100111", '3' to "111001011001111",
        '4' to "101101111001001", '5' to "111100111001111",
        '6' to "111100111101111", '7' to "111001001010010",
        '8' to "111101111101111", '9' to "111101111001111",
        'A' to "010101111101101", 'B' to "110101110101110",
        'C' to "011100100100011", 'D' to "110101101101110",
        'E' to "111100110100111", 'F' to "111100110100100",
        'G' to "011100101101011", 'H' to "101101111101101",
        'I' to "111010010010111", 'J' to "001001001101010",
        'K' to "101101110101101", 'L' to "100100100100111",
        'M' to "101111111101101", 'N' to "101111101101101",
        'O' to "010101101101010", 'P' to "110101110100100",
        'Q' to "010101101010001", 'R' to "110101110101101",
        'S' to "011100010001110", 'T' to "111010010010010",
        'U' to "101101101101111", 'V' to "101101101101010",
        'W' to "101101111111101", 'X' to "101101010101101",
        'Y' to "101101010010010", 'Z' to "111001010100111",
        ' ' to "000000000000000", '-' to "000000111000000",
        '.' to "000000000000010", ':' to "000010000010000",
        '/' to "001001010100100", '%' to "101001010100101",
        '!' to "010010010000010", '+' to "000010111010000",
        '=' to "000111000111000", '?' to "110001010000010",
    )

    val SPACE = "000000000000000"

    /** Draw text into a pixmap; (x, y) is the top-left of the text block. */
    fun draw(pixmap: Pixmap, text: String, x: Int, y: Int, scale: Int, color: Color) {
        pixmap.setColor(color)
        var cx = x
        for (ch in text.uppercase()) {
            val glyph = GLYPHS[ch] ?: SPACE
            for (row in 0 until 5) {
                for (col in 0 until 3) {
                    if (glyph[row * 3 + col] == '1') {
                        pixmap.fillRectangle(cx + col * scale, y + row * scale, scale, scale)
                    }
                }
            }
            cx += 4 * scale
        }
    }

    fun width(text: String, scale: Int): Int = text.length * 4 * scale
}

/** Quad-based variant for in-scene/HUD text; y is the BOTTOM of the text. */
object PixelFont2d {

    private var white: Texture? = null

    private fun tex(): Texture = white ?: run {
        val pm = Pixmap(1, 1, Pixmap.Format.RGBA8888)
        pm.setColor(1f, 1f, 1f, 1f)
        pm.fill()
        Texture(pm).also { pm.dispose() }.also { white = it }
    }

    fun width(text: String, scale: Float): Float = text.length * 4f * scale

    /** Draw text with (x, y) at the bottom-left of the block. */
    fun draw(batch: SpriteBatch, text: String, x: Float, y: Float, scale: Float, color: Color) {
        val t = tex()
        batch.setColor(color)
        var cx = x
        for (ch in text.uppercase()) {
            val glyph = PixelFontPixmap.GLYPHS[ch] ?: PixelFontPixmap.SPACE
            for (row in 0 until 5) {
                for (col in 0 until 3) {
                    if (glyph[row * 3 + col] == '1') {
                        batch.draw(t, cx + col * scale, y + (4 - row) * scale, scale, scale)
                    }
                }
            }
            cx += 4f * scale
        }
        batch.setColor(1f, 1f, 1f, 1f)
    }

    /** Draw text with (x, y) at the top-left of the block. */
    fun drawTop(batch: SpriteBatch, text: String, x: Float, y: Float, scale: Float, color: Color) {
        draw(batch, text, x, y - 5f * scale, scale, color)
    }

    fun dispose() {
        white?.dispose()
        white = null
    }
}

/**
 * Quad-based 5x7 font for HUD elements that need the finer glyphs (e.g. the
 * action buttons); y is the BOTTOM of the text block.
 */
object PixelFont5x7Batch {

    private var white: Texture? = null

    private fun tex(): Texture = white ?: run {
        val pm = Pixmap(1, 1, Pixmap.Format.RGBA8888)
        pm.setColor(1f, 1f, 1f, 1f)
        pm.fill()
        Texture(pm).also { pm.dispose() }.also { white = it }
    }

    fun width(text: String, scale: Float): Float = text.length * 6f * scale

    fun height(scale: Float): Float = 7f * scale

    /** Draw text with (x, y) at the bottom-left of the block. */
    fun draw(batch: SpriteBatch, text: String, x: Float, y: Float, scale: Float, color: Color) {
        val t = tex()
        batch.setColor(color)
        var cx = x
        for (ch in text.uppercase()) {
            val glyph = PixelFont5x7.GLYPHS[ch] ?: PixelFont5x7.BLANK
            for (row in 0 until 7) {
                for (col in 0 until 5) {
                    if (glyph[row * 5 + col] == '1') {
                        batch.draw(t, cx + col * scale, y + (6 - row) * scale, scale, scale)
                    }
                }
            }
            cx += 6f * scale
        }
        batch.setColor(1f, 1f, 1f, 1f)
    }

    /** Draw text vertically centred inside a rectangle. */
    fun drawCentred(batch: SpriteBatch, text: String, r: com.badlogic.gdx.math.Rectangle, scale: Float, color: Color) {
        val tx = r.x + (r.width - width(text, scale)) / 2f
        val ty = r.y + (r.height - height(scale)) / 2f
        draw(batch, text, tx, ty, scale, color)
    }

    fun dispose() {
        white?.dispose()
        white = null
    }
}