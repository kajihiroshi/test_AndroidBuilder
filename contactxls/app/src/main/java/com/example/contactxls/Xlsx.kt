package com.example.contactxls

import android.util.Xml
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Minimal, dependency-free .xlsx (Office Open XML / SpreadsheetML) reader + writer.
 *
 * It only needs to handle flat tables of text, which is all an address book is, so the
 * writer emits inline-string cells and the reader understands shared strings, inline
 * strings and plain values. That keeps the whole thing to the JDK's zip classes plus the
 * XmlPullParser Android already ships.
 */
object Xlsx {

    /** One worksheet: a name and its rows (each row a list of cell strings). */
    data class Sheet(val name: String, val rows: List<List<String>>)

    // ---------------------------------------------------------------- writing

    fun write(out: OutputStream, sheets: List<Sheet>) {
        ZipOutputStream(out).use { zip ->
            entry(zip, "[Content_Types].xml", contentTypes(sheets.size))
            entry(zip, "_rels/.rels", rootRels())
            entry(zip, "xl/workbook.xml", workbook(sheets))
            entry(zip, "xl/_rels/workbook.xml.rels", workbookRels(sheets.size))
            sheets.forEachIndexed { i, s ->
                entry(zip, "xl/worksheets/sheet${i + 1}.xml", sheetXml(s.rows))
            }
        }
    }

    private fun entry(zip: ZipOutputStream, name: String, body: String) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(body.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }

    private fun contentTypes(sheetCount: Int): String {
        val overrides = StringBuilder()
        for (i in 1..sheetCount) {
            overrides.append(
                "<Override PartName=\"/xl/worksheets/sheet$i.xml\" " +
                    "ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>"
            )
        }
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
            "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
            "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
            "<Override PartName=\"/xl/workbook.xml\" " +
            "ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>" +
            overrides +
            "</Types>"
    }

    private fun rootRels(): String =
        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
            "<Relationship Id=\"rId1\" " +
            "Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" " +
            "Target=\"xl/workbook.xml\"/>" +
            "</Relationships>"

    private fun workbook(sheets: List<Sheet>): String {
        val sb = StringBuilder()
        sheets.forEachIndexed { i, s ->
            sb.append("<sheet name=\"${attr(s.name)}\" sheetId=\"${i + 1}\" r:id=\"rId${i + 1}\"/>")
        }
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" " +
            "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">" +
            "<sheets>$sb</sheets></workbook>"
    }

    private fun workbookRels(sheetCount: Int): String {
        val sb = StringBuilder()
        for (i in 1..sheetCount) {
            sb.append(
                "<Relationship Id=\"rId$i\" " +
                    "Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" " +
                    "Target=\"worksheets/sheet$i.xml\"/>"
            )
        }
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
            sb + "</Relationships>"
    }

    private fun sheetXml(rows: List<List<String>>): String {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
        sb.append("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>")
        rows.forEachIndexed { r, cells ->
            val rowNum = r + 1
            sb.append("<row r=\"$rowNum\">")
            cells.forEachIndexed { c, value ->
                val ref = colLetter(c) + rowNum
                // Everything is written as an inline string; phone numbers can start with
                // '+' or 0 and must not be mangled into numbers.
                sb.append("<c r=\"$ref\" t=\"inlineStr\"><is><t xml:space=\"preserve\">")
                sb.append(text(value))
                sb.append("</t></is></c>")
            }
            sb.append("</row>")
        }
        sb.append("</sheetData></worksheet>")
        return sb.toString()
    }

    private fun colLetter(index: Int): String {
        var i = index
        val sb = StringBuilder()
        while (true) {
            sb.insert(0, ('A' + (i % 26)))
            i = i / 26 - 1
            if (i < 0) break
        }
        return sb.toString()
    }

    private fun attr(s: String): String = text(s)

