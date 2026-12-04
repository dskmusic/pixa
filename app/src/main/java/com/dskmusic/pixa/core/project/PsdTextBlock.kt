package com.dskmusic.pixa.core.project

import android.graphics.Color
import com.dskmusic.pixa.core.model.TextAlign
import com.dskmusic.pixa.core.model.TextSpec
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.util.Locale

/**
 * Bloque "TySh" de Photoshop: lo que hace que una capa de texto siga siendo editable.
 *
 * El formato (descriptor + EngineData, un PostScript propietario) es enorme, asi que no se
 * genera de cero: se parte de una plantilla guardada de un PSD real (assets/psd_text_template.bin)
 * y solo se sustituyen texto, fuente, tamano, color, alineacion, estilo y posicion.
 *
 * ponytail: texto de un solo estilo y en una linea de parrafo (punto de texto, sin caja);
 * al editar en Photoshop se recoloca desde la linea base estimada. Varios estilos por
 * palabra o texto en caja quedarian para una version posterior.
 */
object PsdTextBlock {

    /**
     * Devuelve los bytes del bloque, o null si no se puede (plantilla inesperada).
     * [xx..yy] es la parte lineal de la transformacion y [tx],[ty] el origen del texto
     * (linea base, a la izquierda / centro / derecha segun la alineacion).
     */
    fun build(
        template: ByteArray, spec: TextSpec,
        xx: Double, xy: Double, yx: Double, yy: Double, tx: Double, ty: Double,
    ): ByteArray? = runCatching { buildOrThrow(template, spec, xx, xy, yx, yy, tx, ty) }.getOrNull()

    private fun buildOrThrow(
        t: ByteArray, spec: TextSpec,
        xx: Double, xy: Double, yx: Double, yy: Double, tx: Double, ty: Double,
    ): ByteArray {
        val b = ByteBuffer.wrap(t)
        val txt = find(t, "Txt TEXT")
        val engKey = find(t, "EngineDatatdta")
        require(txt >= 0 && engKey > txt)
        val oldChars = b.getInt(txt + 8)
        val textEnd = txt + 12 + oldChars * 2
        val engLenPos = engKey + 14
        val oldEngLen = b.getInt(engLenPos)
        val engStart = engLenPos + 4

        // En Photoshop los parrafos se separan con \r y el texto termina siempre en \r.
        val body = spec.text.replace("\r\n", "\n").replace('\n', '\r')
        val full = body + "\r"
        val engine = patchEngine(String(t, engStart, oldEngLen, Charsets.ISO_8859_1), spec, full)
            .toByteArray(Charsets.ISO_8859_1)

        val out = ByteArrayOutputStream()
        val o = DataOutputStream(out)
        val prefix = t.copyOfRange(0, txt + 8)
        // Transformacion: seis doubles tras la version (2 bytes).
        val pb = ByteBuffer.wrap(prefix)
        doubleArrayOf(xx, xy, yx, yy, tx, ty).forEachIndexed { i, v -> pb.putDouble(2 + i * 8, v) }
        o.write(prefix)
        o.writeInt(full.length)
        o.write(full.toByteArray(Charsets.UTF_16BE))
        o.write(t, textEnd, engLenPos - textEnd)
        o.writeInt(engine.size)
        o.write(engine)
        o.write(t, engStart + oldEngLen, t.size - (engStart + oldEngLen))
        return out.toByteArray()
    }

    private fun find(a: ByteArray, pat: String): Int {
        val p = pat.toByteArray(Charsets.ISO_8859_1)
        outer@ for (i in 0..a.size - p.size) {
            for (j in p.indices) if (a[i + j] != p[j]) continue@outer
            return i
        }
        return -1
    }

    /** Cadena PostScript en UTF-16BE con BOM, con escapes en ( ) y \. */
    private fun ps(s: String): String {
        val raw = byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + s.toByteArray(Charsets.UTF_16BE)
        val sb = StringBuilder("(")
        for (v in raw) {
            val c = v.toInt() and 0xFF
            if (c == '('.code || c == ')'.code || c == '\\'.code) sb.append('\\')
            sb.append(c.toChar())
        }
        return sb.append(')').toString()
    }

