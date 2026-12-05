package com.zukatune.desktop

import java.awt.BasicStroke
import java.awt.Color
import java.awt.GradientPaint
import java.awt.RenderingHints
import java.awt.geom.Ellipse2D
import java.awt.geom.GeneralPath
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import javax.imageio.ImageIO

/**
 * Generates crisp ZukaTune app icons (Java2D BufferedImage, PNG, and multi-resolution Windows ICO)
 * using the app's exact coral accent theme (`#FF4D6D`).
 */
object DesktopIconGenerator {

    fun renderIcon(size: Int): BufferedImage {
        val img = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)

            val bundledLogo = runCatching {
                DesktopIconGenerator::class.java.getResourceAsStream("/web/icon.png")?.use { stream ->
                    ImageIO.read(stream)
                }
            }.getOrNull()

            if (bundledLogo != null) {
                g.drawImage(bundledLogo, 0, 0, size, size, null)
                return img
            }

            val pad = size * 0.04f
            val boxSize = size - pad * 2f
            val arc = size * 0.24f

            // Coral gradient rounded background
            val bgGrad = GradientPaint(
                0f, 0f, Color(0xFF, 0x4D, 0x6D),
                size.toFloat(), size.toFloat(), Color(0xB8, 0x1D, 0x45)
            )
            g.paint = bgGrad
            g.fill(RoundRectangle2D.Float(pad, pad, boxSize, boxSize, arc, arc))

            // Subtle inner dark ring
            g.color = Color(255, 255, 255, 40)
            g.stroke = BasicStroke((size * 0.025f).coerceAtLeast(1f))
            g.draw(RoundRectangle2D.Float(pad, pad, boxSize, boxSize, arc, arc))

            // White double-beamed music note
            g.color = Color.WHITE
            val s = size.toFloat()

            // Note heads
            val headW = s * 0.19f
            val headH = s * 0.145f
            g.fill(Ellipse2D.Float(s * 0.24f, s * 0.62f, headW, headH))
            g.fill(Ellipse2D.Float(s * 0.56f, s * 0.55f, headW, headH))

            // Stems & angled top beam
            val stemW = (s * 0.075f).coerceAtLeast(1.4f)
            g.stroke = BasicStroke(stemW, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)

            val x1 = s * 0.405f
            val y1Bottom = s * 0.68f
            val y1Top = s * 0.30f

            val x2 = s * 0.725f
            val y2Bottom = s * 0.61f
            val y2Top = s * 0.23f

            val path = GeneralPath().apply {
                moveTo(x1, y1Bottom)
                lineTo(x1, y1Top)
                lineTo(x2, y2Top)
                lineTo(x2, y2Bottom)
            }
            g.draw(path)

            // Thick beam bar across top
            val beam = GeneralPath().apply {
                moveTo(x1 - stemW * 0.3f, y1Top)
                lineTo(x2 + stemW * 0.3f, y2Top)
                lineTo(x2 + stemW * 0.3f, y2Top + s * 0.085f)
                lineTo(x1 - stemW * 0.3f, y1Top + s * 0.085f)
                closePath()
            }
            g.fill(beam)
        } finally {
            g.dispose()
        }
        return img
    }

    fun renderPngBytes(size: Int): ByteArray {
        val baos = ByteArrayOutputStream()
        ImageIO.write(renderIcon(size), "PNG", baos)
        return baos.toByteArray()
    }

    /**
     * Writes a Windows `.ico` containing embedded PNG images (16, 32, 48, 256 px).
     */
    fun writeIco(targetFile: File, sizes: List<Int> = listOf(16, 32, 48, 256)) {
        targetFile.parentFile?.mkdirs()
        val images = sizes.map { sz -> sz to renderPngBytes(sz) }
        val baos = ByteArrayOutputStream()
        DataOutputStream(baos).use { dos ->
            // ICONDIR header (little-endian)
            dos.writeShortLE(0)
            dos.writeShortLE(1) // type 1 = ICO
            dos.writeShortLE(images.size)

            var offset = 6 + images.size * 16
            for ((sz, png) in images) {
                val dimByte = if (sz >= 256) 0 else sz
                dos.writeByte(dimByte)
                dos.writeByte(dimByte)
                dos.writeByte(0) // color count
                dos.writeByte(0) // reserved
                dos.writeShortLE(1) // color planes
                dos.writeShortLE(32) // bpp
                dos.writeIntLE(png.size)
                dos.writeIntLE(offset)
                offset += png.size
            }
            for ((_, png) in images) {
                dos.write(png)
            }
        }
        targetFile.writeBytes(baos.toByteArray())
    }

    private fun DataOutputStream.writeShortLE(v: Int) {
        writeByte(v and 0xFF)
        writeByte((v ushr 8) and 0xFF)
    }

    private fun DataOutputStream.writeIntLE(v: Int) {
        writeByte(v and 0xFF)
        writeByte((v ushr 8) and 0xFF)
        writeByte((v ushr 16) and 0xFF)
        writeByte((v ushr 24) and 0xFF)
    }
}

object IconExportMain {
    @JvmStatic
    fun main(args: Array<String>) {
        if (args.size < 2) {
            error("Usage: IconExportMain <output.ico> <output.png>")
        }
        val icoOut = File(args[0])
        val pngOut = File(args[1])
        DesktopIconGenerator.writeIco(icoOut)
        pngOut.parentFile?.mkdirs()
        pngOut.writeBytes(DesktopIconGenerator.renderPngBytes(256))
    }
}
