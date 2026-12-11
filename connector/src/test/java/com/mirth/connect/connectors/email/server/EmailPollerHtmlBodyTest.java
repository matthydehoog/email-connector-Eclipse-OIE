/*
 * This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0.
 * If a copy of the MPL was not distributed with this file, You can obtain one at
 * https://mozilla.org/MPL/2.0/.
 */

package com.mirth.connect.connectors.email.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.util.Properties;

import javax.xml.parsers.DocumentBuilderFactory;

import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;

/** {@link EmailPoller#toXml} with HTML Body set to Include as Well: the {@code <htmlBody>} element. */
class EmailPollerHtmlBodyTest {

    private static final ZoneId AMSTERDAM = ZoneId.of("Europe/Amsterdam");

    private static final String HEADERS = "Message-ID: <1@example.org>\n"
            + "Date: Thu, 17 Sep 2026 08:12:00 +0200\n"
            + "From: lab@example.org\n"
            + "To: intake@example.org\n"
            + "Subject: Result\n"
            + "MIME-Version: 1.0\n";

    private static final String TABLE = "<html><body><table><tr><th>Test</th><th>Value</th></tr>"
            + "<tr><td>Hb</td><td>8.1</td></tr></table><a href=\"https://lab.example.org/r/1\">Report</a></body></html>";

    /** text/plain and text/html, with a PDF attached. */
    private static final String ALTERNATIVE = HEADERS
            + "Content-Type: multipart/mixed; boundary=\"mixed\"\n"
            + "\n"
            + "--mixed\n"
            + "Content-Type: multipart/alternative; boundary=\"alt\"\n"
            + "\n"
            + "--alt\n"
            + "Content-Type: text/plain; charset=UTF-8\n"
            + "\n"
            + "Test Value\nHb 8.1\n"
            + "--alt\n"
            + "Content-Type: text/html; charset=UTF-8\n"
            + "\n"
            + TABLE + "\n"
            + "--alt--\n"
            + "--mixed\n"
            + "Content-Type: text/html; name=\"other.html\"\n"
            + "Content-Disposition: attachment; filename=\"other.html\"\n"
            + "\n"
            + "<p>attached file</p>\n"
            + "--mixed--\n";

    private static MimeMessage parse(String raw) throws Exception {
        return new MimeMessage(Session.getInstance(new Properties()),
                new ByteArrayInputStream(raw.replace("\n", "\r\n").getBytes(StandardCharsets.UTF_8)));
    }

    private static String xml(String raw, boolean includeHtmlBody) throws Exception {
        return EmailPoller.toXml(parse(raw), AMSTERDAM, false, includeHtmlBody, false, 0);
    }

    /** The XML, which must be well-formed. */
    private static Document document(String xml) throws Exception {
        return DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    }

    private static String element(String xml, String name) throws Exception {
        return document(xml).getElementsByTagName(name).item(0).getTextContent();
    }

    @Test
    void includeAsWellKeepsTheTableNextToTheTextBody() throws Exception {
        String xml = xml(ALTERNATIVE, true);
        assertEquals(TABLE, element(xml, "htmlBody").trim());
        assertEquals("Test Value\nHb 8.1", element(xml, "body"));
        // After the body.
        assertTrue(xml.indexOf("<htmlBody>") > xml.indexOf("</body>"));
    }

    @Test
    void convertToTextGivesExactlyTheEarlierXml() throws Exception {
        String xml = xml(ALTERNATIVE, false);
        assertFalse(xml.contains("htmlBody"));
        assertEquals(EmailPoller.toXml(parse(ALTERNATIVE), AMSTERDAM, false), xml);
        assertEquals(EmailPoller.toXml(parse(ALTERNATIVE), AMSTERDAM, false, false, 0), xml);
    }

    @Test
    void htmlOnlyMailHasTheHtmlAndItsTextVersion() throws Exception {
        String raw = HEADERS + "Content-Type: text/html; charset=ISO-8859-1\n"
                + "Content-Transfer-Encoding: quoted-printable\n\n"
                + "<p>Gr=FC=DFe &amp; <b>8.1</b></p>\n";
        String xml = xml(raw, true);
        assertEquals("<p>Grüße &amp; <b>8.1</b></p>", element(xml, "htmlBody").trim());
        assertEquals("Grüße & 8.1", element(xml, "body"));
    }

    @Test
    void plainTextMailHasAnEmptyHtmlBody() throws Exception {
        String xml = xml(HEADERS + "Content-Type: text/plain; charset=UTF-8\n\nJust text\n", true);
        assertEquals("", element(xml, "htmlBody"));
        assertEquals("Just text", element(xml, "body"));
    }

    @Test
    void htmlInsideMultipartRelatedWithAnInlineImage() throws Exception {
        String raw = HEADERS
                + "Content-Type: multipart/alternative; boundary=\"alt\"\n\n"
                + "--alt\n"
                + "Content-Type: text/plain\n\nplain\n"
                + "--alt\n"
                + "Content-Type: multipart/related; boundary=\"rel\"\n\n"
                + "--rel\n"
                + "Content-Type: text/html\n\n<p><img src=\"cid:logo\">rich</p>\n"
                + "--rel\n"
                + "Content-Type: image/png\n"
                + "Content-ID: <logo>\n"
                + "Content-Transfer-Encoding: base64\n\niVBORw0KGgo=\n"
                + "--rel--\n"
                + "--alt--\n";
        String xml = xml(raw, true);
        assertEquals("<p><img src=\"cid:logo\">rich</p>", element(xml, "htmlBody").trim());
        assertEquals("plain", element(xml, "body"));
    }

    @Test
    void cdataEndAndIllegalCharactersAreSafe() throws Exception {
        String raw = HEADERS + "Content-Type: text/html; charset=UTF-8\n\n<p>a]]>b\u0001c</p>\n";
        String xml = xml(raw, true);
        assertEquals("<p>a]]>bc</p>", element(xml, "htmlBody").trim());
    }

    @Test
    void anAttachedHtmlFileIsNotTheHtmlBody() throws Exception {
        String raw = HEADERS
                + "Content-Type: multipart/mixed; boundary=\"mixed\"\n\n"
                + "--mixed\n"
                + "Content-Type: text/plain\n\nsee attachment\n"
                + "--mixed\n"
                + "Content-Type: text/html; name=\"report.html\"\n"
                + "Content-Disposition: attachment; filename=\"report.html\"\n\n<p>report</p>\n"
                + "--mixed--\n";
        assertEquals("", element(xml(raw, true), "htmlBody"));
    }
}
