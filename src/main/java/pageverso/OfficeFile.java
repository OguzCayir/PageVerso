package pageverso;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.SAXException;

/**
 * Word, PowerPoint and Excel files are zips full of XML. I read the XML myself instead of using Apache POI
 * because the hidden parts are exactly what a library tidies away.
 */
public class OfficeFile {

    static final int MAX_ENTRIES = 10_000;
    static final long MAX_PART = 40L * 1024 * 1024;
    static final long MAX_TOTAL = 250L * 1024 * 1024;

    private final Map<String, byte[]> parts = new LinkedHashMap<>();
    /** names of everything in the zip, also the parts I don't keep (images) */
    public final List<String> names = new ArrayList<>();
    public final ScanResult result;

    public OfficeFile(byte[] data, ScanResult result) throws IOException {
        this.result = result;
        long total = 0;
        int count = 0;
        byte[] buf = new byte[65536];
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(data))) {
            ZipEntry e;
            while ((e = zip.getNextEntry()) != null) {
                if (++count > MAX_ENTRIES) throw new IOException("Too many files inside, might be a zip bomb");
                String name = e.getName().replace('\\', '/');
                boolean keep = name.endsWith(".xml") || name.endsWith(".rels") || name.endsWith(".vml");
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                long size = 0;
                int n;
                while ((n = zip.read(buf)) > 0) {
                    size += n;
                    total += n;
                    if (total > MAX_TOTAL || (keep && size > MAX_PART))
                        throw new IOException("Unpacks to too much data, might be a zip bomb");
                    if (keep) out.write(buf, 0, n);
                }
                if (names.contains(name)) {
                    result.add(new Finding(Finding.Severity.MEDIUM, "Same file twice inside the document", name, "",
                            "Two parts have the same name, so programs might not agree on which one to read.",
                            "Very rare, a broken program made it."));
                    continue;
                }
                names.add(name);
                if (keep) parts.put(name, out.toByteArray());
            }
        }
    }

    public boolean has(String name) {
        return parts.containsKey(name);
    }

    public List<String> partNames(String regex) {
        List<String> out = new ArrayList<>();
        for (String n : parts.keySet()) if (n.matches(regex)) out.add(n);
        return out;
    }

    /** null if it isn't there or can't be read. */
    public Element xml(String name) {
        byte[] b = parts.get(name);
        if (b == null) return null;
        try {
            return parse(b).getDocumentElement();
        } catch (IOException | SAXException | ParserConfigurationException e) {
            String note = name + " couldn't be read";
            if (!result.notChecked.contains(note)) result.notChecked.add(note);
            return null;
        }
    }

    static Document parse(byte[] b) throws IOException, SAXException, ParserConfigurationException {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        // no DTDs means no external entities and no entity bombs
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        f.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        f.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        f.setXIncludeAware(false);
        f.setExpandEntityReferences(false);
        DocumentBuilder db = f.newDocumentBuilder();
        db.setErrorHandler(null);
        try (InputStream in = new ByteArrayInputStream(b)) {
            return db.parse(in);
        }
    }

    public record Rel(String type, String target, boolean external) { }

    /** Relationships of a part, by id. Targets come back as full names inside the zip. */
    public Map<String, Rel> rels(String part) {
        Map<String, Rel> out = new LinkedHashMap<>();
        int slash = part.lastIndexOf('/');
        String dir = slash < 0 ? "" : part.substring(0, slash + 1);
        Element root = xml(dir + "_rels/" + part.substring(slash + 1) + ".rels");
        if (root == null) return out;
        for (Element r : kids(root, "Relationship")) {
            boolean ext = r.getAttribute("TargetMode").equals("External");
            String t = r.getAttribute("Target");
            String type = r.getAttribute("Type");
            out.put(r.getAttribute("Id"), new Rel(type.substring(type.lastIndexOf('/') + 1), ext ? t : resolve(dir, t), ext));
        }
        return out;
    }

    private static String resolve(String dir, String t) {
        if (t.startsWith("/")) return t.substring(1);
        List<String> bits = new ArrayList<>();
        for (String s : (dir + t).split("/")) {
            if (s.equals("..")) {
                if (!bits.isEmpty()) bits.remove(bits.size() - 1);
            } else if (!s.equals(".") && !s.isEmpty()) bits.add(s);
        }
        return String.join("/", bits);
    }

    /** The main part, found the same way Office does it. */
    public String mainPart() {
        for (Rel r : rels("").values()) if (r.type.equals("officeDocument") && !r.external) return r.target;
        return null;
    }

    /** Things every Office format can have. */
    public void checkCommon() {
        for (String name : partNames("docProps/.*\\.xml")) {
            Element root = xml(name);
            if (root == null) continue;
            for (Element e : all(root)) {
                String v = ownText(e);
                if (!v.isBlank()) outsideText(v, "Properties: " + e.getLocalName());
            }
        }
        for (String name : partNames("customXml/item\\d+\\.xml")) {
            Element root = xml(name);
            if (root != null) outsideText(root.getTextContent(), "Custom XML");
        }
        boolean macros = false, embedded = false;
        for (String n : names) {
            if (n.endsWith("vbaProject.bin")) macros = true;
            if (n.contains("/embeddings/")) embedded = true;
        }
        if (macros) result.add(new Finding(Finding.Severity.MEDIUM, "Contains macros", "Document", "",
                "Macros are programs that can run when you open the file. PageVerso never runs them.",
                "Some spreadsheets and templates need them."));
        if (embedded) result.add(new Finding(Finding.Severity.LOW, "Has embedded files", "Document", "",
                "Other files are stored inside this one and weren't checked.", "Charts usually have a small workbook inside."));
        for (String n : partNames(".*\\.rels")) {
            Element root = xml(n);
            if (root == null) continue;
            for (Element r : kids(root, "Relationship")) {
                if (!r.getAttribute("TargetMode").equals("External")) continue;
                String type = r.getAttribute("Type");
                type = type.substring(type.lastIndexOf('/') + 1);
                if (type.equals("hyperlink")) continue;
                boolean bad = type.matches("attachedTemplate|oleObject|frame|subDocument|externalLinkPath");
                String t = r.getAttribute("Target");
                // a template path on someone's own disk is normal, but it can have their name in it so leave it out
                boolean local = !t.matches("(?i)(https?|ftp|\\\\\\\\|file:/+[^/:]+\\.).*");
                result.add(new Finding(bad && !local ? Finding.Severity.MEDIUM : Finding.Severity.INFO,
                        "Links to something outside the file", "Document", local ? "" : PdfScanner.shorten(t, 200),
                        "A " + type + " is loaded from somewhere else when the file is opened. PageVerso doesn't load it.",
                        "Company templates and linked pictures."));
            }
        }
    }

    /** Text a person normally doesn't see but isn't strange to have, so only instructions are reported. */
    public void outsideText(String v, String place) {
        Finding f = new Finding(Finding.Severity.INFO, "Instruction outside the main text", place, PdfScanner.shorten(v, 1000),
                "This isn't shown on the page but programs can read it.", "A document about AI.");
        if (f.aimedAtAi()) result.add(f);
        result.findings.addAll(UnicodeCheck.check(v, place));
    }

    public void visibleInstructions(ScanResult.Section s) {
        String t = s.visibleText();
        if (InstructionCheck.check(t).isEmpty()) return;
        result.add(new Finding(Finding.Severity.LOW, "Visible text that talks to an AI", s.name, InstructionFinder.excerpt(t),
                "You can see this one, but an AI might still follow it.", "Documents about AI often quote text like this.", false));
    }

    // ---- small XML helpers, by local name so renaming the prefixes doesn't hide anything ----

    public static List<Element> kids(Element e, String name) {
        List<Element> out = new ArrayList<>();
        if (e == null) return out;
        for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling())
            if (n instanceof Element k && (name == null || name.equals(k.getLocalName()))) out.add(k);
        return out;
    }

    public static Element kid(Element e, String... path) {
        for (String p : path) {
            if (e == null) return null;
            Element found = null;
            for (Node n = e.getFirstChild(); n != null && found == null; n = n.getNextSibling())
                if (n instanceof Element k && p.equals(k.getLocalName())) found = k;
            e = found;
        }
        return e;
    }

    public static List<Element> all(Element e) {
        List<Element> out = new ArrayList<>();
        if (e == null) return out;
        java.util.ArrayDeque<Element> todo = new java.util.ArrayDeque<>();
        todo.push(e);
        while (!todo.isEmpty()) {
            Element x = todo.pop();
            out.add(x);
            List<Element> k = kids(x, null);
            for (int i = k.size() - 1; i >= 0; i--) todo.push(k.get(i));
        }
        return out;
    }

    public static List<Element> all(Element e, String name) {
        List<Element> out = new ArrayList<>();
        for (Element x : all(e)) if (name.equals(x.getLocalName())) out.add(x);
        return out;
    }

    /** Attribute by local name, "" if missing. */
    public static String attr(Element e, String name) {
        if (e == null) return "";
        if (e.hasAttribute(name)) return e.getAttribute(name);
        var m = e.getAttributes();
        for (int i = 0; i < m.getLength(); i++)
            if (name.equals(m.item(i).getLocalName())) return m.item(i).getNodeValue();
        return "";
    }

    public static double num(String s, double def) {
        try {
            return s.isEmpty() ? def : Double.parseDouble(s);
        } catch (NumberFormatException e) {
            return def;
        }
    }

    /** Word and Excel switches: there without a value means on. */
    public static boolean on(Element e) {
        if (e == null) return false;
        String v = attr(e, "val");
        return !(v.equals("0") || v.equals("false") || v.equals("off"));
    }

    static String ownText(Element e) {
        StringBuilder sb = new StringBuilder();
        for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling())
            if (n.getNodeType() == Node.TEXT_NODE || n.getNodeType() == Node.CDATA_SECTION_NODE) sb.append(n.getNodeValue());
        return sb.toString();
    }

    /** Theme colours by name, like accent1 or dk1. */
    public Map<String, Integer> theme(String part) {
        Map<String, Integer> out = new LinkedHashMap<>();
        Element scheme = kid(xml(part), "themeElements", "clrScheme");
        for (Element c : kids(scheme, null)) {
            List<Element> v = kids(c, null);
            if (v.isEmpty()) continue;
            String hex = v.get(0).getLocalName().equals("sysClr") ? attr(v.get(0), "lastClr") : attr(v.get(0), "val");
            out.put(c.getLocalName(), Colours.parse(hex));
        }
        return out;
    }
}
