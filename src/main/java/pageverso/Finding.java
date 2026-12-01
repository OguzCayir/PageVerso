package pageverso;

import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.List;

/** One suspicious thing in a document. */
public class Finding {

    public enum Severity { INFO, LOW, MEDIUM, HIGH }

    public Severity severity;
    public final String title;
    public final String place;
    public final String text;
    public final String why;
    /** the boring explanation, because most hidden text isn't an attack */
    public final String innocent;
    /** page index for PDFs, -1 otherwise */
    public int page = -1;
    /** where it is on the page, as 0..1 fractions so any zoom works */
    public final List<Rectangle2D.Double> boxes = new ArrayList<>();
    /** what InstructionCheck matched, empty if it doesn't talk to an AI */
    public final List<String> signals;

    /** what it says if it was encoded, otherwise null */
    public final Decoder.Decoded decoded;

    public Finding(Severity severity, String title, String place, String text, String why, String innocent) {
        this(severity, title, place, text, why, innocent, true);
    }

    /** hidden is false when a person can, or might be able to, see the text. */
    public Finding(Severity severity, String title, String place, String text, String why, String innocent,
                   boolean hidden) {
        this.title = title;
        this.place = place;
        this.text = text == null ? "" : text.strip();
        this.why = why;
        this.innocent = innocent;
        this.signals = InstructionCheck.check(this.text, hidden);
        this.decoded = Decoder.decode(InstructionCheck.clean(this.text));
        // hidden and encoded isn't an accident even if the words are harmless
        if (hidden && decoded != null && severity.compareTo(Severity.MEDIUM) < 0) severity = Severity.MEDIUM;
        // hidden AND aimed at an AI is the case that matters most
        this.severity = hidden && aimedAtAi() ? Severity.HIGH : severity;
    }

    public boolean aimedAtAi() {
        return !signals.isEmpty();
    }
}
