package net.tota.admin;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import javax.xml.parsers.DocumentBuilderFactory;

/**
 * Minimal real .xlsx writer/reader (OOXML) with no external libraries.
 * Sheets are lists of rows of strings; first row is the header.
 */
final class Xlsx {
    private Xlsx() {}

    static final class Sheet {
        String name;
        List<List<String>> rows = new ArrayList<>();
        boolean hidden;
        int hiddenFromColumn = -1; // 0-based column index from which columns are hidden
        Sheet(String name) { this.name = name; }
    }

    static String safeSheetName(String name, java.util.Set<String> used) {
        String s = name == null ? "Sheet" : name.replaceAll("[\\\\/?*\\[\\]:]", " ").trim();
        if (s.isEmpty()) s = "Sheet";
        if (s.length() > 31) s = s.substring(0, 31).trim();
        String base = s;
        int n = 2;
        while (used.contains(s.toLowerCase(java.util.Locale.ROOT))) {
            String suffix = " (" + n++ + ")";
            s = base.substring(0, Math.min(base.length(), 31 - suffix.length())) + suffix;
        }
        used.add(s.toLowerCase(java.util.Locale.ROOT));
        return s;
    }

    static byte[] write(List<Sheet> sheets) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
            StringBuilder contentTypes = new StringBuilder();
            contentTypes.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n")
                    .append("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">")
                    .append("<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>")
                    .append("<Default Extension=\"xml\" ContentType=\"application/xml\"/>")
                    .append("<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>")
                    .append("<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>");
            for (int i = 0; i < sheets.size(); i++) {
                contentTypes.append("<Override PartName=\"/xl/worksheets/sheet").append(i + 1)
                        .append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>");
            }
            contentTypes.append("</Types>");
            put(zip, "[Content_Types].xml", contentTypes.toString());
            put(zip, "_rels/.rels",
                    "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
                    + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                    + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/>"
                    + "</Relationships>");

            StringBuilder wb = new StringBuilder();
            wb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n")
              .append("<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" ")
              .append("xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">")
              .append("<workbookViews><workbookView rightToLeft=\"1\"/></workbookViews><sheets>");
            StringBuilder rels = new StringBuilder();
            rels.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n")
                .append("<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">");
            for (int i = 0; i < sheets.size(); i++) {
                Sheet sh = sheets.get(i);
                wb.append("<sheet name=\"").append(esc(sh.name)).append("\" sheetId=\"").append(i + 1)
                  .append("\" r:id=\"rId").append(i + 1).append("\"");
                if (sh.hidden) wb.append(" state=\"veryHidden\"");
                wb.append("/>");
                rels.append("<Relationship Id=\"rId").append(i + 1)
                    .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet")
                    .append(i + 1).append(".xml\"/>");
            }
            rels.append("<Relationship Id=\"rId").append(sheets.size() + 1)
                .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>")
                .append("</Relationships>");
            wb.append("</sheets></workbook>");
            put(zip, "xl/workbook.xml", wb.toString());
            put(zip, "xl/_rels/workbook.xml.rels", rels.toString());
            put(zip, "xl/styles.xml",
                    "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
                    + "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">"
                    + "<fonts count=\"2\"><font><sz val=\"11\"/><name val=\"Calibri\"/></font>"
                    + "<font><b/><sz val=\"11\"/><color rgb=\"FFFFFFFF\"/><name val=\"Calibri\"/></font></fonts>"
                    + "<fills count=\"3\"><fill><patternFill patternType=\"none\"/></fill>"
                    + "<fill><patternFill patternType=\"gray125\"/></fill>"
                    + "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FF0B3C8A\"/></patternFill></fill></fills>"
                    + "<borders count=\"1\"><border/></borders>"
                    + "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>"
                    + "<cellXfs count=\"2\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/>"
                    + "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"2\" borderId=\"0\" applyFont=\"1\" applyFill=\"1\"/></cellXfs>"
                    + "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles>"
                    + "</styleSheet>");

            for (int i = 0; i < sheets.size(); i++) {
                put(zip, "xl/worksheets/sheet" + (i + 1) + ".xml", sheetXml(sheets.get(i)));
            }
        }
        return out.toByteArray();
    }

    private static String sheetXml(Sheet sh) {
        int cols = 0;
        for (List<String> row : sh.rows) cols = Math.max(cols, row.size());
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n")
          .append("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">")
          .append("<sheetViews><sheetView workbookViewId=\"0\" rightToLeft=\"1\">")
          .append("<pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/>")
          .append("</sheetView></sheetViews>");
        if (cols > 0) {
            sb.append("<cols>");
            for (int c = 0; c < cols; c++) {
                boolean hidden = sh.hiddenFromColumn >= 0 && c >= sh.hiddenFromColumn;
                sb.append("<col min=\"").append(c + 1).append("\" max=\"").append(c + 1)
                  .append("\" width=\"").append(c == 0 ? 26 : 20).append("\" customWidth=\"1\"");
                if (hidden) sb.append(" hidden=\"1\"");
                sb.append("/>");
            }
            sb.append("</cols>");
        }
        sb.append("<sheetData>");
        for (int r = 0; r < sh.rows.size(); r++) {
            List<String> row = sh.rows.get(r);
            sb.append("<row r=\"").append(r + 1).append("\">");
            for (int c = 0; c < row.size(); c++) {
                String v = row.get(c) == null ? "" : row.get(c);
                if (v.isEmpty()) continue;
                sb.append("<c r=\"").append(colName(c)).append(r + 1).append("\" t=\"inlineStr\"");
                if (r == 0) sb.append(" s=\"1\"");
                sb.append("><is><t xml:space=\"preserve\">").append(esc(v)).append("</t></is></c>");
            }
            sb.append("</row>");
        }
        sb.append("</sheetData>");
        if (cols > 0 && sh.rows.size() > 1) {
            sb.append("<autoFilter ref=\"A1:").append(colName(cols - 1)).append(sh.rows.size()).append("\"/>");
        }
        sb.append("</worksheet>");
        return sb.toString();
    }

    private static String colName(int c) {
        StringBuilder sb = new StringBuilder();
        int n = c + 1;
        while (n > 0) {
            int rem = (n - 1) % 26;
            sb.insert(0, (char) ('A' + rem));
            n = (n - 1) / 26;
        }
        return sb.toString();
    }

    private static int colIndex(String ref) {
        int idx = 0;
        for (int i = 0; i < ref.length(); i++) {
            char ch = ref.charAt(i);
            if (ch >= 'A' && ch <= 'Z') idx = idx * 26 + (ch - 'A' + 1);
            else break;
        }
        return idx - 1;
    }

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&apos;");
    }

    private static void put(ZipOutputStream zip, String name, String content) throws Exception {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    // ---------- Reading (for restore from an exported Excel backup) ----------

    static boolean isXlsx(byte[] raw) {
        return raw != null && raw.length > 4 && raw[0] == 'P' && raw[1] == 'K';
    }

    static List<Sheet> read(byte[] raw) throws Exception {
        Map<String, byte[]> entries = new HashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(raw), StandardCharsets.UTF_8)) {
            ZipEntry e;
            byte[] buf = new byte[8192];
            while ((e = zip.getNextEntry()) != null) {
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                int n;
                while ((n = zip.read(buf)) > 0) bos.write(buf, 0, n);
                entries.put(e.getName(), bos.toByteArray());
            }
        }
        List<String> shared = new ArrayList<>();
        if (entries.containsKey("xl/sharedStrings.xml")) {
            Document doc = parse(entries.get("xl/sharedStrings.xml"));
            NodeList sis = doc.getElementsByTagName("si");
            for (int i = 0; i < sis.getLength(); i++) shared.add(textOf((Element) sis.item(i), "t"));
        }
        Map<String, String> relTargets = new HashMap<>();
        if (entries.containsKey("xl/_rels/workbook.xml.rels")) {
            Document doc = parse(entries.get("xl/_rels/workbook.xml.rels"));
            NodeList rels = doc.getElementsByTagName("Relationship");
            for (int i = 0; i < rels.getLength(); i++) {
                Element el = (Element) rels.item(i);
                relTargets.put(el.getAttribute("Id"), el.getAttribute("Target"));
            }
        }
        List<Sheet> out = new ArrayList<>();
        Document wb = parse(entries.get("xl/workbook.xml"));
        NodeList sheetEls = wb.getElementsByTagName("sheet");
        for (int i = 0; i < sheetEls.getLength(); i++) {
            Element el = (Element) sheetEls.item(i);
            Sheet sh = new Sheet(el.getAttribute("name"));
            String state = el.getAttribute("state");
            sh.hidden = state.contains("hidden") || state.contains("Hidden");
            String rid = el.getAttribute("r:id");
            String target = relTargets.get(rid);
            String path = target == null ? "xl/worksheets/sheet" + (i + 1) + ".xml"
                    : (target.startsWith("/") ? target.substring(1) : "xl/" + target);
            byte[] xml = entries.get(path);
            if (xml != null) sh.rows = readRows(xml, shared);
            out.add(sh);
        }
        return out;
    }

    private static List<List<String>> readRows(byte[] xml, List<String> shared) throws Exception {
        List<List<String>> rows = new ArrayList<>();
        Document doc = parse(xml);
        NodeList rowEls = doc.getElementsByTagName("row");
        for (int i = 0; i < rowEls.getLength(); i++) {
            Element rowEl = (Element) rowEls.item(i);
            Map<Integer, String> cells = new LinkedHashMap<>();
            int max = -1;
            NodeList cellEls = rowEl.getElementsByTagName("c");
            for (int j = 0; j < cellEls.getLength(); j++) {
                Element c = (Element) cellEls.item(j);
                int idx = colIndex(c.getAttribute("r"));
                if (idx < 0) idx = j;
                String type = c.getAttribute("t");
                String value;
                if ("inlineStr".equals(type)) {
                    value = textOf(c, "t");
                } else if ("s".equals(type)) {
                    String v = textOf(c, "v").trim();
                    int si = v.isEmpty() ? -1 : (int) Double.parseDouble(v);
                    value = si >= 0 && si < shared.size() ? shared.get(si) : "";
                } else {
                    value = textOf(c, "v");
                    if (value.endsWith(".0") && value.matches("-?\\d+\\.0")) {
                        value = value.substring(0, value.length() - 2);
                    }
                }
                cells.put(idx, value);
                if (idx > max) max = idx;
            }
            List<String> row = new ArrayList<>();
            for (int k = 0; k <= max; k++) row.add(cells.containsKey(k) ? cells.get(k) : "");
            rows.add(row);
        }
        return rows;
    }

    private static String textOf(Element parent, String tag) {
        NodeList nodes = parent.getElementsByTagName(tag);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < nodes.getLength(); i++) sb.append(nodes.item(i).getTextContent());
        return sb.toString();
    }

    private static Document parse(byte[] xml) throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(false);
        try { f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true); }
        catch (Exception ignored) {}
        return f.newDocumentBuilder().parse(new ByteArrayInputStream(xml));
    }
}
