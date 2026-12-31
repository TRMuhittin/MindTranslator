package translator;

import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.CRC32;

/**
 * Open translation-identification protocol shared with other translation mods.
 *
 * The current (2.6) marker is a suffix at the very end of the message:
 * {@code original[gray] (translation)[] [#XYYZZZ].[#WWWWWWWW].}
 * where {@code X} is the provider id (0 = MindTranslator), {@code YY} the
 * target language index (TranslatorPlugin.LANGS order), {@code ZZZ} the
 * character offset from the start of the message to the {@code [gray]}
 * translation part (i.e. the original text length) and {@code WWWWWWWW} a
 * 32-bit CRC32 of the cleaned original text (UTF-8). The leading {@code #}
 * makes both blocks Mindustry color tags (6-digit RGB and 8-digit RGBA), so
 * they are hidden in chat and stripped from logs; readers still accept them
 * without {@code #}.
 *
 * A reader seeing a marker whose language differs from its own target discards
 * the foreign translation and re-translates the original; a matching language
 * means no re-translation. The old 2.5.x middle marker
 * {@code [#XXYYZZ][gray] (translation)[]} is still parsed read-only for
 * compatibility (its 8-bit FNV-1a checksum and provider/mod id are legacy).
 */
public class TranslationMarker{

    /** Provider id used by this mod in the suffix marker. */
    public static final int PROVIDER_ID = 0;

    /** Current suffix marker; both blocks are written with a '#', which is optional when reading older output. */
    private static final Pattern MARKED = Pattern.compile("(?s)^(.*?)\\s*\\[#?([0-9A-Fa-f]{6})\\]\\.\\[#?([0-9A-Fa-f]{8})\\]\\.$");
    /** Translation portion between the original and the suffix marker. */
    private static final Pattern TRANSLATION_PART = Pattern.compile("^\\[gray\\] \\((.*)\\)\\[\\]$");
    /** Legacy 2.5.x middle marker, read-only. */
    private static final Pattern LEGACY_MARKED = Pattern.compile("^(.*?)\\[#([0-9A-Fa-f]{6})\\]\\[gray\\] \\((.*?)\\)\\[\\]$");
    /** Legacy optional TR→EN tag prefix inside the original portion. */
    private static final Pattern TAG_PREFIX = Pattern.compile("^(\\[[^\\]]*\\])?[A-Za-z]{2,4}\\[\\]\u2192\\[[A-Za-z]{2,4}\\[\\] ?");

    public static class Parsed{
        public final String original;
        public final String translation;
        public final int provider;
        public final int langIndex;

        public Parsed(String original, String translation, int provider, int langIndex){
            this.original = original;
            this.translation = translation;
            this.provider = provider;
            this.langIndex = langIndex;
        }
    }

    /**
     * Builds the gray translation followed by the suffix marker:
     * {@code [gray] (translation)[] [#XYYZZZ].[#WWWWWWWW].}
     */
    public static String wrap(String original, String translation, int langIndex){
        String translated = "[gray] (" + translation + ")[]";
        if(original == null || original.length() > 0xFFF){
            return translated;
        }
        String head = String.format("%01X%02X%03X", PROVIDER_ID, langIndex & 0xFF, original.length());
        String sum = String.format("%08X", checksum32(original));
        return translated + " [#" + head + "].[#" + sum + "].";
    }

    /** Parses a marked translation; returns {@code null} when absent or unverifiable. */
    public static Parsed unwrap(String message){
        if(message == null){
            return null;
        }
        Matcher m = MARKED.matcher(message);
        if(m.matches()){
            Parsed parsed = parseNew(m.group(1), m.group(2), m.group(3));
            if(parsed != null){
                return parsed;
            }
        }
        return parseLegacy(message);
    }

    private static Parsed parseNew(String body, String headText, String checksumText){
        int head = Integer.parseInt(headText, 16);
        int provider = (head >> 20) & 0xF;
        int langIndex = (head >> 12) & 0xFF;
        int offset = head & 0xFFF;
        if(langIndex < 0 || langIndex >= TranslatorPlugin.langCount() || offset > body.length()){
            return null;
        }
        String original = body.substring(0, offset);
        Matcher part = TRANSLATION_PART.matcher(body.substring(offset));
        if(!part.matches()){
            return null;
        }
        long expected = Long.parseLong(checksumText, 16);
        if(expected != checksum32(original)){
            return null;
        }
        return new Parsed(original, part.group(1), provider, langIndex);
    }

    private static Parsed parseLegacy(String message){
        Matcher m = LEGACY_MARKED.matcher(message);
        if(!m.matches()){
            return null;
        }
        String original = stripTag(m.group(1));
        int color = Integer.parseInt(m.group(2), 16);
        int provider = (color >> 16) & 0xFF;
        int langIndex = (color >> 8) & 0xFF;
        if(langIndex < 0 || langIndex >= TranslatorPlugin.langCount() || (color & 0xFF) != checksum8(original)){
            return null;
        }
        return new Parsed(original, m.group(3), provider, langIndex);
    }

    private static String stripTag(String text){
        Matcher m = TAG_PREFIX.matcher(text);
        return m.find() ? text.substring(m.end()) : text;
    }

    /** 32-bit CRC32 of the cleaned original text, encoded as UTF-8 (current protocol). */
    private static long checksum32(String text){
        CRC32 crc = new CRC32();
        crc.update(TranslatorPlugin.clean(text).getBytes(StandardCharsets.UTF_8));
        return crc.getValue();
    }

    /** 8-bit FNV-1a checksum of the cleaned original text (legacy 2.5.x protocol). */
    private static int checksum8(String text){
        int hash = 0x811C9DC5;
        for(byte b : TranslatorPlugin.clean(text).getBytes(StandardCharsets.UTF_8)){
            hash ^= (b & 0xFF);
            hash *= 0x01000193;
        }
        return hash & 0xFF;
    }
}