    /** Fin (exclusivo) de la cadena PostScript que empieza en el '(' de [start]. */
    private fun psEnd(s: String, start: Int): Int {
        var i = start + 1
        while (i < s.length && s[i] != ')') i += if (s[i] == '\\') 2 else 1
        return i + 1
    }

    private fun num(v: Float) = String.format(Locale.US, "%.4f", v)

    private fun patchEngine(src: String, spec: TextSpec, full: String): String {
        var e = src

        // 1. Texto.
        val tAt = e.indexOf("/Text (")
        require(tAt >= 0)
        val tPar = tAt + "/Text ".length
        e = e.substring(0, tPar) + ps(full) + e.substring(psEnd(e, tPar))

        // 2. Longitud de las tiradas de parrafo y de estilo: un solo tramo con todo el texto.
        e = e.replace(Regex("/RunLengthArray\\s*\\[[^\\]]*\\]"), "/RunLengthArray [ ${full.length} ]")

        // 3. Alineacion de la primera tirada de parrafo (0 izq., 1 der., 2 centro).
        val just = when (spec.align) { TextAlign.LEFT -> 0; TextAlign.RIGHT -> 1; TextAlign.CENTER -> 2 }
        val jm = Regex("/Justification\\s+\\d").find(e)
        require(jm != null)
        e = e.replaceRange(jm.range, "/Justification $just")

        // 4. Estilo de la tirada: fuente 0 del FontSet, tamano, negrita, color...
        val c = spec.color
        val lead = spec.lineHeightMul * 1.17f * spec.sizePx
        val style = buildString {
            append("/Font 0\n/FontSize ${num(spec.sizePx)}\n")
            append("/FauxBold ${spec.bold}\n/FauxItalic ${spec.italic}\n")
            append("/AutoLeading false\n/Leading ${num(lead)}\n")
            append("/Tracking ${(spec.letterSpacingEm * 1000f).toInt()}\n")
            append("/FontCaps ${if (spec.allCaps) 2 else 0}\n")
            append("/Underline ${spec.underline}\n/Strikethrough ${spec.strikethrough}\n")
            append("/FillColor\n<<\n/Type 1\n/Values [ ${num(Color.alpha(c) / 255f)} ")
            append("${num(Color.red(c) / 255f)} ${num(Color.green(c) / 255f)} ${num(Color.blue(c) / 255f)} ]\n>>")
        }
        val sm = Regex("/Font 0\\s*/FontSize\\s+[\\d.]+\\s*/FauxBold\\s+(true|false)").find(e)
        require(sm != null)
        e = e.replaceRange(sm.range, style)

        // 5. Nombre PostScript de la fuente en la primera entrada de /FontSet.
        val fs = e.indexOf("/FontSet")
        val nAt = e.indexOf("/Name (", fs)
        require(fs >= 0 && nAt > fs)
        val nPar = nAt + "/Name ".length
        e = e.substring(0, nPar) + ps(postScriptName(spec)) + e.substring(psEnd(e, nPar))
        return e
    }

    /** Aproximacion al nombre PostScript: "Open Sans" + negrita -> "OpenSans-Bold". */
    fun postScriptName(spec: TextSpec): String {
        val family = spec.font.family.replace(" ", "")
        if (family.equals("Arial", true)) {
            return "Arial" + when {
                spec.bold && spec.italic -> "-BoldItalicMT"
                spec.bold -> "-BoldMT"
                spec.italic -> "-ItalicMT"
                else -> "MT"
            }
        }
        val style = when {
            spec.bold && spec.italic -> "BoldItalic"
            spec.bold -> "Bold"
            spec.italic -> "Italic"
            else -> "Regular"
        }
        return "$family-$style"
    }
}
