/*
 * This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0.
 * If a copy of the MPL was not distributed with this file, You can obtain one at
 * https://mozilla.org/MPL/2.0/.
 */

package com.mirth.connect.connectors.email.server;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** {@link EmailPoller#htmlToText} and {@link EmailPoller#cleanText}: no mail server needed. */
class EmailPollerTextTest {

    private static String html(String html) {
        return EmailPoller.cleanText(EmailPoller.htmlToText(html));
    }

    @Test
    void htmlDropsScriptStyleHeadAndComments() {
        assertEquals("Visible", html("<html><head><title>T</title></head><body>"
                + "<style>p { color: red }</style><script>alert('x')</script>"
                + "<!-- a comment -->Visible</body></html>"));
    }

    @Test
    void htmlBreaksBlocksAndListItems() {
        assertEquals("Line one\nLine two\nParagraph\n- first\n- second\n\nAfter",
                html("Line one<br>Line two<BR/><p>Paragraph</p><ul><li>first</li><li>second</li></ul>After"));
    }

    @Test
    void htmlTableCellsAreSeparatedAndRowsBroken() {
        assertEquals("Name Value\nA 1", html("<table><tr><th>Name</th><td>Value</td></tr><tr><td>A</td><td>1</td></tr></table>"));
    }

    @Test
    void htmlDecodesEntities() {
        assertEquals("a & b < c > d \"e\" 'f' g – — … € © é ✓ &unknown;",
                html("a &amp; b &lt; c &gt; d &quot;e&quot; &apos;f&apos; g &ndash; &mdash; &hellip; &euro; &copy;"
                        + " &#233; &#x2713; &unknown;"));
    }

    @Test
    void htmlNbspBecomesAPlainSpace() {
        assertEquals("a b", html("a&nbsp;b"));
    }

    @Test
    void htmlIsCaseInsensitiveAndKeepsAttributesOut() {
        assertEquals("Link text", html("<A HREF=\"https://example.org\">Link</A> <SPAN class=\"x\">text</SPAN>"));
    }

    @Test
    void cleanTextNormalizesLineEndings() {
        assertEquals("a\nb\nc", EmailPoller.cleanText("a\r\nb\rc"));
    }

    @Test
    void cleanTextReplacesNonBreakingSpaces() {
        assertEquals("a b", EmailPoller.cleanText("a b"));
    }

    @Test
    void cleanTextRemovesCharactersIllegalInXml() {
        assertEquals("abc\tde", EmailPoller.cleanText("a\u0000b\u0007c\td\u000be￿"));
    }

    @Test
    void cleanTextKeepsSupplementaryCharacters() {
        assertEquals("emoji 😀", EmailPoller.cleanText("emoji 😀"));
    }

    @Test
    void cleanTextDropsTrailingSpacesAndSqueezesBlankLines() {
        assertEquals("a\n\nb\nc", EmailPoller.cleanText("  \n\na  \t\n\n\n\n\nb \nc\n\n  "));
    }

    @Test
    void cleanTextOfNullIsEmpty() {
        assertEquals("", EmailPoller.cleanText(null));
    }

    @Test
    void removeInvalidXmlCharsKeepsTabsAndLineBreaks() {
        assertEquals("a\tb\nc\rd", EmailPoller.removeInvalidXmlChars("a\tb\nc\rd\u001f"));
    }
}