    private fun text(s: String): String = buildString {
        for (ch in s) when (ch) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&apos;")
            else -> if (ch.code < 0x20 && ch != '\t' && ch != '\n' && ch != '\r') append(' ') else append(ch)
        }
    }

    // ---------------------------------------------------------------- reading

    fun read(input: InputStream): List<Sheet> {
        val parts = unzip(input)
        val shared = parts["xl/sharedStrings.xml"]?.let { parseSharedStrings(it) } ?: emptyList()

        // name + r:id for each <sheet>, in document order.
        val wb = parts["xl/workbook.xml"] ?: return emptyList()
        val sheetRefs = parseWorkbook(wb) // list of (name, rId)
        val rels = parts["xl/_rels/workbook.xml.rels"]?.let { parseRels(it) } ?: emptyMap()

        val result = ArrayList<Sheet>()
        for ((idx, ref) in sheetRefs.withIndex()) {
            val target = rels[ref.second]?.let { normalize(it) }
                ?: "xl/worksheets/sheet${idx + 1}.xml"
            val xml = parts[target] ?: parts["xl/worksheets/sheet${idx + 1}.xml"] ?: continue
            result.add(Sheet(ref.first, parseSheet(xml, shared)))
        }
        return result
    }

    private fun unzip(input: InputStream): Map<String, ByteArray> {
        val map = HashMap<String, ByteArray>()
        ZipInputStream(input).use { zin ->
            var e = zin.nextEntry
            while (e != null) {
                if (!e.isDirectory) map[e.name] = zin.readBytes()
                zin.closeEntry()
                e = zin.nextEntry
            }
        }
        return map
    }

    private fun normalize(target: String): String {
        // Targets in workbook.xml.rels are relative to the xl/ folder.
        val t = target.removePrefix("/")
        return if (t.startsWith("xl/")) t else "xl/$t"
    }

    private fun parseSharedStrings(bytes: ByteArray): List<String> {
        val list = ArrayList<String>()
        val p = Xml.newPullParser()
        p.setInput(ByteArrayInputStream(bytes), null)
        var cur: StringBuilder? = null
        var inText = false
        var e = p.eventType
        while (e != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
            when (e) {
                org.xmlpull.v1.XmlPullParser.START_TAG -> when (p.name) {
                    "si" -> cur = StringBuilder()
                    "t" -> inText = true
                }
                org.xmlpull.v1.XmlPullParser.TEXT -> if (inText) cur?.append(p.text)
                org.xmlpull.v1.XmlPullParser.END_TAG -> when (p.name) {
                    "t" -> inText = false
                    "si" -> { list.add(cur?.toString() ?: ""); cur = null }
                }
            }
            e = p.next()
        }
        return list
    }

    private fun parseWorkbook(bytes: ByteArray): List<Pair<String, String>> {
        val list = ArrayList<Pair<String, String>>()
        val p = Xml.newPullParser()
        p.setInput(ByteArrayInputStream(bytes), null)
        var e = p.eventType
        while (e != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
            if (e == org.xmlpull.v1.XmlPullParser.START_TAG && p.name == "sheet") {
                val name = p.getAttributeValue(null, "name") ?: "Sheet${list.size + 1}"
                var rid = p.getAttributeValue(
                    "http://schemas.openxmlformats.org/officeDocument/2006/relationships", "id"
                )
                if (rid == null) {
                    // Some writers don't namespace-qualify; scan raw attributes.
                    for (i in 0 until p.attributeCount) {
                        if (p.getAttributeName(i).endsWith("id")) { rid = p.getAttributeValue(i); break }
                    }
                }
                list.add(name to (rid ?: ""))
            }
            e = p.next()
        }
        return list
    }

    private fun parseRels(bytes: ByteArray): Map<String, String> {
        val map = HashMap<String, String>()
        val p = Xml.newPullParser()
        p.setInput(ByteArrayInputStream(bytes), null)
        var e = p.eventType
        while (e != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
            if (e == org.xmlpull.v1.XmlPullParser.START_TAG && p.name == "Relationship") {
                val id = p.getAttributeValue(null, "Id")
                val target = p.getAttributeValue(null, "Target")
                if (id != null && target != null) map[id] = target
            }
            e = p.next()
        }
        return map
    }

    private fun parseSheet(bytes: ByteArray, shared: List<String>): List<List<String>> {
        val rows = ArrayList<List<String>>()
        val p = Xml.newPullParser()
        p.setInput(ByteArrayInputStream(bytes), null)

        var row: HashMap<Int, String>? = null
        var maxCol = -1
        var col = -1
        var type: String? = null
        var buf: StringBuilder? = null
        var capturing = false

        var e = p.eventType
        while (e != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
            when (e) {
                org.xmlpull.v1.XmlPullParser.START_TAG -> when (p.name) {
                    "row" -> { row = HashMap(); maxCol = -1 }
                    "c" -> {
                        col = colIndex(p.getAttributeValue(null, "r"))
                        type = p.getAttributeValue(null, "t")
                    }
                    "v" -> { buf = StringBuilder(); capturing = true }
                    "t" -> { buf = StringBuilder(); capturing = true }
                }
                org.xmlpull.v1.XmlPullParser.TEXT -> if (capturing) buf?.append(p.text)
                org.xmlpull.v1.XmlPullParser.END_TAG -> when (p.name) {
                    "v" -> {
                        capturing = false
                        val raw = buf?.toString() ?: ""
                        val value = if (type == "s") shared.getOrElse(raw.trim().toIntOrNull() ?: -1) { "" } else raw
                        if (col >= 0 && row != null) { row!![col] = value; if (col > maxCol) maxCol = col }
                        buf = null
                    }
                    "t" -> {
                        // Inline-string cell text (<is><t>). Shared-string <t> is a different file.
                        capturing = false
                        if (type == "inlineStr") {
                            val value = buf?.toString() ?: ""
                            if (col >= 0 && row != null) { row!![col] = value; if (col > maxCol) maxCol = col }
                        }
                        buf = null
                    }
                    "row" -> {
                        val r = row
                        if (r != null) {
                            val list = ArrayList<String>(maxCol + 1)
                            for (i in 0..maxCol) list.add(r[i] ?: "")
                            rows.add(list)
                        }
                        row = null
                    }
                }
            }
            e = p.next()
        }
        return rows
    }

    /** "B12" -> 1 (zero-based column). Returns -1 when absent. */
    private fun colIndex(ref: String?): Int {
        if (ref.isNullOrEmpty()) return -1
        var n = 0
        var seen = false
        for (ch in ref) {
            if (ch in 'A'..'Z') { n = n * 26 + (ch - 'A' + 1); seen = true }
            else if (ch in 'a'..'z') { n = n * 26 + (ch - 'a' + 1); seen = true }
            else break
        }
        return if (seen) n - 1 else -1
    }
}
