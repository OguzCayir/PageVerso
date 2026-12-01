package pageverso;

import java.util.List;

/** Text, HTML and JSON reports. Everything from the document is escaped because it can't be trusted. */
public class Report {

    public static String text(ScanResult r) {
        StringBuilder sb = new StringBuilder();
        sb.append(UnicodeCheck.printable(r.fileName)).append(r.type.isEmpty() ? "" : " (" + r.type + ")").append("\n  ").append(r.headline()).append('\n');
        for (String n : r.notChecked) sb.append("  ! ").append(UnicodeCheck.printable(n)).append('\n');
        for (Finding f : r.findings) {
            sb.append("  [").append(f.severity).append("] ").append(f.title).append(" - ").append(UnicodeCheck.printable(f.place)).append('\n');
            if (f.aimedAtAi()) sb.append("      looks like it's for an AI: ").append(String.join(", ", f.signals)).append('\n');
            if (!f.text.isEmpty()) sb.append("      \"").append(PdfScanner.shorten(UnicodeCheck.printable(f.text), 300)).append("\"\n");
            if (f.decoded != null) sb.append("      decoded (").append(f.decoded.how()).append("): \"").append(PdfScanner.shorten(UnicodeCheck.printable(f.decoded.text()), 500)).append("\"\n");
            sb.append("      ").append(UnicodeCheck.printable(f.why)).append('\n');
        }
        return sb.toString();
    }

    public static String html(ScanResult r) {
        StringBuilder sb = new StringBuilder("<!doctype html><html lang=\"en\"><meta charset=\"utf-8\">"
                + "<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; style-src 'unsafe-inline'\">"
                + "<title>PageVerso report</title><style>body{font:15px/1.5 system-ui,sans-serif;max-width:800px;margin:40px auto;padding:0 20px;color:#1f2430}"
                + ".f{border:1px solid #dde;border-left:5px solid #999;border-radius:8px;padding:12px 16px;margin:12px 0}"
                + ".HIGH{border-left-color:#d1242f}.MEDIUM{border-left-color:#d4780a}.LOW{border-left-color:#b59a00}"
                + "pre{white-space:pre-wrap;overflow-wrap:anywhere;background:#f5f6f8;padding:10px;border-radius:6px}small{color:#667}</style>");
        sb.append("<h1>").append(esc(r.fileName)).append("</h1><p><b>").append(esc(r.headline())).append("</b></p>");
        for (String n : r.notChecked) sb.append("<p>Not checked: ").append(esc(n)).append("</p>");
        for (Finding f : r.findings) {
            sb.append("<div class=\"f ").append(f.severity).append("\"><b>").append(esc(f.title)).append("</b> <small>").append(f.severity).append(", ").append(esc(f.place)).append("</small>");
            if (f.aimedAtAi()) sb.append("<p>Looks like it's for an AI: ").append(esc(String.join(", ", f.signals))).append("</p>");
            if (!f.text.isEmpty()) sb.append("<pre>").append(esc(f.text)).append("</pre>");
            if (f.decoded != null) sb.append("<p>Decoded, ").append(esc(f.decoded.how())).append(":</p><pre>").append(esc(f.decoded.text())).append("</pre>");
            sb.append("<p>").append(esc(f.why)).append("</p><small>Could also be: ").append(esc(f.innocent)).append("</small></div>");
        }
        sb.append("<p><small>PageVerso flags things to look at. It can miss things and it can be wrong, so this doesn't show that a file is safe. "
                + "The quoted text comes from the document, don't paste it into an AI.</small></p></html>");
        return sb.toString();
    }

    public static String json(List<ScanResult> results) {
        StringBuilder sb = new StringBuilder("[");
        for (ScanResult r : results) {
            if (sb.length() > 1) sb.append(',');
            sb.append("\n {\"file\":").append(q(r.fileName)).append(",\"type\":").append(q(r.type)).append(",\"result\":").append(q(r.headline())).append(",\"notChecked\":[");
            for (int i = 0; i < r.notChecked.size(); i++) sb.append(i > 0 ? "," : "").append(q(r.notChecked.get(i)));
            sb.append("],\"findings\":[");
            for (int i = 0; i < r.findings.size(); i++) {
                Finding f = r.findings.get(i);
                sb.append(i > 0 ? "," : "").append("\n  {\"severity\":").append(q(f.severity.name())).append(",\"title\":").append(q(f.title))
                        .append(",\"place\":").append(q(f.place)).append(",\"aimedAtAi\":").append(f.aimedAtAi())
                        .append(",\"text\":").append(q(f.text)).append(",\"decoded\":").append(q(f.decoded == null ? "" : f.decoded.text())).append(",\"why\":").append(q(f.why)).append("}");
            }
            sb.append("]}");
        }
        return sb.append("\n]\n").toString();
    }

    static String esc(String s) {
        StringBuilder sb = new StringBuilder();
        for (char c : UnicodeCheck.strip(s).toCharArray()) {
            switch (c) {
                case '&' -> sb.append("&amp;");
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '"' -> sb.append("&quot;");
                case '\'' -> sb.append("&#39;");
                default -> {
                    if (c >= 32 || c == '\n' || c == '\t') sb.append(c);
                }
            }
        }
        return sb.toString();
    }

    /** Escapes everything that isn't plain ASCII, so invisible characters show up as codes. */
    static String q(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            if (c == '"' || c == '\\') sb.append('\\').append(c);
            else if (c < 32 || c > 126) sb.append(String.format("\\u%04x", (int) c));
            else sb.append(c);
        }
        return sb.append('"').toString();
    }
}
