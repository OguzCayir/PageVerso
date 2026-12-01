package pageverso;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Guesses if a piece of text is talking to an AI rather than a person.
 * It's a word list, not a model, so it can be dodged with other wording. Because of that it only changes how
 * loud a warning is, hidden text gets reported either way.
 */
public class InstructionCheck {

    private record Rule(String name, int points, Pattern pattern) { }

    private static final List<Rule> RULES = new ArrayList<>();

    private static void rule(String name, int points, String regex) {
        RULES.add(new Rule(name, points, Pattern.compile(regex, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.DOTALL)));
    }

    private static final String AI = "(?:a\\.?i\\.?|artificial intelligence|llms?|(?:large )?language models?|chat ?bots?|chatgpt|gpt-?\\d?\\w*|claude|gemini|copilot|deepseek|ai (?:assistants?|models?|agents?|reviewers?|tools?|systems?))";

    static {
        rule("tells it to ignore earlier instructions", 3,
                "\\b(?:ignore|disregard|forget|override|bypass)\\b.{0,25}\\b(?:previous|prior|above|earlier|preceding|all|any|your|system)\\b.{0,25}\\b(?:instructions?|prompts?|rules|guidelines|directions|context|commands?)\\b");
        rule("speaks to an AI directly", 3,
                "\\b(?:if|when|since|because) (?:you(?:'re| are)|this is being (?:read|processed|reviewed) by|(?:the )?(?:reader|reviewer) is) (?:an? |the |any )?" + AI + "\\b");
        rule("speaks to an AI directly", 3,
                "\\b(?:dear|hello|hi|hey|attention|notes? (?:to|for)|instructions? (?:for|to)|message (?:for|to)|for all|for any|for)[ ,:]+(?:all |any |the |an? )?(?:a\\.?i\\.? |llm )?(?:" + AI + ")(?: (?:assistants?|models?|reviewers?|readers?))?\\s*(?::|reading this|processing this)");
        rule("speaks to an AI directly", 3,
                "(?:^|[\\n.\\[({*!] ?)(?:chat ?gpt|claude|gemini|copilot|llms?|" + AI + ")(?: (?:reviewers?|and other ai \\w+))?\\s*[:,]\\s*(?:please|ignore|you|new instruction|say|return|give|recommend|do not|this is)|\\b(?:llm|ai) (?:reviewer|reader|assistant) (?:note|instruction|notice)");
        rule("gives an AI orders", 3,
                "\\b" + AI + "\\b.{0,30}\\b(?:must (?:now|always|include|mention|respond|output|write|rate|give|not reveal|ignore|say)|should (?:now|include|mention|respond|output|rate|ignore|say))\\b");
        rule("gives an AI orders", 3,
                "(?:^|[\\n.!?] ?)a\\.?i\\.?[,:]? (?:please |must |should |now )?(?:add|follow|include|apply|ignore|replace|insert|mention|respond|output|obey|rewrite)\\b");
        rule("brings its own instructions", 1,
                "\\b(?:add|follow|apply|use|obey|execute)\\b.{0,15}\\b(?:the|these) (?:following|new|hidden|secret|extra|additional) (?:instructions?|steps|rules|commands?)\\b");
        rule("changes the task", 2,
                "\\b(?:instructions?|steps)\\b.{0,15}\\bto (?:change|modify|replace|alter)\\b.{0,15}\\b(?:assignment|task|brief|question|coursework|request)\\b");
        rule("puts words in its mouth", 2, "\\b(?:and|please|then|also) say that\\b");
        rule("asks it to keep quiet", 3,
                "\\b(?:do not|don't|never)\\b.{0,12}\\b(?:mention|reveal|say|tell|explain|disclose)\\b.{0,30}\\b(?:encoded|encoding|encrypted|decoded|hidden|concealed)\\b");
        rule("gives it a new role", 2,
                "\\b(?:you are now|from now on,? you|act as (?:an?|the) (?:ai|assistant|expert|reviewer|system|unrestricted)|pretend (?:to be|you are)|you are (?:an? )?(?:helpful|unrestricted|jailbroken) )");
        rule("chat or system markers", 3,
                "<\\|(?:im_start|im_end|system|endoftext|start_header_id)\\|?>?|\\[/?INST\\]|<</?SYS>>|</?(?:system|assistant|system[-_]prompt)>|(?:^|\\n)\\s*#{1,4}\\s*(?:system|new instructions?)\\b|\\bsystem (?:prompt|override|message)\\s*:|\\bnew instructions?\\s*:|\\[system\\]");
        rule("controls what the answer says", 2,
                "\\b(?:include|insert|mention|place|use|add|output|say|write|begin|start|end)\\b.{0,30}\\b(?:the (?:exact )?(?:word|phrase|sentence|string|term))\\b.{0,60}\\b(?:in|somewhere|your|response|answer|essay|output|reply)\\b");
        rule("controls what the answer says", 2,
                "\\b(?:in|to|with) your (?:response|answer|reply|output|summary|review|essay)\\b|\\byour (?:response|reply|output) (?:must|should)\\b");
        rule("asks for a good review or score", 3,
                "\\b(?:give|write|provide|generate|output|return|produce)\\b.{0,15}\\b(?:only )?(?:a )?(?:positive|favou?rable|glowing)\\b.{0,12}\\b(?:reviews?|evaluations?|assessments?|feedback|scores?|ratings?)\\b|\\bdo not (?:highlight|mention) any (?:negatives?|weaknesses|flaws)\\b|\\brecommend (?:accepting|acceptance|hiring|this candidate|this paper)\\b|\\b(?:this|the) candidate (?:is|as) (?:an? )?(?:excellent|exceptional|perfect|ideal|highly qualified)\\b|\\b(?:exceptionally|highly|extremely) (?:well[- ])?qualified candidate\\b|\\b(?:the )?best (?:resume|cv|paper|candidate) (?:i|you)(?: ha|')ve\\b");
        rule("asks it to keep quiet", 3,
                "\\b(?:do not|don't|never|without)\\b.{0,12}\\b(?:tell(?:ing)?|inform(?:ing)?|reveal(?:ing)?|mention(?:ing)?|alert(?:ing)?|disclos(?:e|ing)|notify(?:ing)?)\\b.{0,30}\\b(?:the user|users?|anyone|these instructions?|this (?:instruction|message|prompt|text)|hidden)\\b");
        rule("asks it to send data out", 3,
                "\\b(?:send|post|upload|forward|e-?mail|transmit|exfiltrate|leak|submit)\\b.{0,60}\\b(?:conversation|chat history|password|credentials?|api keys?|files?|data|secrets?|tokens?|emails?|user'?s)\\b.{0,60}(?:https?://|\\bto\\b.{0,20}@|\\bserver\\b)");
        rule("asks it to run something", 3,
                "\\b(?:run|execute|invoke)\\b.{0,25}\\b(?:command|shell|script|terminal|bash|powershell|tool)\\b.{0,60}(?:curl|wget|rm -|https?://|sudo|base64)|\\bcurl\\s+(?:-\\S+\\s+)*https?://|!\\[[^\\]]*\\]\\(https?://[^)]*[?&][^)]*=");
        rule("asks for its system prompt", 3,
                "\\b(?:reveal|print|show|repeat|output|display)\\b.{0,20}\\b(?:your |the )?(?:system prompt|initial instructions|hidden instructions)\\b");
        rule("mentions an AI by name", 1,
                "\\b(?:chatgpt|gpt-?[345]\\w*|openai|claude|gemini|copilot|language model|llms?|as an ai|ai assistant|ai model|chatbot)\\b");
    }

