# Translation Marker Protocol — For Other Translator Mods

This document specifies the chat translation marker used by **MindTranslator 2.6.0** so that
other Mindustry translation mods, servers and tools can interoperate with it:

- avoid translating an already-translated message a second time;
- detect which language a message was translated into;
- discard a foreign translation and re-translate the original into the reader's own language;
- verify that a marker belongs to the message it is attached to.

The protocol is open for other translation mods to adopt. The reference implementation lives in
[`src/translator/TranslationMarker.java`](src/translator/TranslationMarker.java).

MindTranslator repository: <https://github.com/TRMuhittin/MindTranslator>

## Wire format

A translated chat message is a single string of the form:

```
original[gray] (translation)[] [#XYYZZZ].[#WWWWWWWW].
```

- `original` is the text before translation, written verbatim with no space before `[gray]`.
- `[gray] (translation)[]` is the gray translation in parentheses (Mindustry markup).
- ` [#XYYZZZ].[#WWWWWWWW].` is the marker at the very end of the message.

Example:

```
merhaba[gray] (hello)[] [#001007].[#1A2B3C4D].
```

### Marker fields

The marker consists of two bracketed hexadecimal blocks separated and followed by literal dots:

```
[#XYYZZZ].[#WWWWWWWW].
```

| Field | Width | Meaning |
|---|---|---|
| `X` | 1 hex digit | Provider id (`0` = MindTranslator). See [Provider ids](#provider-ids). |
| `YY` | 2 hex digits | Target language index, zero-padded. See [Language indices](#language-indices). |
| `ZZZ` | 3 hex digits | Offset from the start of the message to the `[gray]` translation part, i.e. the length of the original text in UTF-16 code units. Zero-padded, max `FFF` (4095). |
| `WWWWWWWW` | 8 hex digits | 32-bit CRC32 of the cleaned original text (UTF-8 bytes). Zero-padded. |

The first block (`XYYZZZ`, 6 hex digits) packs the three fields into a 24-bit value:

```
head = (provider << 20) | (langIndex << 12) | offset
```

- `provider = (head >> 20) & 0xF`
- `langIndex = (head >> 12) & 0xFF`
- `offset = head & 0xFFF`

`ZZZ` counts **UTF-16 code units** in the original portion as it appears in the message (Java
`String.length()`, JavaScript `.length`), not Unicode code points or UTF-8 bytes. This matches
where the message is split at the `[gray]` boundary. The original length includes any color
markup or invisible characters that are present in the original portion; those are removed only
for the checksum calculation (see [Cleaning the original text](#cleaning-the-original-text)).

If the original is longer than `0xFFF` (4095 UTF-16 code units), no marker is written; the
message is sent as `original[gray] (translation)[]` without a marker.

### Why the `#`?

Both blocks are written with a leading `#` so Mindustry parses them as valid color markup tags:

- `[#XYYZZZ]` — 6 hex digits, valid RGB color tag;
- `[#WWWWWWWW]` — 8 hex digits, valid RGBA color tag.

Mindustry hides both tags when rendering chat, and color stripping (such as in `[Chat]` log
lines) removes them as well. The two dots (and the space before the first block) remain literal
visible characters; the dots are required delimiters.

### Back-compat: markers without `#`

Early 2.6.0 builds emitted the same marker without `#`:

```
original[gray] (translation)[] [XYYZZZ].[WWWWWWWW].
```

**Readers must accept an optional `#` in front of each block** (and optional whitespace before
the first block). **Writers must emit the `#` form.** Hex digits are case-insensitive when
reading; canonical output uses uppercase.

## Checksum

`WWWWWWWW` is the standard IEEE 802.3 CRC32 (Java `java.util.zip.CRC32`, Python
`zlib.crc32`, polynomial `0xEDB88320`, init `0xFFFFFFFF`, final xor `0xFFFFFFFF`) computed over
the **UTF-8 bytes** of the cleaned original text. Format the unsigned 32-bit result as 8
uppercase hex digits. It is a sanity check against editing/misattribution, not a security
mechanism.

The checksum is computed on the **original portion only** (before `[gray]`), never on the
translation or the marker.

## Cleaning the original text

Before computing the checksum, the original text is normalized with the same `clean()` routine
as MindTranslator. Other implementations must reproduce this if they want checksum validation to
succeed on messages containing color markup, control characters or invisible formatting
characters.

Reference Java implementation (from [`src/translator/TranslatorPlugin.java`](src/translator/TranslatorPlugin.java)):

```java
public static String clean(String text){
    if(text == null){
        return "";
    }
    // Drop Mindustry's trailing pair of icon glyph characters, if present.
    if(text.length() >= 2){
        char c1 = text.charAt(text.length() - 2);
        char c2 = text.charAt(text.length() - 1);
        if(c1 >= 0xF80 && c1 <= 0x107F && c2 >= 0xF80 && c2 <= 0x107F){
            text = text.substring(0, text.length() - 2);
        }
    }
    StringBuilder sb = new StringBuilder(text.length());
    for(int i = 0; i < text.length(); i++){
        char c = text.charAt(i);
        // C0 controls, DEL and C1 controls.
        if(c < 0x20 || (c >= 0x7F && c <= 0x9F)){
            continue;
        }
        // Keep only well-formed UTF-16 surrogate pairs.
        if(Character.isHighSurrogate(c) || Character.isLowSurrogate(c)){
            if(Character.isHighSurrogate(c) && i + 1 < text.length() && Character.isLowSurrogate(text.charAt(i + 1))){
                sb.append(c).append(text.charAt(++i));
            }
            continue;
        }
        switch(c){
            // Invisible / formatting characters.
            case 0x00A0:
            case 0x00AD:
            case 0x200B: case 0x200C: case 0x200D: case 0x200E: case 0x200F:
            case 0x202A: case 0x202B: case 0x202C: case 0x202D: case 0x202E:
            case 0x2060: case 0x2061: case 0x2062: case 0x2063: case 0x2064:
            case 0x2066: case 0x2067: case 0x2068: case 0x2069:
            case 0xFEFF:
                continue;
        }
        // Unicode noncharacters.
        if(c >= 0xFDD0 && c <= 0xFDEF || c >= 0xFFF0 && c <= 0xFFFF){
            continue;
        }
        sb.append(c);
    }
    // Remove Mindustry color markup such as [red], [#RRGGBB], [#RRGGBBAA] and [].
    return arc.util.Strings.stripColors(sb.toString());
}
```

`arc.util.Strings.stripColors` removes recognized Mindustry color tags (`[namedColor]`,
`[#RRGGBB]`, `[#RRGGBBAA]`, and resets `[]`). If you do not depend on Arc, replicate that
behavior: only recognized color tags are removed, ordinary bracketed text such as `[hello]` is
kept.

## Reading and validating a marker

A message has a valid marker when it matches (anchored, dot-all):

```
^(.*?)\s*\[#?([0-9A-Fa-f]{6})\]\.\[#?([0-9A-Fa-f]{8})\]\.$
```

Let group 1 be `body`, group 2 be `head` and group 3 be `sum`. Validation steps:

1. Parse `head` as hex and extract `provider`, `langIndex`, `offset` as above.
2. Reject if `langIndex` is not in the [language table](#language-indices) (`0x00`–`0x19` for
   this revision) or `offset > body.length()`.
3. `original = body.substring(0, offset)`.
4. `body.substring(offset)` must match `^\[gray\] \((.*)\)\[\]$` (dot does not match newline).
   The captured group is the translation.
5. Parse `sum` as hex and verify it equals `CRC32(clean(original).getBytes(UTF_8))`.
6. `provider` may be any 4-bit id (`0`–`F`); an unknown provider id does not invalidate the
   marker. Only `langIndex` and the checksum decide validity and re-translation.

Any failure means the marker is invalid: ignore it and fall back to your normal translation or
legacy handling.

### Reader rules

| Situation | Action |
|---|---|
| Valid marker, `langIndex` equals the reader's target language | Show the message as-is; do not re-translate. Keep the marker so further hops also skip it. |
| Valid marker, `langIndex` differs from the reader's target language | Discard the existing gray translation, re-translate only `original` into the reader's target language, and rebuild the message with a new marker for that target. |
| No marker, or invalid marker | Fall back to legacy handling (see below) or normal translation. |

Non-normative implementation note: to avoid doubled `(translation) (translation)` text,
MindTranslator also leaves untagged translated-looking text (for example a message ending in
`(translation)`) untouched instead of re-translating it. That heuristic is outside this
protocol.

## Writing a marker

1. Translate the original text to the target language; obtain `translation` and the target
   language's index.
2. Build the message as:
   `original + "[gray] (" + translation + ")[]"`
3. If `original` is null or `original.length() > 0xFFF`, stop here (no marker).
4. Compute `head = (provider << 20) | ((langIndex & 0xFF) << 12) | original.length()`.
5. Compute `sum = CRC32(clean(original) as UTF-8)`.
6. Append `" [#" + uppercaseHex(head, 6) + "].[#" + uppercaseHex(sum, 8) + "]."`.

Exact separators matter: no space between `original` and `[gray]`, one space between `[]` and
`[#XYYZZZ]`, a dot after each closing bracket, and the marker always at the end of the message.
The translation itself sits inside `[gray] (... )[]` as shown.

## Legacy 2.5.x markers (read-only)

MindTranslator 2.5.x used an invisible middle marker instead of the suffix marker:

```
original [#XXYYZZ][gray] (translation)[]
```

- `XX` — provider id in the legacy namespace (`01` = MindTranslator).
- `YY` — target language index.
- `ZZ` — 8-bit checksum: low 8 bits of a 32-bit FNV-1a hash (offset basis `0x811C9DC5`, prime
  `0x01000193`) over the UTF-8 bytes of `clean(original)`.
- A legacy language tag prefix such as `[white]TR[]→[EN[] ` before the original may be
  present; it is stripped before checksum verification.

New implementations **must not write** the legacy format; only read it for compatibility. New
messages always use the suffix format described above.

## Provider ids

Provider ids are a single hex digit (`0`–`F`) in the suffix marker. They are assigned by
coordination between participating mods so readers can report/display which mod translated a
message.

| `X` | Provider |
|---|---|
| `0` | MindTranslator |

Ids `1`–`F` are currently unassigned. To reserve one, open an issue or contact the MindTranslator
maintainer through the repository link above. (The legacy 2.5.x middle marker uses a separate
2-digit id space where `01` = MindTranslator.)

## Language indices

Indices are **frozen**. Never reorder or renumber existing entries — only append new entries at
the end. All entries in this table are part of revision 0x00–0x19; indices `0x1A`–`0xFF` are
unassigned.

| Index | Code | Language | Index | Code | Language |
|---|---|---|---|---|---|
| `00` | `tr` | Turkish | `0D` | `zh` | Chinese |
| `01` | `en` | English | `0E` | `ja` | Japanese |
| `02` | `ru` | Russian | `0F` | `ko` | Korean |
| `03` | `de` | German | `10` | `hi` | Hindi |
| `04` | `fr` | French | `11` | `sv` | Swedish |
| `05` | `es` | Spanish | `12` | `cs` | Czech |
| `06` | `it` | Italian | `13` | `fi` | Finnish |
| `07` | `pt` | Portuguese | `14` | `no` | Norwegian |
| `08` | `nl` | Dutch | `15` | `id` | Indonesian |
| `09` | `pl` | Polish | `16` | `th` | Thai |
| `0A` | `uk` | Ukrainian | `17` | `ro` | Romanian |
| `0B` | `el` | Greek | `18` | `bg` | Bulgarian |
| `0C` | `ar` | Arabic | `19` | `vi` | Vietnamese |

## Test vectors

All vectors use provider id `0` (MindTranslator) and uppercase canonical hex.

| # | Original | Target language | Translation | Expected message |
|---|---|---|---|---|
| 1 | `hello` | `ru` (`02`) | `привет` | `hello[gray] (привет)[] [#002005].[#3610A686].` |
| 2 | `test` | `de` (`03`) | `prüfen` | `test[gray] (prüfen)[] [#003004].[#D87F7E0C].` |
| 3 | `benim adım var ğüşiöç` | `en` (`01`) | `my name exists` | `benim adım var ğüşiöç[gray] (my name exists)[] [#001015].[#56FD06B2].` |
| 4 | `[red]hello[white]` | `tr` (`00`) | `merhaba` | `[red]hello[white][gray] (merhaba)[] [#000011].[#3610A686].` |

Notes on the vectors:

- Vector 1: offset `0x005` = 5, CRC32 of `clean("hello")` = `0x3610A686`.
- Vector 2: offset `0x004` = 4, CRC32 of `clean("test")` = `0xD87F7E0C`.
- Vector 3: offset `0x015` = 21 UTF-16 code units (Turkish characters are single UTF-16 code
  units), CRC32 of the UTF-8 bytes of the cleaned original = `0x56FD06B2`.
- Vector 4: offset `0x011` = 17 UTF-16 code units is the raw length of
  `[red]hello[white]` including color markup; the checksum is computed over
  `clean("[red]hello[white]")` = `"hello"`, giving the same CRC32 as vector 1.

Verification snippets:

```java
// CRC32
java.util.zip.CRC32 crc = new java.util.zip.CRC32();
crc.update(clean(original).getBytes(java.nio.charset.StandardCharsets.UTF_8));
String sum = String.format("%08X", crc.getValue());

// head
String head = String.format("%01X%02X%03X", provider, langIndex, original.length());
```

```python
# Python CRC32 cross-check
import zlib
crc = zlib.crc32("hello".encode("utf-8")) & 0xffffffff
print(f"{crc:08X}")  # 3610A686
```

## Version history

- **2.6.0** — suffix marker `[#XYYZZZ].[#WWWWWWWW].` with provider id, target language index,
  UTF-16 offset and CRC32. Earlier 2.6.0 development builds wrote the same blocks without `#`;
  readers accept both, writers emit `#`.
- **2.5.x** — legacy read-only middle marker `[#XXYYZZ][gray] (translation)[]`.