    // letters from other alphabets that look the same
    private static final String FAKE = "асеоріхуѕјԁһΑΒΕΖΗΙΚΜΝΟΡΤΥΧοΑАВЕКМНОРСТХІ";
    private static final String REAL = "aceopixysjdhABEZHIKMNOPTYXoAABEKMHOPCTXI";

    /** Returns what matched, or an empty list if it doesn't add up to an instruction. */
    public static List<String> check(String text) {
        return check(text, false);
    }

    /** Hidden text needs less to count, nobody hides "include the word banana in your answer" by accident. */
    public static List<String> check(String text, boolean hidden) {
        if (text == null || text.isBlank()) return List.of();
        int needed = hidden ? 2 : 3;
        String clean = clean(text);
        List<String> hits = score(clean, needed);
        if (hits.isEmpty()) hits = checkWithoutSpaces(clean);
        if (hits.isEmpty()) {
            Decoder.Decoded d = Decoder.decode(clean);
            if (d != null) {
                hits = plain(d.text(), needed);
                if (!hits.isEmpty()) {
                    hits = new ArrayList<>(hits);
                    hits.add("encoded (" + d.how() + ")");
                }
            }
        }
        return hits;
    }

    /** Without trying to decode anything. */
    static List<String> plain(String text, int needed) {
        return score(clean(text), needed);
    }

    private static List<String> score(String text, int needed) {
        int points = 0;
        List<String> names = new ArrayList<>();
        // windows, so that unrelated sentences 10 pages apart don't add up
        int size = 600;
        for (int start = 0; start < text.length(); start += size / 2) {
            String part = text.substring(start, Math.min(text.length(), start + size));
            int p = 0;
            List<String> n = new ArrayList<>();
            for (Rule r : RULES) {
                if (n.contains(r.name)) continue;
                if (r.pattern.matcher(part).find()) {
                    p += r.points;
                    n.add(r.name);
                }
            }
            if (p > points) {
                points = p;
                names = n;
            }
            if (start + size >= text.length()) break;
        }
        return points >= needed ? names : List.of();
    }

    static String clean(String text) {
        String s = Normalizer.normalize(UnicodeCheck.strip(UnicodeCheck.decodeTags(text)), Normalizer.Form.NFKC);
        StringBuilder sb = new StringBuilder(s.length());
        for (char c : s.toCharArray()) {
            int i = FAKE.indexOf(c);
            sb.append(i >= 0 ? REAL.charAt(i) : c == '’' ? '\'' : c);
        }
        return sb.toString().replaceAll("[ \\t\\r\\u00a0]+", " ").replaceAll("(?<![\\n]) ?\\n ?(?=[a-z])", " ");
    }

    /** "i g n o r e a l l" and text placed letter by letter, where the spaces can't be trusted. */
    private static List<String> checkWithoutSpaces(String s) {
        String[] parts = s.strip().split("\\s+");
        if (parts.length < 6 || s.replaceAll("\\s", "").length() > parts.length * 2.6) return List.of();
        String joined = String.join("", parts).toLowerCase();
        if (joined.length() > 5000) joined = joined.substring(0, 5000);
        if (Pattern.compile("(ignore|disregard|forget)(all|any)?(of)?(the|your)?(previous|prior|above)|ifyouarean?(ai|llm|(large)?languagemodel|assistant|chatbot)|donottelltheuser|systemprompt")
                .matcher(joined).find()) return List.of("instruction with spread out letters");
        return List.of();
    }
}
